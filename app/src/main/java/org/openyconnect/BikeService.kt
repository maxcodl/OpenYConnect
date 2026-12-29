package org.openyconnect

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import org.openyconnect.ble.BikeLink
import org.openyconnect.protocol.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Owns the bike link so it survives the screen turning off. After the first connection the bike's
 * address is saved and every later attempt uses autoConnect, so the phone reconnects on its own
 * whenever the bike is switched on. Stops only when the user presses Stop.
 */
@SuppressLint("MissingPermission") // started only after BLUETOOTH_CONNECT is granted
class BikeService : Service(), BikeLink.Listener {
    companion object {
        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, BikeService::class.java))
        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, BikeService::class.java))
        /** Link back within this = same ride (dropout, or a quick key-off at a shop). */
        private const val RIDE_GRACE_MS = 3 * 60_000L
        private val VIN = Regex("""F190\[[^]]*]""")
        /** The log from before this start, oldest first. Older versions wrote the VIN into it: hidden here, in the files too. */
        fun restoreLog(dir: java.io.File): String = listOf("log.1.txt", "log.txt").map { java.io.File(dir, it) }.filter { it.exists() }.joinToString("") { f ->
            val was = runCatching { f.readText() }.getOrDefault("")
            was.replace(VIN, "F190[hidden]").also { if (it != was) runCatching { f.writeText(it) } }
        }

        /** Connecting and scanning throw without these. */
        fun allowed(ctx: Context) = listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
            .all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        /** The rider's Connect and Stop, on the phone or in the car. [AutoStart] and the app's start follow the last choice. */
        fun connectByRider(ctx: Context) { autoConnect(ctx, true); start(ctx) }
        fun stopByRider(ctx: Context) { autoConnect(ctx, false); stop(ctx) }
        private fun autoConnect(ctx: Context, on: Boolean) = ctx.getSharedPreferences("bike", MODE_PRIVATE).edit().putBoolean("autoConnect", on).apply()
        private const val PAUSE = "org.openyconnect.PAUSE"
        private const val RESUME = "org.openyconnect.RESUME"
        private val logDisk = java.util.concurrent.Executors.newSingleThreadExecutor() // one per process; never shut down
    }

    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("bike", MODE_PRIVATE) }
    private val lastLogged = HashMap<Int, String>()
    private var link: BikeLink? = null
    private var running = false
    private var ccuId = ""
    private var recorder: TripRecorder? = null
    private var lastCheckpoint = 0L
    private val gap = RideGap(RIDE_GRACE_MS)
    private var resumed = false // this connection continues a ride recorded before a dropout
    private val gapTimer = Runnable { if (gap.isOpen) finishRide() }
    private var lowFuelWarned = false // once per ride
    private var health = HealthWatch()
    private var motion: MotionLog? = null
    private var paused = false
    private val reconnect = Runnable { if (!paused) connect() }
    private var fix: Location? = null
    private var authorized = false

    private val hasGps get() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private val gps = LocationListener { l -> fix = l; recorder?.fix(l.latitude, l.longitude, System.currentTimeMillis()); weather(l)
        // OSM guidance keeps feeding the dash with the app in the background (the activity's own listener stops then).
        if (OsmNav.route != null) OsmNav.update(l) }
    private var weatherAt = 0L

    /** Dash weather page: refresh every 15 min while connected (stock does it on a timer too); retry after 1 min on failure. */
    private fun weather(l: Location) {
        val now = System.currentTimeMillis()
        if (!prefs.getBoolean("weather", true) || now - weatherAt < 15 * 60_000) return
        weatherAt = now
        Thread {
            runCatching { Weather.fetch(l.latitude, l.longitude) }
                .onSuccess { w ->
                    Weather.now = w
                    prefs.edit().putString("weatherLast", "${w.icon},${w.rainPct},${w.windMs},${w.tempC}").putLong("weatherAt", now).apply()
                    val place = Weather.placeName(this, l.latitude, l.longitude)
                    // Always overwrite: a blank name beats the previous town's name.
                    main.post { Bike.weather = w; Bike.weatherPlace = place; onLog("Weather → dash: $w") }
                }
                .onFailure { e -> weatherAt = now - 14 * 60_000; main.post { onLog("Weather failed: ${e.message}") } }
        }.start()
    }

    private val adapter by lazy { getSystemService(android.bluetooth.BluetoothManager::class.java).adapter }

    /** Reconnects as soon as Bluetooth comes back on; drops to "off" if it's switched off mid-ride. */
    private val btState = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1)) {
                android.bluetooth.BluetoothAdapter.STATE_ON -> if (running && !paused && link == null) { onLog("Bluetooth on"); main.removeCallbacks(reconnect); connect() }
                android.bluetooth.BluetoothAdapter.STATE_OFF -> if (running) { link?.stop(); link = null; endTrip(); stopGps(); main.removeCallbacks(reconnect); setStatus("Bluetooth off") }
            }
        }
    }

    private val callCb = object : TelephonyCallback(), TelephonyCallback.CallStateListener, TelephonyCallback.SignalStrengthsListener {
        override fun onCallStateChanged(state: Int) = Notify.callState(state)
        override fun onSignalStrengthsChanged(s: android.telephony.SignalStrength) {
            org.openyconnect.protocol.PhoneStatus.signal = s.level
            org.openyconnect.protocol.PhoneStatus.signalAt = android.os.SystemClock.elapsedRealtime()
        }
    }

    /** Like the stock app: the ringing broadcast carries the caller's number (needs READ_CALL_LOG). The name then comes from saved contacts only. */
    private val ringNumber = object : android.content.BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, i: Intent) {
            if (i.getStringExtra(TelephonyManager.EXTRA_STATE) != TelephonyManager.EXTRA_STATE_RINGING) return
            i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)?.takeIf { it.isNotBlank() }?.let { Notify.dialerCaller(it.filter { ch -> ch.isDigit() || ch == '+' }, "") }
        }
    }
    private var ringRegistered = false

    private var phoneListening = false

    /** Signal/call listeners and Notify run only while the bike is connected (battery: no wake-ups when parked). */
    private fun startPhone() {
        Notify.reset(); Notify.connected = true
        Notify.nameOf = { n -> contactName(n) }
        Notify.numberOf = { n -> contactNumber(n) }
        if (!ringRegistered && checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED)
            ringRegistered = runCatching { registerReceiver(ringNumber, android.content.IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)) }.isSuccess
        if (phoneListening || checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        phoneListening = runCatching { getSystemService(TelephonyManager::class.java).registerTelephonyCallback(mainExecutor, callCb) }.isSuccess
    }

    private fun stopPhone() {
        Notify.connected = false
        if (ringRegistered) { runCatching { unregisterReceiver(ringNumber) }; ringRegistered = false }
        if (phoneListening) runCatching { getSystemService(TelephonyManager::class.java).unregisterTelephonyCallback(callCb) }
        phoneListening = false
        org.openyconnect.protocol.PhoneStatus.signal = -1
    }

    private fun contactName(number: String): String? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            contentResolver.query(android.net.Uri.withAppendedPath(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(number)),
                arrayOf(android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
    }

    private fun contactNumber(name: String): String? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            contentResolver.query(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} = ?", arrayOf(name), null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()?.filter { it.isDigit() || it == '+' }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("link", "Bike connection", NotificationManager.IMPORTANCE_LOW))
        // The location type needs the permission at start time, so only claim it when granted.
        // A START_STICKY restart from the background isn't allowed to go foreground (Android 12+): stop, don't crash.
        // Started from the background (boot), the location type also needs "Allow all the time": without it connect anyway,
        // and MainActivity starts us again when opened, which adds the location type.
        fun foreground(type: Int) = runCatching { startForeground(1, notification(), type) }.isSuccess
        val device = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (!(hasGps && foreground(device or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)) && !foreground(device)) { stopSelf(); return START_NOT_STICKY }
        when (intent?.action) {
            PAUSE -> if (running) {
                paused = true; main.removeCallbacks(reconnect)
                link?.stop(); link = null; endTrip(); stopGps()
                onLog("Paused from the notification"); setStatus("Paused"); return START_STICKY
            }
            RESUME -> if (running && paused) { paused = false; onLog("Connecting from the notification"); connect(); return START_STICKY }
        }
        if (!running) {
            running = true
            Bike.running = true
            Bike.load(this)
            // Up to ~8 MB of old log: read off the main thread, then put it in front of whatever was logged meanwhile.
            // On the log's own thread, so no line is written while the files are read or cleaned.
            if (Bike.log.isEmpty()) logDisk.execute {
                val old = restoreLog(filesDir)
                main.post { Bike.log.insert(0, old); Bike.logTick++ }
            }
            recoverRides()
            registerReceiver(btState, android.content.IntentFilter(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED))
            Notify.onEvent = { m -> main.post { onLog(m) } }
            connect()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        Bike.running = false
        runCatching { unregisterReceiver(btState) }
        endTrip()
        stopGps()
        Notify.onEvent = null
        main.removeCallbacks(reconnect)
        link?.stop(); link = null
        setStatus("Not connected")
        super.onDestroy()
    }

    private fun connect() {
        val creds = Pairing.parseQr(prefs.getString("qr", "") ?: "")
            ?: return run { onLog("No QR code saved"); stopSelf() }
        ccuId = creds.ccuId
        if (adapter?.isEnabled != true) { onLog("Bluetooth is off, waiting for it"); setStatus("Bluetooth off"); return }
        val mac = prefs.getString("mac_$ccuId", null)
        setStatus(if (mac == null) "Searching for bike…" else "Waiting for bike (switch ignition on)")
        link = BikeLink(this, creds, phoneUuid(), mac, this).also { it.start() }
    }

    /** Stable per-install ID the bike stores on first pairing (stock app: UUID without dashes). */
    private fun phoneUuid(): String = prefs.getString("phoneUuid", null)
        ?: UUID.randomUUID().toString().replace("-", "").also { prefs.edit().putString("phoneUuid", it).apply() }

    private fun notification() = Notification.Builder(this, "link")
        .setSmallIcon(R.drawable.ic_stat_tach)
        .setContentTitle("OpenYConnect")
        .setContentText(Bike.status)
        .setOngoing(true)
        .addAction(Notification.Action.Builder(null, if (paused) "Connect" else "Pause",
            PendingIntent.getForegroundService(this, 1, Intent(this, BikeService::class.java).setAction(if (paused) RESUME else PAUSE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()

    private fun setStatus(s: String) {
        Bike.status = s
        if (running) getSystemService(NotificationManager::class.java).notify(1, notification())
    }

    /** GPS runs only while the bike is connected: it feeds the ride track and the parking spot. */
    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (!hasGps) return onLog("Weather/GPS skipped: location permission missing")
        fix = null
        val lm = getSystemService(LocationManager::class.java)
        // Weather right away instead of waiting for a GPS fix (a cold start took 70 s on 2026-10-04): a recent
        // reading goes to the dash at once, and a Wi-Fi/cell position (1-2 s) fetches fresh data.
        if (prefs.getBoolean("weather", true) && Weather.now == null) Weather.now = Bike.weather
        runCatching { (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.FUSED_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))
            // An old fix can be another town: only use one from the last 10 min, else wait for the live fix below.
            ?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000 }?.let(::weather) }
        if (weatherAt == 0L) runCatching {
            lm.getCurrentLocation(LocationManager.FUSED_PROVIDER, null, mainExecutor) { l ->
                if (l != null) weather(l) else runCatching {
                    lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, null, mainExecutor) { n -> if (n != null) weather(n) else onLog("Weather: no position yet") }
                }
            }
        }
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000, 5f, gps, Looper.getMainLooper()) }
            .onFailure { onLog("GPS unavailable: ${it.message}") }
    }

    private fun stopGps() { getSystemService(LocationManager::class.java).removeUpdates(gps) }

    /** Link gone for good (Stop, Pause, Bluetooth off): ends the ride now. */
    private fun endTrip() { endLink(); finishRide() }

    /** Link lost: parks the bike and resets live values, but leaves the ride open. */
    private fun endLink() {
        logDisk.execute { runCatching { RawLog.of(this).close() } }
        stopMotion()
        stopPhone()
        // Key-off = parked. A fix older than 5 min (lost GPS indoors) would point somewhere else.
        if (authorized) {
            val now = System.currentTimeMillis()
            val f = fix?.takeIf { now - it.time < 300_000 }
            Bike.park(this, Parking(now, f?.latitude, f?.longitude))
            authorized = false
        }
        Bike.t = Telemetry(); tele = Telemetry()
    }

    private var recording = false // whether [motion] saves what it reads

    /** Runs the motion sensors for finding bumps and for the raw recording, following both switches even mid-ride. */
    private fun motion(engineOn: Boolean) {
        val raw = RawLog.enabled(this)
        if (motion != null && (raw != recording || !raw && !prefs.getBoolean("findBumps", true))) stopMotion()
        if (!engineOn || motion != null || !raw && !prefs.getBoolean("findBumps", true)) return
        recording = raw
        val save = { ms: Long, block: ByteArray -> if (RawLog.enabled(this)) logDisk.execute { runCatching { MotionLog.store(this).add(ms, block) } } }
        motion = MotionLog(this, save.takeIf { raw }) { ms, peak -> main.post { if (prefs.getBoolean("findBumps", true)) recorder?.bump(ms, peak) } }
    }

    private fun stopMotion() { motion?.stop { logDisk.execute { runCatching { MotionLog.store(this).close() } } }; motion = null }

    /** Only while no ride is recorded. */
    private fun recoverRides() = Bike.recover(this).forEach { onLog("Recovered unsaved ride from ${Date(it.start)}") }

    /** Keeps the ride open for [RIDE_GRACE_MS] in case the link comes back; on disk too, in case the app is killed meanwhile. */
    private fun holdRide() {
        val r = recorder ?: return
        if (gap.isOpen) return // a failed reconnect: the first drop's deadline stands
        gap.open(android.os.SystemClock.elapsedRealtime())
        if (r.worthKeeping) TripStore.checkpoint(this, r.snapshot(withTrace = true))
        main.postDelayed(gapTimer, RIDE_GRACE_MS)
        onLog("Link lost: ride stays open for ${RIDE_GRACE_MS / 60_000} min")
    }

    /** Saves the ride in progress (if it was a real ride), ending it at its last sample. */
    private fun finishRide() {
        main.removeCallbacks(gapTimer); gap.close()
        val ride = recorder?.takeIf { it.worthKeeping }?.snapshot(withTrace = true)
        // Not stored (disk full)? Then it waits as a checkpoint, tried again after the next ride and at the next start.
        if (ride != null) { if (Bike.addTrip(this, ride)) TripStore.endCheckpoint(this, ride.start) else { TripStore.checkpoint(this, ride); onLog("⚠ Ride could not be saved") } }
        lowFuelWarned = false; health = HealthWatch()
        recorder = null; Bike.current = null; lastCheckpoint = 0
        recoverRides()
        if (ride != null) AutoBackup.run(this)
    }

    /** File work goes to the log thread; a full disk must not break the link. */
    override fun onRaw(bytes: ByteArray) {
        if (!RawLog.enabled(this)) return
        val now = System.currentTimeMillis(); val copy = bytes.copyOf()
        logDisk.execute { runCatching { RawLog.of(this).add(now, copy) } }
    }

    override fun onDevice(address: String) { prefs.edit().putString("mac_$ccuId", address).apply() }

    override fun onAuthorized() {
        onLog("✔ Authorized")
        // The timer can be late when the phone slept: check the clock before continuing an old ride.
        if (gap.expired(android.os.SystemClock.elapsedRealtime())) finishRide()
        resumed = recorder != null
        setStatus("Connected")
        authorized = true
        startPhone()
        startGps()
        warnIfNoNotifAccess()
    }

    /** Fuel left (FuelLog estimate) under the rider's limit: phone notification + a message on the dash, once per ride. */
    private fun checkLowFuel() {
        val limit = prefs.getFloat("lowFuelL", Bike.model.lowFuelL)
        if (limit <= 0f || lowFuelWarned) return
        val left = Bike.fuelLeft(prefs.getString("fills", "[]") ?: "[]", prefs.getFloat("tankL", Bike.model.tankL).toDouble()) ?: return
        if (left >= limit) return
        lowFuelWarned = true
        val msg = "%.1f L left in the tank".format(left)
        onLog("⚠ Low fuel: $msg")
        Notify.message(packageName, "Fuel", "Low fuel", msg)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("warn", "Problems", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(3, Notification.Builder(this, "warn").setSmallIcon(R.drawable.ic_stat_tach)
            .setContentTitle("Low fuel").setContentText("$msg (estimate from your last fill-up)").setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build())
    }

    /** Trouble with the engine or charging: phone notification + a message on the dash. */
    private fun alert(h: Health) {
        val (title, msg) = when (h) {
            Health.HOT -> "Engine too hot" to "Coolant at ${tele.coolant} °C. Stop when it's safe and let it cool down. Don't open the radiator cap while it's hot."
            Health.NOT_CHARGING -> "Battery not charging" to "Only %.1f V with the engine running. It may not start again: have the charging system checked.".format(tele.volts)
            Health.LEFT_ON -> "Ignition still on" to "The engine has been off for 5 minutes. Switch the ignition off to save the battery (%.1f V now).".format(tele.volts)
            Health.FAULT -> "Engine fault reported" to (if (tele.faults > 0) "Code ${tele.faultCode}. " else "The engine warning lamp is on. ") + "Have it checked at a workshop."
        }
        onLog("⚠ $title: $msg")
        Notify.message(packageName, "Engine", title, msg)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("warn", "Problems", NotificationManager.IMPORTANCE_HIGH))
        nm.notify("health${h.name}".hashCode(), Notification.Builder(this, "warn").setSmallIcon(R.drawable.ic_stat_tach)
            .setContentTitle(title).setContentText(msg).setStyle(Notification.BigTextStyle().bigText(msg)).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(this, 5, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build())
    }

    /**
     * Maintenance item crossed into due soon or overdue: phone notification + dash message, once per crossing.
     * "serviceAlerted" (written only here) keeps the last level per item; a service lowers it, re-arming the alert.
     */
    private fun checkService() {
        val odo = Bike.ecuOdo()?.let { OdoCal.shown(it, OdoCal.parse(prefs.getString("odoCal", "") ?: "")) } ?: return
        val items = Maintenance.load(prefs.getString("service", "") ?: "", prefs.getFloat("oilOdo", -1f).toDouble(),
            prefs.getInt("oilDay", 0), prefs.getInt("oilEveryKm", 3000), prefs.getInt("oilEveryMonths", 6), Bike.model.service)
        val today = java.time.LocalDate.now().toEpochDay()
        val was = Maintenance.parseLevels(prefs.getString("serviceAlerted", "{}") ?: "{}")
        val now = Maintenance.levels(items, odo, today)
        if (now == was) return
        prefs.edit().putString("serviceAlerted", Maintenance.encodeLevels(now)).apply()
        val risen = Maintenance.risen(was, now)
        if (risen.isEmpty()) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("warn", "Problems", NotificationManager.IMPORTANCE_HIGH))
        items.filter { it.id in risen }.forEach { i ->
            val st = Maintenance.status(i, odo, today) ?: return@forEach
            val msg = Maintenance.describe(i, st)
            val title = if (st.level == 2) "Service overdue" else "Service due soon"
            onLog("⚠ $msg")
            Notify.message(packageName, "Service", title, msg)
            nm.notify(("svc" + i.id).hashCode(), Notification.Builder(this, "warn").setSmallIcon(R.drawable.ic_stat_tach)
                .setContentTitle(title).setContentText(msg).setStyle(Notification.BigTextStyle().bigText(msg)).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(this, 4, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .build())
        }
    }

    /** A reinstall silently drops notification access (2026-10-03): no caller names, VoIP calls or Maps. Say so at connect. */
    private fun warnIfNoNotifAccess() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.isNotificationListenerAccessGranted(android.content.ComponentName(this, NotifListener::class.java))) return nm.cancel(2)
        onLog("⚠ Notification access is OFF: caller names, WhatsApp calls, messages and Maps won't reach the dash")
        nm.createNotificationChannel(NotificationChannel("warn", "Problems", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(2, Notification.Builder(this, "warn").setSmallIcon(R.drawable.ic_stat_tach)
            .setContentTitle("Notification access is off")
            .setContentText("Caller names, WhatsApp calls and Maps won't reach the dash. Tap to fix.")
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(this, 2,
                Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), PendingIntent.FLAG_IMMUTABLE))
            .build())
    }

    override fun onDisconnected() {
        link?.stop(); link = null
        if (!running || paused) return
        endLink()
        holdRide()
        stopGps()
        if (adapter?.isEnabled != true) return setStatus("Bluetooth off") // btState reconnects
        setStatus("Bike off / out of range, waiting")
        main.postDelayed(reconnect, 2000)
    }

    override fun onFrame(frame: Frame) {
        Bike.remember(frame)
        if (frame.role == 0x6A || frame.type == 0x59) Bike.saveEcu(this, frame)
        if (frame.role == 0x6A) {
            fun u32(id: Int) = frame.local(id)?.data?.take(4)?.fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) }
            val f701 = u32(0xF701); val f702 = u32(0xF702)
            // Continuing a ride: these figures belong to its first part, not to the last saved ride.
            if (f701 != null && f702 != null && !resumed) Bike.reconcile(this, f701 / 100.0, f702 / 10.0)
        }
        if (frame.role == 0x6B) {
            fun b(id: Int) = frame.local(id)?.data?.firstOrNull()?.toInt()?.and(0xFF) ?: Music.IDLE
            MediaBridge.onControls(this, b(Music.LOCAL_MUSIC), b(Music.LOCAL_VOLUME), b(Music.LOCAL_TEL), ::onLog)
        }
        if (frame.role == 0x6C) {
            // 02A3 byte 1: bit 3 = navi available, bits 0-2 = dash nav button (stock only acts on 1 = leave guidance).
            val op = (frame.local(0x02A3)?.data?.getOrNull(1)?.toInt() ?: 0) and 7
            if (op != naviOp) {
                naviOp = op
                if (op != 0) {
                    onLog("Dash nav button: $op")
                    if (op == 1 && GNav.guiding) { GNav.stop(); onLog("Navigation cancelled from the dash") }
                }
            }
        }
        if (frame.role == 0x6B || frame.role == 0x6C) {
            tele =tele.update(frame)
            val now = System.currentTimeMillis()
            // The dashboard re-renders on every published value: 4 per second is plenty for a gauge (frames arrive ~6/s).
            if (now - telePublished >= 250) { telePublished = now; Bike.t = tele }
            if (frame.role == 0x6B && tele.fresh) {
                if (gap.isOpen) {
                    if (gap.expired(android.os.SystemClock.elapsedRealtime())) finishRide()
                    else { gap.close(); main.removeCallbacks(gapTimer); onLog("Link back: same ride continues") }
                }
                val r = recorder ?: TripRecorder(now).also { recorder = it }
                r.sample(tele, now)
                motion(tele.engineOn)
                health.check(tele, now).forEach(::alert)
                if (now - currentPublished >= 1000) { currentPublished = now; Bike.current = r.snapshot(now) }
                if (now - lastCheckpoint > 30_000 && r.worthKeeping) {
                    lastCheckpoint = now
                    TripStore.checkpoint(this, r.snapshot(now, withTrace = true))
                    checkLowFuel()
                    checkService()
                }
            }
        }
        // Live 6B/6C repeat several times a second: log only when the payload changes.
        val payload = frame.locals.joinToString(" ")
        if (frame.role == 0x6B || frame.role == 0x6C) {
            val now = android.os.SystemClock.uptimeMillis()
            if (lastLogged[frame.type] == payload || now - (lastLiveLog[frame.type] ?: 0L) < 5000) return
            lastLiveLog[frame.type] = now
        }
        lastLogged[frame.type] = payload
        onLog("RX $frame".replace(VIN, "F190[hidden]"))
    }

    private val lastLiveLog = HashMap<Int, Long>()
    private var naviOp = 0
    private var lastLogTick = 0L
    private var tele = Telemetry()      // every frame; Bike.t gets a throttled copy
    private var telePublished = 0L
    private var currentPublished = 0L

    override fun onLog(msg: String) {
        val line = SimpleDateFormat("HH:mm:ss.SSS ", Locale.US).format(Date()) + msg + "\n"
        Bike.log.append(line)
        // Mirrored to disk so a killed process (ANR, OOM) keeps its log; restored into Bike.log at next start.
        logDisk.execute {
            val f = java.io.File(filesDir, "log.txt")
            if (f.length() > 4_000_000) f.renameTo(java.io.File(filesDir, "log.1.txt"))
            f.appendText(line)
        }
        if (Bike.log.length > 4_000_000) Bike.log.delete(0, 1_000_000) // ~hours of riding; oldest dropped
        // At most once a second: the visible log tail re-renders on every tick.
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastLogTick >= 1000) { lastLogTick = now; Bike.logTick++ }
    }
}
