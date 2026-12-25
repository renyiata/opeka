package app.opeka.mobile

import android.app.AlertDialog
import android.app.Application
import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.compose.material3.Text
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.window.Dialog
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.Settings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

/** SYS-21: what other apps can see of the window. */
@RunWith(AndroidJUnit4::class)
class RideOnlyActivityTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @After
    fun tearDown() {
        RideDatabase.closeShared()
        runBlocking { Settings(app).clear() }
    }

    private val MainActivity.isSecure get() = window.attributes.flags and FLAG_SECURE != 0

    @Test
    fun `a ride-only device shields its window and every dialog`() {
        runBlocking { RideDatabase.becomeRideOnly(app, "server-1") }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertTrue(activity.isSecure)
                assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, activity.window.decorView.importantForAutofill)
                assertEquals(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS, activity.window.decorView.importantForContentCapture)
                // Ride mode has no dialogs. If one is ever added, it must not be readable either.
                activity.addContentView(
                    ComposeView(activity).apply { setContent { Dialog({}) { Text("Invented") } } },
                    android.view.ViewGroup.LayoutParams(100, 100),
                )
            }
            ShadowLooper.idleMainLooper()
            val dialog = ShadowDialog.getLatestDialog()
            assertNotNull(dialog)
            assertTrue(dialog !is AlertDialog && dialog.window!!.attributes.flags and FLAG_SECURE != 0)
        }
    }

    @Test
    fun `a full device stays as it was`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { assertTrue(!it.isSecure) }
        }
    }
}
