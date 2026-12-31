package app.opeka.mobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.route.ViewPreset
import app.opeka.core.route.ViewSetup
import app.opeka.core.route.ViewToggle
import app.opeka.core.workout.SampleWorkouts
import app.opeka.core.workout.WorkoutJson
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.PlannedWorkout
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.sync.RideOnlySwitch.Check
import app.opeka.mobile.sync.RideOnlySwitch.Obstacle
import app.opeka.mobile.sync.SyncProblem
import app.opeka.mobile.sync.TestRoot
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** SYS-18, SYS-19 and SYS-21 on the screen. */
@RunWith(AndroidJUnit4::class)
class RideOnlyAppTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.parse("2027-01-05")
    private val steps = Json.parseToJsonElement(WorkoutJson.write(SampleWorkouts.load().first { it.id == "endurance-45" })).jsonObject
    private val plan = SeasonPlan(
        listOf("2027-01-05" to "Ride of today", "2027-01-07" to "Later ride").map { (day, name) ->
            PlannedWorkout(id = name, day = day, part = "evening", sport = LoggedSport.INDOOR_BIKE, name = name, minutes = 45, rpe = 3.5, ride = steps)
        },
    )
    private val connected = SyncUi(address = "https://opeka.example.com", lastSyncAt = Instant.parse("2027-01-05T12:00:00Z"))
    private var ui by mutableStateOf(TestRides.home)
    private var sync by mutableStateOf(connected)
    private var device by mutableStateOf(DeviceUi())
    private val done = mutableListOf<String>()
    private var answers: RideAnswers? = null

    private var view by mutableStateOf(ViewSetup(ViewPreset.HIGH))

    private fun show() = compose.setContent {
        RideOnlyApp(
            ui,
            RideActions(startWorkout = { id, _ -> done += "ride $id" }, leaveFinish = { done += "leave" }),
            LogUi.of(emptyList(), emptyList(), emptyMap(), today, ZoneId.of("UTC"), plan),
            HistoryActions(detail = { flowOf(TestRides.detail) }, answer = { _, new, _ -> answers = new }),
            sync,
            SyncActions(),
            device,
            DeviceActions(
                enroll = { server, code -> done += "code $code at ${server.address}" },
                sendToOther = { done += "send $it" },
                checkErase = { done += "check" },
            ),
            view = ViewChoice(view, { view = view.copy(preset = it) }, { part, on -> view = view.copy(off = if (on) view.off - part else view.off + part) }),
        )
    }

    /** No keyboard, no other window, and no way to the rest of the app. */
    private fun assertNothingElse() {
        compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        compose.onAllNodes(isDialog()).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        compose.onAllNodes(isPopup()).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        for (other in listOf("Calendar", "Analytics", "Reports", "User stats", "Notes", LOG_INJURY, "Why did you stop early?", "Fuel")) {
            compose.onAllNodes(hasText(other, substring = true)).fetchSemanticsNodes().let { assertEquals(other, 0, it.size) }
        }
    }

    private fun tap(vararg keys: String) = keys.forEach { compose.onNode(hasTextExactly(it)).performScrollTo().performClick() }

    // UI-1
    @Test
    fun `only the rides of today are shown`() {
        show()
        assertNothingElse()
        compose.onNodeWithText("Later ride").assertDoesNotExist()
        compose.onNodeWithText("Ride of today").performClick()
        compose.onNodeWithText("Ride").performScrollTo().performClick()
        assertEquals(listOf("ride Ride of today"), done)
    }

    @Test
    fun `RPE and heart rate are entered on the built-in pad, and nothing asks why`() {
        ui = TestRides.home.copy(finished = FinishedRide("ride-1"))
        show()
        assertNothingElse()
        compose.onNodeWithText("Your phone asks for the reason.", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        // 77 is no RPE, so the second digit is ignored.
        tap("7", "7")
        compose.onNodeWithText("Average HR (bpm)").performScrollTo().performClick()
        tap("1", "4", "1", "5")
        tap("Save")
        assertEquals(listOf<Any?>(7, 141, null), listOf(answers?.rpe, answers?.avgHr, answers?.reason))
        assertEquals(listOf("leave"), done)
    }

    // VIEW-14, SYS-21
    @Test
    fun `the detail of the 3D view and its debug switches are in the settings of the tablet`() {
        show()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Low detail").performScrollTo().performClick()
        assertEquals(ViewPreset.LOW, view.preset)
        compose.onNodeWithText("Light around lamps").assertDoesNotExist()
        compose.onNodeWithText("Debug switches").performScrollTo().performClick()
        assertNothingElse()
        ViewToggle.entries.forEach { compose.onNodeWithText(it.title).performScrollTo().performClick() }
        assertEquals(ViewToggle.entries.toSet(), view.off)
        compose.onNodeWithText("On-target effect").performScrollTo().performClick()
        assertEquals(ViewToggle.entries.toSet() - ViewToggle.CUE, view.off)
    }

    // SYS-22
    @Test
    fun `the tablet shows its server and the fingerprint of the saved certificate`() {
        sync = connected.copy(certificate = TestRoot.ENCODED)
        show()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText(TestRoot.FINGERPRINT.take(23), substring = true).performScrollTo().assertIsDisplayed()
    }

    // SYS-20, SYS-24
    @Test
    fun `the tablet asks before sending rides to another server, and can be erased`() {
        device = DeviceUi(ridesForOther = 2)
        show()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("2 rides were not sent", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Stay with the earlier server").performScrollTo().performClick()
        compose.onNodeWithText("Use this server and send them").performScrollTo().performClick()
        device = DeviceUi()
        compose.onNodeWithText("Disconnect").assertDoesNotExist()
        compose.onNodeWithText("Erase this device").performScrollTo().performClick()
        assertNothingElse()
        compose.onNodeWithText("Check this device").performScrollTo().performClick()
        assertEquals(listOf("send false", "send true", "check"), done)
    }

    @Test
    fun `what is entered is marked as sensitive`() {
        ui = TestRides.home.copy(finished = FinishedRide("ride-1"))
        show()
        val sensitive = SemanticsMatcher.expectValue(SemanticsProperties.IsSensitiveData, true)
        compose.onNode(hasText("Average HR (bpm)") and sensitive).assertExists()
        compose.onNode(hasText("5") and hasAnyAncestor(sensitive)).assertExists()
    }

    @Test
    fun `a new code is entered without the keyboard`() {
        sync = connected.copy(problem = SyncProblem.LOGIN)
        show()
        compose.onNodeWithText("This tablet is not connected.", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").performClick()
        assertNothingElse()
        compose.onNodeWithText("Connect").performScrollTo().assertIsNotEnabled()
        "12345678".forEach { tap(it.toString()) }
        tap("Connect")
        assertEquals(listOf("code 12345678 at https://opeka.example.com"), done)
    }

    // SYS-20
    @Test
    fun `the switch explains what is in the way and asks before removing anything`() {
        val actions = DeviceActions(check = { done += "check" }, uploadDeclined = { done += "upload" })
        compose.setContent { BecomeRideOnlyScreen(device, actions, sync, SyncActions()) {} }
        compose.onNodeWithText("Nothing is removed yet.", substring = true).assertExists()
        compose.onNodeWithText("Check this tablet").performClick()
        device = DeviceUi(check = Check.Blocked(Obstacle.DECLINED, 2))
        compose.onNodeWithText("Upload them now").performClick()
        assertEquals(listOf("check", "upload"), done)
        compose.onNodeWithText("Connect").assertDoesNotExist()
        device = DeviceUi(check = Check.Safe(3, 40))
        compose.onNodeWithText("3 rides and 40 other entries", substring = true).assertExists()
        compose.onNodeWithText("Connect").assertDoesNotExist()
        compose.onNodeWithText("Remove it from this tablet").performClick()
        compose.onNodeWithText("Connect").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Change server").assertDoesNotExist()
        // SYS-22: a new tablet has no server yet
        sync = SyncUi()
        compose.onNodeWithText("Connect").assertDoesNotExist()
        compose.onNodeWithText("Next").performScrollTo().assertIsNotEnabled()
    }

    // SYS-19
    @Test
    fun `the phone shows the code only while it works`() {
        val actions = DeviceActions(newCode = { device = DeviceUi(code = "12345678") }, forgetCode = { done += "forget" })
        compose.setContent { AddTabletScreen(device, actions) {} }
        compose.onNodeWithText("Show a code").performClick()
        compose.onNodeWithText("1234 5678").assertIsDisplayed()
        device = DeviceUi()
        compose.onNodeWithText("1234 5678").assertDoesNotExist()
    }
}
