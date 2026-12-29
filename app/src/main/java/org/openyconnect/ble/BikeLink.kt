package org.openyconnect.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.BatteryManager
import android.os.Handler
import android.telephony.TelephonyManager
import java.time.LocalDateTime
import android.os.Looper
import org.openyconnect.protocol.*
import java.util.ArrayDeque
import java.util.UUID

/**
 * Connects to the bike's CCU over Nordic UART Service and authenticates.
 * Sequence mirrors the stock app: connect → discover → notify → MTU 512 → auth (6 s),
 * We always send UpdateBondingFlg = 1 (real ccuId + passkey): this bike never answers the stock
 * flag-0 reconnect auth, which cost a 6 s timeout on every connect (log 2026-10-01).
 */
@SuppressLint("MissingPermission") // caller checks BLUETOOTH_SCAN / BLUETOOTH_CONNECT
class BikeLink(
    private val ctx: Context,
    private val creds: Credentials,
    private val phoneUuid: String,
    /** Known bike address: connect with autoConnect so Android waits in the background until the bike powers on. */
    private val mac: String?,
    private val listener: Listener,
) {
    interface Listener {
        fun onLog(msg: String)
        fun onAuthorized()
        fun onFrame(frame: Frame)
        fun onDisconnected()
        fun onDevice(address: String) {}
        /** Every packet as received, before parsing. Called on a Bluetooth thread. */
        fun onRaw(bytes: ByteArray) {}
    }

    companion object {
        val NUS: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val NUS_TX: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E") // phone → bike
        val NUS_RX: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E") // bike → phone (notify)
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
        const val AUTH_TIMEOUT_MS = 6000L
        /** Connected → ready to authenticate. Generous: first pairing can wait on Android's bonding dialog. */
        const val SETUP_TIMEOUT_MS = 30_000L
        /** Android refuses more than 5 scan starts in 30 s, so don't retry a failed scan at once. */
        const val SCAN_RETRY_MS = 10_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val parser = FrameParser()
    private val writes = ArrayDeque<ByteArray>()
    private var gatt: BluetoothGatt? = null
    private var tx: BluetoothGattCharacteristic? = null
    private var payload = 20
    private var counter = 0
    @Volatile private var authorized = false
    @Volatile private var stopped = false
    private val login = Login()
    /** Set for the unit type that takes the short messages. */
    private val sccu1 = if (Sccu1.uses(creds.ccuId)) Sccu1() else null

    /** Setup that stalls anywhere (scan, discovery, MTU, auth) ends as a disconnect, so the service retries. */
    private val watchdog = SetupWatchdog({ ms, run -> main.postDelayed(run, ms) }) { reason ->
        if (!stopped && !authorized) { log(reason); stop(); listener.onDisconnected() }
    }

    private fun log(m: String) { main.post { listener.onLog(m) } }

    fun start() {
        if (mac != null) {
            log("Waiting for bike")
            gatt = adapter.getRemoteDevice(mac).connectGatt(ctx, true, cb, BluetoothDevice.TRANSPORT_LE)
            return
        }
        val names = Pairing.advertisedNames(creds.ccuId)
        log("Scanning for ${names.joinToString(" / ") { it.substringBefore('_') }}…")
        val filter = names.map { ScanFilter.Builder().setDeviceName(it).build() }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
        // Null when Bluetooth is off (BikeService checks first; this guards a race with the user toggling it).
        val scanner = adapter.bluetoothLeScanner ?: run { log("Bluetooth is off, can't scan"); return watchdog.arm(SCAN_RETRY_MS, "Retrying scan") }
        scanCb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                if (gatt != null) return
                stopScan()
                val dev = r.device
                // SCCU2 path in the stock app bonds before auth (createBondProcess).
                if (dev.bondState != BluetoothDevice.BOND_BONDED) { log("Bonding"); dev.createBond() }
                log("Connecting to ${r.scanRecord?.deviceName?.substringBefore('_')}, signal ${r.rssi} dBm")
                listener.onDevice(dev.address)
                gatt = dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
            }
            override fun onScanFailed(code: Int) {
                log("Scan failed: $code")
                watchdog.arm(SCAN_RETRY_MS, "Retrying scan")
            }
        }
        scanner.startScan(filter, settings, scanCb)
    }

    private var scanCb: ScanCallback? = null
    private fun stopScan() {
        scanCb?.let { cb -> runCatching { adapter.bluetoothLeScanner?.stopScan(cb) } }
        scanCb = null
    }

    /** Stock SCCU2 behaviour: after auth, send phone clock/battery/signal every 2 s. */
    private val statusTick = object : Runnable {
        override fun run() {
            if (gatt == null) return
            // Like the stock app: read the battery fresh on every tick; signal from the live callback.
            val battery = ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                ?.let { it.getIntExtra("level", -1) * 100 / it.getIntExtra("scale", 100).coerceAtLeast(1) }?.takeIf { it >= 0 }
                ?: ctx.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val fresh = PhoneStatus.signal >= 0 && android.os.SystemClock.elapsedRealtime() - PhoneStatus.signalAt < 10_000
            val signal = (if (fresh) PhoneStatus.signal else runCatching { ctx.getSystemService(TelephonyManager::class.java).signalStrength?.level }.getOrNull())
                ?: PhoneStatus.signal.takeIf { it >= 0 } ?: 0
            if (sccu1 != null) {
                if (battery != lastBattery) { lastBattery = battery; log("Phone status → bike: battery $battery% [TX 0xA6]") }
                write(sccu1.status(LocalDateTime.now(), battery)); write(sccu1.notices())
                main.postDelayed(this, Sccu1.INTERVAL_MS)
                return
            }
            org.openyconnect.MediaBridge.refresh(ctx)
            val frame = PhoneStatus.frame(LocalDateTime.now(), battery, signal, statusCounter++ and 0xFF, Notify.slotBytes())
            if (battery != lastBattery || signal != lastSignal) {
                lastBattery = battery; lastSignal = signal
                log("Phone status → bike: battery $battery%, signal $signal/4 [TX 0x62 ${frame.joinToString("") { "%02X".format(it) }.take(60)}]")
            }
            write(frame)
            main.postDelayed(this, PhoneStatus.INTERVAL_MS)
        }
    }
    private var lastBattery = -1
    private var lastSignal = -1

    /** Stock SCCU2 behaviour: call/message texts (0x61) every second. */
    private val telTick = object : Runnable {
        override fun run() {
            if (gatt == null) return
            write(Notify.telFrame(telCounter++ and 0xFF))
            // Stock SCCU2 also sends navigation (0x60) every second, idle when no route is active.
            write(NaviState.frame(naviCounter++ and 0xFF))
            val st = NaviState.step
            val key = st?.let { "${it.maneuver}|${it.instruction}" }
            if (key != lastNaviKey) { lastNaviKey = key; log(if (st == null) "TX 0x60 navi: idle/stopped" else "TX 0x60 navi: ${st.brief}") }
            main.postDelayed(this, Notify.TEL_INTERVAL_MS)
        }
    }
    private var telCounter = 0
    private var naviCounter = 0
    private var lastNaviKey: String? = null
    private var statusCounter = 0 // stock MessageBuilder keeps one counter per message type

    fun stop() {
        stopped = true; watchdog.disarm()
        main.removeCallbacks(statusTick); main.removeCallbacks(telTick)
        stopScan()
        if (gatt != null) log("Disconnect requested")
        gatt?.disconnect(); gatt?.close(); gatt = null
    }

    /** Sends a frame; counter is per-connection like the stock MessageBuilder. */
    fun send(type: Int, vararg locals: Local) = write(Codec.encode(type, counter++ and 0xFF, *locals))

    private fun sendAuth(updateBonding: Boolean) {
        log("Auth (UpdateBondingFlg=${if (updateBonding) 1 else 0})")
        write(Pairing.authFrame(creds, phoneUuid, updateBonding, counter++ and 0xFF))
        watchdog.arm(AUTH_TIMEOUT_MS, "Auth timed out")
    }

    // chisle: one chunk in flight at a time; next chunk sent from onCharacteristicWrite.
    @Synchronized private fun write(bytes: ByteArray) {
        val idle = writes.isEmpty()
        bytes.toList().chunked(payload).forEach { writes.add(it.toByteArray()) }
        if (idle) writeNext()
    }

    @Synchronized private fun writeNext() {
        val chunk = writes.peek() ?: return
        val g = gatt ?: return
        @Suppress("DEPRECATION")
        tx!!.value = chunk
        @Suppress("DEPRECATION")
        // Refused (stack busy) = no onCharacteristicWrite will come, so the queue would stall forever: retry.
        if (!g.writeCharacteristic(tx)) main.postDelayed({ synchronized(this) { writeNext() } }, 50)
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                log("Connected, discovering services")
                watchdog.arm(SETUP_TIMEOUT_MS, "Connection setup timed out")
                g.discoverServices()
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                log("Disconnected (status=$status)")
                watchdog.disarm()
                main.removeCallbacks(statusTick); main.removeCallbacks(telTick)
                g.close(); gatt = null
                main.post { listener.onDisconnected() }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(NUS) ?: return log("NUS service missing")
            tx = svc.getCharacteristic(NUS_TX)
            val rx = svc.getCharacteristic(NUS_RX) ?: return log("NUS notify characteristic missing")
            g.setCharacteristicNotification(rx, true)
            val d = rx.getDescriptor(CCCD)
            @Suppress("DEPRECATION")
            d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            g.writeDescriptor(d)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            log("Notifications enabled (status=$status), requesting MTU")
            login.notificationsOn()
            g.requestMtu(512)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) payload = mtu - 3
            log("MTU $mtu (payload $payload)")
            if (login.packetSizeKnown()) sendAuth(true)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) log("Write status $status")
            synchronized(this@BikeLink) { writes.poll(); writeNext() }
        }

        @Deprecated("pre-API 33 path; still called on API 33+ when the new overload isn't overridden")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") onRx(c.value)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = onRx(value)
    }

    private fun onRx(bytes: ByteArray) {
        listener.onRaw(bytes)
        for (f in parser.feed(bytes)) {
            if (login.accepts(f)) {
                if (f.type != Pairing.MSG_AUTH_REPLY) log("Already logged in: the bike is sending data")
                authorized = true; watchdog.disarm()
                main.post { listener.onAuthorized() }; main.post(statusTick); if (sccu1 == null) main.post(telTick)
            } else if (f.type == Pairing.MSG_AUTH_REPLY && !authorized)
                log("Auth rejected (StartProcessingFlg=${f.local(Pairing.LOCAL_AUTH_RESULT)?.data?.firstOrNull()?.toInt()})")
            main.post { listener.onFrame(f) }
        }
    }
}
