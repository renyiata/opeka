package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.ftms.Readings
import app.opeka.core.ride.RideState
import app.opeka.core.ride.RideStatus
import app.opeka.core.ride.TrainerProblem
import app.opeka.core.route.TimeOfDay
import app.opeka.core.route.Weather
import app.opeka.core.route.WorldLook
import app.opeka.core.route.WorldTheme
import app.opeka.core.workout.Role
import app.opeka.core.workout.WorkoutStep
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Native graphics, because the default measures text with made-up sizes.
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h850dp-xxhdpi")
class RideScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var ride by mutableStateOf(TestRides.riding)
    private var taps = 0

    /** Null on a phone. */
    private var world by mutableStateOf<RideWorld?>(null)

    private fun world(isOn: Boolean, notice: String? = null): RideWorld =
        RideWorld(isOn, worldLook, { world = world(it) }, { theme, time, weather -> chosen += WorldLook(theme, time, weather) }, notice) { _, modifier -> Box(modifier.testTag("3D")) }

    private val chosen = mutableListOf<WorldLook>()
    private var worldLook = WorldLook(WorldTheme.MOUNTAIN, TimeOfDay.SUNSET)

    private fun show(state: RideState) {
        ride = state
        compose.setContent { RideScreen(ride, { taps++ }, world = world) }
    }

    private fun assertTextFits(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        // The button merges its text, so look for the text itself.
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read -> assertTrue(read(layouts)) }
        assertFalse("the text is cut off", layouts.single().multiParagraph.didExceedMaxLines)
    }

    /** Every state must keep all numbers on screen, and shows none of the old buttons (RIDE-4, RIDE-11). */
    private fun checkEveryState() {
        show(TestRides.riding)
        val bottom = compose.onRoot().getUnclippedBoundsInRoot().bottom
        val states = RideStatus.entries.map { TestRides.riding.copy(status = it, clockRuns = it !in STANDING) } + listOf(
            TestRides.riding.copy(status = RideStatus.RECONNECTING, clockRuns = false, offerTrainerChoices = true),
            TestRides.riding.copy(status = RideStatus.RELEASED, offerLowerIntensity = true),
            TestRides.riding.copy(problem = TrainerProblem.TARGET_FAILED),
            TestRides.riding.copy(withoutTrainer = true),
        )
        states.forEach { state ->
            ride = state
            compose.waitForIdle()
            val name = "${state.status}, choices ${state.offerTrainerChoices}"
            listOf("Pause", "−5%", "+5%", "+1 min", "Skip step", "End ride").forEach { compose.onNodeWithText(it).assertDoesNotExist() }

            val next = compose.onNodeWithText("Next: recover 5:00 at 77 W").assertIsDisplayed()
            val elapsed = compose.onNodeWithText("29:18 elapsed").assertIsDisplayed()
            assertTrue("$name: the progress line is at the bottom", bottom - elapsed.getUnclippedBoundsInRoot().bottom < 40.dp)
            assertTrue(
                "$name: the numbers run into the progress line",
                next.getUnclippedBoundsInRoot().bottom <= elapsed.getUnclippedBoundsInRoot().top,
            )
            val target = compose.onNodeWithText("Target", substring = true).assertIsDisplayed()
            assertTrue(
                "$name: the target runs into the progress line",
                target.getUnclippedBoundsInRoot().bottom <= elapsed.getUnclippedBoundsInRoot().top,
            )
            if (state.offerTrainerChoices) {
                listOf("Keep trying", "Continue without trainer", "Finish and save").forEach { compose.onNodeWithText(it).assertIsDisplayed().assertHeightIsAtLeast(48.dp) }
                assertTextFits("Continue without trainer")
            }
            if (state.canEnd && !state.offerTrainerChoices) compose.onNodeWithText("End workout early").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            state.notice()?.let { notice ->
                val message = compose.onNodeWithText(notice.title, substring = true).assertIsDisplayed().getUnclippedBoundsInRoot()
                val power = compose.onNodeWithText("Power").getUnclippedBoundsInRoot()
                if (!state.canEnd) assertTrue("$name: the message covers the power", message.bottom <= power.top)
            }
        }
    }

    @Test
    @Config(qualifiers = "w1480dp-h924dp-xhdpi")
    fun `everything fits on the tablet`() = checkEveryState()

    @Test
    @Config(qualifiers = "w924dp-h1480dp-xhdpi")
    fun `everything fits on the tablet held upright`() = checkEveryState()

    @Test
    fun `everything fits on the phone`() = checkEveryState()

    // RIDE-12: watts instead of percentages of an FTP that isn't known
    @Test
    fun `a ride by feel changes by 5 W and shows no percentage`() {
        show(TestRides.riding.copy(byFeel = true, hasFtp = false, offerLowerIntensity = true))
        listOf("−5 W", "+5 W").forEach { compose.onNodeWithText(it).assertIsDisplayed().performClick() }
        assertEquals(2, taps)
        compose.onNodeWithText("Lower the target by 5 W?").assertIsDisplayed()
        compose.onNodeWithText("By feel").assertIsDisplayed()
        compose.onAllNodesWithText("%", substring = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w850dp-h380dp-xxhdpi")
    fun `everything fits on the phone on its side`() = checkEveryState()

    // VIEW-8
    @Test
    @Config(qualifiers = "w1480dp-h924dp-xhdpi")
    fun `everything fits over the 3D view`() {
        world = world(true)
        checkEveryState()
    }

    // VIEW-8
    @Test
    @Config(qualifiers = "w924dp-h1480dp-xhdpi")
    fun `everything fits over the 3D view held upright`() {
        world = world(true)
        checkEveryState()
    }

    // VIEW-8
    @Test
    @Config(qualifiers = "w960dp-h600dp-xhdpi")
    fun `everything fits over the 3D view on a small tablet`() {
        world = world(true)
        checkEveryState()
    }

    // VIEW-1
    @Test
    @Config(qualifiers = "w1480dp-h924dp-xhdpi")
    fun `the view changes during a ride, and the popup still acts on the ride`() {
        world = world(false)
        show(TestRides.riding)
        compose.onNodeWithTag("3D").assertDoesNotExist()
        compose.onNodeWithText("3D view").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("3D").assertExists()
        ride = TestRides.riding.copy(status = RideStatus.PAUSED, clockRuns = false)
        compose.onNodeWithText("End workout early").performClick()
        assertEquals("it asks first", 0, taps)
        compose.onNodeWithText("End and save").performClick()
        assertEquals(1, taps)
        compose.onNodeWithText("Standard view").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("3D").assertDoesNotExist()
        compose.onNodeWithText("3D view").assertIsDisplayed()
    }

    // VIEW-12: nine choices in one row would be cut off
    @Test
    @Config(qualifiers = "w800dp-h1280dp-port-xhdpi")
    fun `on a tablet held upright, the weather has a row of its own`() {
        world = world(true)
        show(TestRides.riding.copy(status = RideStatus.READY, started = false))
        val (time, weather) = listOf("Midday", "Snow").map { compose.onNodeWithText(it).assertIsDisplayed().getUnclippedBoundsInRoot() }
        assertTrue(weather.top >= time.bottom)
        assertTrue("wide enough for its text", weather.right - weather.left >= 72.dp)
    }

    // VIEW-12
    @Test
    @Config(qualifiers = "w1480dp-h924dp-xhdpi")
    fun `the world, its time of day and its weather can be chosen only before the start`() {
        world = world(true)
        show(TestRides.riding.copy(status = RideStatus.READY, started = false))
        listOf("Sunset coast", "Retro platformer", "Dawn", "Midday", "Sunset", "Night", "Fog", "Rain", "Snow").forEach { compose.onNodeWithText(it).assertIsDisplayed().performClick() }
        assertEquals(
            listOf(WorldLook(WorldTheme.COAST, TimeOfDay.SUNSET), WorldLook(WorldTheme.PLATFORMER, TimeOfDay.SUNSET)) +
                WorldTheme.MOUNTAIN.times.map { WorldLook(WorldTheme.MOUNTAIN, it) } +
                listOf(Weather.FOG, Weather.RAIN, Weather.SNOW).map { WorldLook(WorldTheme.MOUNTAIN, TimeOfDay.SUNSET, it) },
            chosen,
        )
        compose.onNodeWithText("Dusk").assertDoesNotExist()
        worldLook = WorldLook(WorldTheme.COAST, TimeOfDay.DUSK)
        world = world(true)
        compose.onNodeWithText("Dusk").assertIsDisplayed()
        compose.onNodeWithText("Night").assertDoesNotExist()
        ride = TestRides.riding
        compose.onNodeWithText("Dawn").assertDoesNotExist()
    }

    // VIEW-4
    @Test
    @Config(qualifiers = "w1480dp-h924dp-xhdpi")
    fun `the standard screen says why it is back`() {
        world = world(false, "The 3D view stopped. Your ride continues.")
        show(TestRides.riding)
        compose.onNodeWithText("The 3D view stopped.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("3D view").assertIsDisplayed()
    }

    // VIEW-1
    @Test
    fun `there is no switch without a 3D view`() {
        show(TestRides.riding)
        compose.onNodeWithText("3D view").assertDoesNotExist()
    }

    // Section 13: "With 3D off, the ride screen behaves exactly as before." The switch only moves the rest down a little.
    @Test
    @Config(qualifiers = "w1480dp-h924dp-xhdpi")
    fun `with the 3D view off, only the switch is new`() {
        fun texts() = compose.onAllNodes(hasText("", substring = true), useUnmergedTree = true).run {
            fetchSemanticsNodes().indices.map { get(it) }.map { node ->
                node.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString() to node.fetchSemanticsNode().size.height
            }
        }
        show(TestRides.riding)
        val without = texts()
        assertTrue(without.size > 5)
        world = world(false)
        compose.waitForIdle()
        assertEquals(without, texts().filter { (text, _) -> text != "3D view" })
    }

    // RIDE-3
    @Test
    fun `it shows power, target, cadence, time left and the next step`() {
        show(TestRides.riding)
        listOf("134 W", "Target 133 W · 95%", "86 rpm", "5:42", "Work 2 of 3", "Next: recover 5:00 at 77 W").forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
        }
    }

    // RIDE-3
    @Test
    fun `missing readings show dashes, not zero`() {
        show(TestRides.riding.copy(readings = Readings(null, null, null, trainerSendsCadence = true)))
        compose.onNodeWithText("-- W").assertIsDisplayed()
        compose.onNodeWithText("-- rpm").assertIsDisplayed()
    }

    // RIDE-6
    @Test
    fun `a release shows the released target`() {
        show(TestRides.riding.copy(status = RideStatus.RELEASED, sentWatts = 50))
        compose.onNodeWithText("Target 50 W · released").assertIsDisplayed()
        compose.onNodeWithText("Spin up to continue", substring = true).assertIsDisplayed()
    }

    // RIDE-6
    @Test
    fun `it says so when the trainer sends no cadence`() {
        show(TestRides.riding.copy(readings = Readings(null, null, 82, trainerSendsCadence = false)))
        compose.onNodeWithText("The trainer sends no cadence", substring = true).assertIsDisplayed()
    }

    // RIDE-4
    @Test
    fun `a pause shows how to go on, and ending takes two taps`() {
        val paused = TestRides.riding.copy(status = RideStatus.PAUSED, clockRuns = false)
        show(paused)
        compose.onNodeWithText("Keep pedaling to resume.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Resume").assertDoesNotExist()
        compose.onNodeWithText("End workout early").performClick()
        assertEquals(0, taps)
        compose.onNodeWithText("Go back").performClick()
        compose.onNodeWithText("End workout early").performClick()
        // Pedaling again answers the question.
        ride = TestRides.riding
        compose.onNodeWithText("End and save").assertDoesNotExist()
        ride = paused
        compose.onNodeWithText("End and save").assertDoesNotExist()
        compose.onNodeWithText("End workout early").performClick()
        compose.onNodeWithText("End and save").performClick()
        assertEquals(1, taps)
    }

    // RIDE-4
    @Test
    fun `a trainer without cadence can't see me spin up, so it has Resume`() {
        show(TestRides.riding.copy(status = RideStatus.PAUSED, clockRuns = false, readings = Readings(null, null, 0, trainerSendsCadence = false)))
        compose.onNodeWithText("Resume").performClick()
        assertEquals(1, taps)
    }

    // RIDE-1
    @Test
    fun `without a trainer nothing can pause, so the ride can always be ended`() {
        show(TestRides.riding.copy(withoutTrainer = true))
        compose.onNodeWithText("End workout early").performClick()
        compose.onNodeWithText("End and save").performClick()
        assertEquals(1, taps)
    }

    @Test
    fun `before the start only Cancel works`() {
        show(TestRides.riding.copy(status = RideStatus.READY, started = false))
        compose.onNodeWithText("Start pedaling.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(1, taps)
        ride = ride.copy(status = RideStatus.CONNECTING)
        compose.onNodeWithText("Cancel").assertIsDisplayed()
    }

    // VIEW-8
    @Test
    @Config(qualifiers = "w1480dp-h924dp-xhdpi")
    fun `over 3D the top line goes after 5 seconds, and the switch stays`() {
        world = world(true)
        show(TestRides.riding.copy(workoutMs = 4_000))
        compose.onNodeWithText("Trainer connected").assertIsDisplayed()
        val place = compose.onNodeWithText("Standard view").getUnclippedBoundsInRoot()
        ride = ride.copy(workoutMs = 5_000)
        compose.onNodeWithText("Trainer connected").assertDoesNotExist()
        assertEquals(place, compose.onNodeWithText("Standard view").assertIsDisplayed().getUnclippedBoundsInRoot())
        ride = ride.copy(status = RideStatus.SIGNAL_LOST)
        compose.onNodeWithText("Signal lost").assertIsDisplayed()
        world = world(false)
        ride = TestRides.riding
        compose.onNodeWithText("Trainer connected").assertIsDisplayed()
    }

    // RIDE-1
    @Test
    fun `losing the trainer for long offers three choices`() {
        show(TestRides.riding.copy(status = RideStatus.RECONNECTING, offerTrainerChoices = true))
        listOf("Keep trying", "Continue without trainer", "Finish and save").forEach {
            compose.onNodeWithText(it).assertIsDisplayed().performClick()
        }
        assertEquals(3, taps)
    }

    // RIDE-3
    @Test
    fun `a tap on the graph switches between the workout and this step`() {
        ride = TestRides.riding
        val trace = (0L..1758L).map { TracePoint(it * 1000, (120 + 25 * sin(it / 9.0)).toInt(), 84 + 5 * sin(it / 17.0)) }
        compose.setContent { RideScreen(ride, { taps++ }, trace = trace) }
        compose.onNodeWithContentDescription("Whole workout with power and cadence").performClick()
        compose.onNodeWithContentDescription("This step with power and cadence").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Whole workout with power and cadence").assertIsDisplayed()
        assertEquals("the trainer gets no command", 0, taps)
    }

    // TEST-1
    @Test
    fun `the ramp of a test has no buttons`() {
        val ramp = List(3) { WorkoutStep(Role.TEST, 60, 50.0 + 6 * it, 50.0 + 6 * it, null) }
        val ride = TestRides.riding.copy(steps = ramp, stepsMs = List(3) { 60_000L }, stepIndex = 1, step = ramp[1], nextStep = ramp[2])
        compose.setContent { RideScreen(ride, { taps++ }, world = world) }
        listOf("Pause", "Stop test").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText("stop pedaling", substring = true, ignoreCase = true).assertIsDisplayed()
    }

    private companion object {
        val STANDING = setOf(
            RideStatus.PAUSED, RideStatus.PAUSED_BY_RIDER, RideStatus.RECONNECTING, RideStatus.WAITING_FOR_PEDALING, RideStatus.CONTROL_REFUSED,
            RideStatus.COUNTDOWN,
        )
    }
}
