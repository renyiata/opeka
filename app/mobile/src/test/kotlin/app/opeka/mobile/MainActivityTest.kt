package app.opeka.mobile

import android.content.pm.ApplicationInfo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.Settings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @After
    fun tearDown() {
        runBlocking { Settings(compose.activity).clear() }
        // Its screens still read the database.
        compose.activityRule.scenario.close()
        RideDatabase.closeShared()
    }

    private fun waitFor(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun press(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    // UI-14
    @Test
    fun `the first start ends on Home, which lists what a plan needs`() {
        waitFor("Start")
        press("Start")
        press("None of this applies")
        press("Beginner")
        press("Next")
        press("No race")
        press("Next")
        press("Next")
        press("Use only this device")
        press("Later")
        waitFor("Your plan")
        waitFor("• Your time to train, all four values")
        // Both answers were saved, or this would be on the list too.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("• Your A race, or what you train for").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("+ New Workout").assertExists()
    }

    // SYS-15
    @Test
    fun `backup is turned off`() {
        val flags = compose.activity.applicationInfo.flags
        assertEquals(0, flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }
}
