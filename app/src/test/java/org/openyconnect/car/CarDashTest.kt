package org.openyconnect.car

import android.content.Intent
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.testing.SessionController
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.semantics.getOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.openyconnect.Bike
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CarDashTest {
    @After fun reset() { Bike.running = false }

    /** Title of the button on the car screen. */
    private fun button(): String {
        val car = TestCarContext.createCarContext(ApplicationProvider.getApplicationContext())
        val session = DashSession()
        SessionController(session, car, Intent()).moveToState(Lifecycle.State.STARTED)
        val screen = car.getCarService(androidx.car.app.ScreenManager::class.java).top
        return (screen.onGetTemplate() as NavigationTemplate).actionStrip!!.actions.single().title.toString()
    }

    @Test fun offersToConnectOrStop() {
        assertEquals("Connect", button())
        Bike.running = true
        assertEquals("Stop", button())
    }

    @Test fun theDashboardRunsOnTheCarsSurface() {
        val car = TestCarContext.createCarContext(ApplicationProvider.getApplicationContext())
        val session = SessionController(DashSession(), car, Intent()).moveToState(Lifecycle.State.RESUMED)
        val surface = car.getCarService(androidx.car.app.testing.TestAppManager::class.java).surfaceCallback!!
        val c = androidx.car.app.SurfaceContainer(android.view.Surface(android.graphics.SurfaceTexture(0)), 800, 480, 160)
        surface.onSurfaceAvailable(c)
        surface.onStableAreaChanged(android.graphics.Rect(0, 60, 800, 480))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        val shown = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.Presentation
        assertEquals(true, shown.isShowing)
        assertEquals(800 to 480, shown.window!!.decorView.let { it.width to it.height })
        // Text on screen, read the way a screen reader would: proves Compose really ran.
        val root = shown.window!!.decorView.findCompose()
        val texts = (root as androidx.compose.ui.node.RootForTest).semanticsOwner.rootSemanticsNode.texts()
        for (t in listOf("Coolant", "Battery", "THIS RIDE")) assertEquals("$t in $texts", true, texts.any { it.equals(t, true) })
        surface.onSurfaceDestroyed(c)
        assertEquals(false, shown.isShowing)
        session.moveToState(Lifecycle.State.DESTROYED)
    }

    private fun android.view.View.findCompose(): android.view.View? = if (this is androidx.compose.ui.node.RootForTest) this
        else (this as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { g.getChildAt(it).findCompose() } }

    private fun androidx.compose.ui.semantics.SemanticsNode.texts(): List<String> =
        (config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.map { it.text } ?: emptyList()) + children.flatMap { it.texts() }
}
