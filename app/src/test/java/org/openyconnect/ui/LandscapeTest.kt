package org.openyconnect.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w800dp-h400dp-land", application = android.app.Application::class)
class LandscapeTest {
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("bike", Context.MODE_PRIVATE)
    private fun View.compose(): RootForTest? = this as? RootForTest ?: (this as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { g.getChildAt(it).compose() } }
    private fun SemanticsNode.texts(): List<String> = (config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList()) + children.flatMap { it.texts() }

    private fun rideTab(): List<String> {
        val s = Settings(prefs)
        val none = Actions({}, {}, {}, {}, {}, {}, {}, { false }, {}, {}, {})
        val a = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        a.setContent { OpenYTheme(s) { RideScreen(s, none) {} } }
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
        return a.window.decorView.compose()!!.semanticsOwner.rootSemanticsNode.texts()
    }

    @Test fun offersToPairOnlyWithoutABike() {
        assertEquals(1, rideTab().count { it == "Pair your bike" })
        prefs.edit().putString("qr", "x").commit()
        assertEquals(0, rideTab().count { it == "Pair your bike" })
    }

    @Test fun anEmptyDashboardSaysSo() {
        prefs.edit().putString("widgets", "[]").putBoolean("linkAdded", true).commit()
        assertEquals(1, rideTab().count { it == "Empty dashboard" })
    }
}
