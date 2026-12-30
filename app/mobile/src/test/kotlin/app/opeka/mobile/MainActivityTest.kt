package app.opeka.mobile

import android.app.Application
import android.content.pm.ApplicationInfo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.mobile.data.LogStore
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Settings
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.ui.LogViewModel
import java.time.LocalDate
import kotlinx.coroutines.flow.first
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
        // AndroidX gives the view models of every test the application of the first one, and so its files.
        val app = ViewModelProvider(compose.activity)[LogViewModel::class.java].getApplication<Application>()
        runBlocking { Settings(app).clear() }
        // Its screens still read the database.
        compose.activityRule.scenario.close()
        RideDatabase.closeShared()
        check(app.deleteDatabase(RideDatabase.FILE_NAME))
    }

    private fun waitFor(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun press(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    // UI-14
    @Test
    fun `the first start ends on Home, which lists what a plan needs`() {
        waitFor("Start")
        press("Start")
        press("Next")
        press("None of this applies")
        press("Beginner")
        press("Next")
        press("No race")
        press("Next")
        press("This device")
        press("Next")
        press("Later")
        // UI-18
        waitFor("Skip the tour")
        compose.onNodeWithText("Skip the tour").performClick()
        waitFor("Your plan")
        waitFor("• Your time to train, all four values")
        // Both answers were saved, or this would be on the list too.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("• Your A race, or what you train for").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("+ New Workout").assertExists()
    }

    // SYS-24
    @Test
    fun `without a server the plan is made here, once everything is entered`() {
        waitFor("Start")
        val dao = RideDatabase.get(compose.activity).own()
        val log = LogStore(dao)
        val today = LocalDate.now().toString()
        runBlocking {
            listOf(Stat.WEEKDAY_MORNING, Stat.WEEKDAY_EVENING, Stat.WEEKEND_MORNING, Stat.WEEKEND_EVENING).forEach { log.add(UserStat(it.wire, today, 7200.0)) }
            log.add(UserStat(Stat.LEVEL.wire, today, text = "beginner"))
            log.add(UserStat(Stat.TRAINING_FOR.wire, today, text = "sprint"))
        }
        // The app notices by itself.
        compose.waitUntil(20_000) { SeasonPlan.read(runBlocking { dao.plan() }?.json)?.workouts.orEmpty().size > 40 }
        compose.waitUntil(5_000) { runBlocking { dao.watchOwn().first() } != null }
    }

    // SYS-15
    @Test
    fun `backup is turned off`() {
        val flags = compose.activity.applicationInfo.flags
        assertEquals(0, flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }
}
