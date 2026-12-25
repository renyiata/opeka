package app.opeka.mobile

import android.content.pm.ApplicationInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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

    // SYS-17
    @Test
    fun `the first start asks for an FTP, then shows Home`() {
        waitFor("Save FTP")
        compose.onNode(hasSetTextAction()).performTextInput("140")
        compose.onNodeWithText("Save FTP").performClick()
        waitFor("Nothing planned today.")
        compose.onNodeWithText("+ New Workout").assertExists()
    }

    // SYS-15
    @Test
    fun `backup is turned off`() {
        val flags = compose.activity.applicationInfo.flags
        assertEquals(0, flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }
}
