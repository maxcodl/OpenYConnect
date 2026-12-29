package org.openyconnect

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Messenger
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.libraries.mapsplatform.turnbyturn.TurnByTurnManager
import com.google.android.libraries.mapsplatform.turnbyturn.model.NavInfo
import com.google.android.libraries.mapsplatform.turnbyturn.model.NavState
import com.google.android.libraries.navigation.NavigationApi
import com.google.android.libraries.navigation.NavigationUpdatesOptions
import com.google.android.libraries.navigation.Navigator
import com.google.android.libraries.navigation.RoutingOptions
import com.google.android.libraries.navigation.Waypoint
import org.openyconnect.protocol.Navi
import org.openyconnect.protocol.NaviState
import org.openyconnect.protocol.Notify

/**
 * Google Navigation SDK with the user's own API key (Settings). Routes in two-wheeler mode, and its turn-by-turn
 * feed ([NavUpdates]) drives the dash through [NaviState], the same way the stock app does.
 */
object GNav {
    private const val TAG = "OYC-Nav"
    @Volatile var navigator: Navigator? = null; private set
    var guiding by mutableStateOf(false); private set
    var destination by mutableStateOf<String?>(null); private set
    var status by mutableStateOf("")
    /** Key the SDK got this process: setApiKey works once per process, so a changed key needs a restart. */
    private var keyInUse: String? = null

    fun key(ctx: Context) = ctx.getSharedPreferences("bike", Context.MODE_PRIVATE).getString("navKey", "").orEmpty().trim()
    fun needsRestart(ctx: Context) = keyInUse != null && keyInUse != key(ctx)

    /** Starts the SDK (shows Google's terms dialog the first time) and hands back the navigator. */
    fun init(activity: Activity, onReady: (Navigator) -> Unit) {
        navigator?.let { return onReady(it) }
        val k = key(activity)
        if (k.isEmpty()) { status = "Add your Google API key in Settings → Navigation"; return }
        if (keyInUse == null) { NavigationApi.setApiKey(k); keyInUse = k }
        // getNavigator shows Google's terms dialog itself when needed. (Our own showTermsAndConditionsDialog call could
        // be dismissed without ever calling back, which left the screen stuck.)
        val termsDone = NavigationApi.areTermsAccepted(activity.application)
        status = "Starting Google navigation"
        Log.i(TAG, "getNavigator, SDK ${NavigationApi.getNavSDKVersion()}, terms accepted $termsDone")
        // A rejected key only shows up in logcat ("Authorization failure") and the listener never fires, so time out,
        // but not while the user may still be reading the terms.
        if (termsDone) Handler(Looper.getMainLooper()).postDelayed({
            if (navigator == null && status.startsWith("Starting")) status =
                "Google didn't accept the key. In Google Cloud, enable \"Navigation SDK\" and \"Maps SDK for Android\", link billing, " +
                    "and allow package org.openyconnect with this app's SHA-1. Changes take a few minutes."
        }, 15_000)
        NavigationApi.getNavigator(activity, object : NavigationApi.NavigatorListener {
            override fun onNavigatorReady(n: Navigator) {
                Log.i(TAG, "navigator ready")
                navigator = n
                val fed = n.registerServiceForNavUpdates(activity.packageName, NavUpdates::class.java.name,
                    NavigationUpdatesOptions.builder().setNumNextStepsToPreview(1).build())
                Log.i(TAG, "turn-by-turn feed registered: $fed")
                n.addArrivalListener { if (it.isFinalDestination) stop() }
                status = ""
                onReady(n)
            }

            override fun onError(code: Int) {
                Log.w(TAG, "navigator error $code")
                status = when (code) {
                    NavigationApi.ErrorCode.NOT_AUTHORIZED -> "Google rejected the API key. Check it, and that the Navigation SDK is enabled for it."
                    NavigationApi.ErrorCode.TERMS_NOT_ACCEPTED -> "Google's terms must be accepted to navigate"
                    NavigationApi.ErrorCode.NETWORK_ERROR -> "No internet"
                    NavigationApi.ErrorCode.LOCATION_PERMISSION_MISSING -> "Allow location for OpenYConnect"
                    else -> "Navigation failed to start (error $code)"
                }
            }
        })
    }

    /** Routes to the point and starts guidance. Two-wheeler routing exists only in some countries, so fall back to driving. */
    fun go(lat: Double, lng: Double, title: String, mode: Int = RoutingOptions.TravelMode.TWO_WHEELER) {
        val n = navigator ?: return
        status = "Finding a route"
        n.setDestination(Waypoint.builder().setLatLng(lat, lng).setTitle(title).build(), RoutingOptions().travelMode(mode))
            .setOnResultListener { r ->
                when {
                    r == Navigator.RouteStatus.OK -> {
                        n.startGuidance(); guiding = true; destination = title; status = ""
                        Notify.onEvent?.invoke("Navi: Google route started")
                    }
                    r == Navigator.RouteStatus.NO_ROUTE_FOUND && mode == RoutingOptions.TravelMode.TWO_WHEELER ->
                        go(lat, lng, title, RoutingOptions.TravelMode.DRIVING)
                    else -> status = when (r) {
                        Navigator.RouteStatus.NO_ROUTE_FOUND -> "No route found"
                        Navigator.RouteStatus.NETWORK_ERROR -> "No internet"
                        Navigator.RouteStatus.QUOTA_CHECK_FAILED -> "Google refused: API quota or billing"
                        Navigator.RouteStatus.LOCATION_DISABLED -> "Turn on location"
                        Navigator.RouteStatus.LOCATION_UNKNOWN -> "Waiting for a GPS fix. Try again in a moment."
                        else -> "Route failed: $r"
                    }
                }
            }
    }

    /** Guidance state for the keyless [OsmNav] fallback. */
    internal fun setOsm(on: Boolean, title: String?) { guiding = on; destination = title }

    fun stop() {
        if (OsmNav.route != null) { OsmNav.stop(); return }
        navigator?.run { stopGuidance(); clearDestinations() }
        guiding = false; destination = null
        NaviState.step = null
    }

    internal fun onNavInfo(i: NavInfo) {
        val c = i.currentStep
        if (i.navState == NavState.STOPPED || c == null) { NaviState.step = null; return }
        val next = i.remainingSteps?.firstOrNull()
        // Same text choice as the stock app: road name, else the full instruction.
        val text = c.fullRoadName.orEmpty().ifEmpty { c.fullInstructionText.orEmpty() }
        val prev = NaviState.step
        NaviState.step = Navi.Step(c.maneuver, i.distanceToCurrentStepMeters ?: 0, text, c.roundaboutTurnNumber ?: 0,
            i.distanceToFinalDestinationMeters ?: 0, i.timeToFinalDestinationSeconds ?: 0,
            next?.let { it.maneuver to (it.distanceFromPrevStepMeters ?: 0) })
        if (prev?.instruction != text || prev.maneuver != c.maneuver) Notify.onEvent?.invoke("Navi ← Google: ${NaviState.step?.brief}")
    }
}

/** Receives the SDK's turn-by-turn updates (registered in [GNav.init]). */
class NavUpdates : Service() {
    private val tbt = TurnByTurnManager.createInstance()
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == TurnByTurnManager.MSG_NAV_INFO) runCatching { GNav.onNavInfo(tbt.readNavInfoFromBundle(msg.data)); org.openyconnect.widget.NavWidget.poke(this) }
            .onFailure { Log.e("OYC-Nav", "feed parse failed", it) }
        true
    })

    override fun onBind(intent: Intent): IBinder = messenger.binder
}
