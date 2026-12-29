package org.openyconnect.car

import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.validation.HostValidator
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.launch
import org.openyconnect.Bike
import org.openyconnect.BikeService
import org.openyconnect.ui.AppBackground
import org.openyconnect.ui.CarCockpit
import org.openyconnect.ui.OpenYTheme
import org.openyconnect.ui.Settings

/**
 * Android Auto: the landscape dashboard on the car's (or handlebar unit's) screen. Declared as a navigation app because
 * only those get a surface to draw on. Real head units list such apps only when installed from Google Play (an internal
 * test track is enough); Google's Desktop Head Unit shows any build.
 */
class CarDash : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(this).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession(): Session = DashSession()
}

class DashSession : Session(), SavedStateRegistryOwner {
    private val saved = SavedStateRegistryController.create(this).apply { performRestore(null) }
    override val savedStateRegistry get() = saved.savedStateRegistry

    override fun onCreateScreen(intent: Intent): Screen {
        Bike.load(carContext)
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(DashSurface(carContext, this))
        return DashScreen(carContext)
    }
}

/** The host only draws the button; the dashboard itself is on the surface behind it. */
private class DashScreen(car: CarContext) : Screen(car) {
    init { lifecycleScope.launch { snapshotFlow { Bike.running }.collect { invalidate() } } }

    override fun onGetTemplate(): Template {
        val running = Bike.running
        return NavigationTemplate.Builder().setActionStrip(ActionStrip.Builder().addAction(
            Action.Builder().setTitle(if (running) "Stop" else "Connect").setOnClickListener { if (running) BikeService.stopByRider(carContext) else connect() }.build()
        ).build()).build()
    }

    private fun connect() {
        val msg = if (!carContext.getSharedPreferences("bike", Context.MODE_PRIVATE).contains("qr")) "Pair your bike in the phone app first"
            else if (!BikeService.allowed(carContext)) "Allow \"Nearby devices\" for OpenYConnect on your phone"
            // Android may refuse to start the link while the app is in the background.
            else if (runCatching { BikeService.connectByRider(carContext) }.isSuccess) "Connecting. Switch the ignition on."
            else "Open OpenYConnect on your phone to connect"
        CarToast.makeText(carContext, msg, CarToast.LENGTH_LONG).show()
    }
}

/** Shows the Compose dashboard on the surface the host provides, clear of the host's own buttons. */
private class DashSurface(private val car: CarContext, private val session: DashSession) : SurfaceCallback, DefaultLifecycleObserver {
    private var display: VirtualDisplay? = null
    private var shown: Presentation? = null
    private var size by mutableStateOf(0 to 0)
    private var free by mutableStateOf<Rect?>(null)

    init { session.lifecycle.addObserver(this) }

    override fun onSurfaceAvailable(c: SurfaceContainer) {
        close()
        val surface = c.surface ?: return
        size = c.width to c.height
        val d = car.getSystemService(DisplayManager::class.java).createVirtualDisplay("OpenYConnect dash", c.width, c.height, c.dpi, surface, 0) ?: return
        display = d
        shown = Presentation(car, d.display).apply {
            val prefs = car.getSharedPreferences("bike", Context.MODE_PRIVATE)
            val settings = Settings(prefs)
            val view = ComposeView(context)
            // Compose looks for these on the window's root view.
            for (v in listOf(window!!.decorView, view)) { v.setViewTreeLifecycleOwner(session); v.setViewTreeSavedStateRegistryOwner(session) }
            view.setContent {
                LaunchedEffect(Bike.modelCode) { settings.reload() } // first connect tells us the model
                DisposableEffect(Unit) { // changes made on the phone
                    val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> settings.reload() }
                    prefs.registerOnSharedPreferenceChangeListener(changed)
                    onDispose { prefs.unregisterOnSharedPreferenceChangeListener(changed) }
                }
                OpenYTheme(settings) {
                    AppBackground({ null }) {
                        val r = free; val (w, h) = size
                        val pad = with(LocalDensity.current) {
                            if (r == null || r.isEmpty) Modifier
                            else Modifier.padding(r.left.coerceAtLeast(0).toDp(), r.top.coerceAtLeast(0).toDp(), (w - r.right).coerceAtLeast(0).toDp(), (h - r.bottom).coerceAtLeast(0).toDp())
                        }
                        Box(Modifier.fillMaxSize().then(pad)) { CarCockpit(settings) }
                    }
                }
            }
            setContentView(view)
            show()
        }
    }

    // The part that stays clear while the host's button bar comes and goes, so the dials don't jump.
    override fun onStableAreaChanged(area: Rect) { free = area }
    override fun onSurfaceDestroyed(c: SurfaceContainer) = close()
    override fun onDestroy(owner: LifecycleOwner) = close()

    private fun close() { shown?.dismiss(); shown = null; display?.release(); display = null }
}
