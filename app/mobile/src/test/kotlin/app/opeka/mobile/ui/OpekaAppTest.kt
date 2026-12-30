package app.opeka.mobile.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.DisplayUnit
import app.opeka.core.planning.DayChange
import app.opeka.core.planning.NewRules
import app.opeka.core.ride.EndReason
import app.opeka.core.ride.TrainerProblem
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.WeightUnit
import app.opeka.core.workout.FirstTest
import app.opeka.core.workout.WorkoutJson
import app.opeka.mobile.data.BodyWeight
import app.opeka.mobile.data.CustomWorkout
import app.opeka.mobile.data.Equipment
import app.opeka.mobile.data.Exercise
import app.opeka.mobile.data.InjuryCheck
import app.opeka.mobile.data.InjuryIllness
import app.opeka.mobile.data.LogEntry
import app.opeka.mobile.data.LogRecord
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.MonthReview
import app.opeka.mobile.data.Note
import app.opeka.mobile.data.PlanChange
import app.opeka.mobile.data.PlannedWorkout
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.RaceEstimate
import app.opeka.mobile.data.RecordWork
import app.opeka.mobile.data.Review
import app.opeka.mobile.data.ReviewAnswer
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.RideDetail
import app.opeka.mobile.data.RideSummary
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.SleepScore
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.TestPlans
import app.opeka.mobile.data.TrainingReadiness
import app.opeka.mobile.data.UnfinishedRide
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.Wear
import app.opeka.mobile.data.WeeklySeries
import app.opeka.mobile.data.WeightPhase
import app.opeka.mobile.data.rideOrNull
import app.opeka.mobile.data.strengthOrNull
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class OpekaAppTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.parse("2027-01-05")
    private var ui by mutableStateOf(TestRides.home)
    private var log by mutableStateOf(LogUi(today, loaded = true))
    private val started = mutableListOf<String>()
    private val saved = mutableListOf<RideAnswers>()
    private val added = mutableListOf<LogRecord>()
    private val deleted = mutableListOf<String>()
    private val replaced = mutableListOf<Pair<String, LogRecord>>()
    private var corrected: LogRecord? = null
    private val changes = mutableListOf<Pair<String, PlanChange>>()
    private val savedAll = mutableListOf<RecordWork>()
    private val said = mutableListOf<String>()
    private val newFtp = mutableListOf<Int>()
    private val savedExercises = mutableListOf<List<ExerciseChange>>()
    private val answers = mutableListOf<Pair<String, List<ReviewAnswer>>>()
    private val stalls = mutableListOf<Pair<String, List<String>?>>()
    private val approvedRules = mutableListOf<String>()
    private val checked = mutableListOf<Triple<String, String, String>>()
    private var answering by mutableStateOf(ServerSaving())
    private val newHere = TestRides.home.copy(ftpWatts = null)
    private var savedFtp: Int? = null
    private var firstTest: FirstTest? = null
    private var tookOther = false
    private var savesTourLater = false
    private var reminders by mutableStateOf(ReminderChoice())

    private val run = CustomWorkout(LoggedSport.RUN, "Easy", "2027-01-05", 1800, targetRpe = 4.0)

    private fun logOf(vararg records: LogRecord, rides: List<RideSummary> = emptyList(), plan: SeasonPlan? = null): LogUi {
        val entries = records.mapIndexed { index, record -> LogEntry("log-$index", record) }
        return LogUi.of(entries, rides, emptyMap(), today, ZoneId.of("UTC"), plan)
    }

    private fun show(state: RideUi, logged: LogUi = log) {
        ui = state
        log = logged
        val actions = RideActions(
            saveFtp = { savedFtp = it },
            useOtherFtp = { tookOther = true },
            startWorkout = { id, test -> started += id; firstTest = test },
            leaveFinish = { ui = ui.copy(finished = null) },
            leaveFirstStart = { ui = ui.copy(introduced = true, wantsTour = it) },
            wantTour = { if (it || !savesTourLater) ui = ui.copy(wantsTour = it) },
        )
        val history = HistoryActions(
            detail = { flowOf(TestRides.detail) },
            answer = { _, answers, _ -> saved += answers },
            delete = deleted::add,
        )
        val logActions = LogActions(
            added::add, { _, record, _ -> corrected = record }, deleted::add, { id, it -> changes += id to it }, { savedAll += it }, { id, it -> replaced += id to it },
            { changes, saved ->
                savedExercises += changes
                saved()
            },
            { review, given -> answers += review to given },
            { log = log.copy(dismissed = log.dismissed + it) },
            { review, causes -> stalls += review to causes },
            { review, part, answer -> checked += Triple(review, part, answer) },
            { approvedRules += it; log = log.copy(newRules = null) },
            { log = log.copy(asksMorning = false, morningOff = it) },
        )
        val voice = object : TourVoice {
            override suspend fun say(text: String): Boolean {
                said += text
                return true
            }
            override fun hush() = Unit
            override fun close() = Unit
        }
        compose.setContent {
            CompositionLocalProvider(LocalTourVoice provides { voice }) { OpekaApp(ui, actions, log, logActions, history, answering = answering, reminders = reminders) }
        }
    }

    /** UI-1: a workout of today is opened from Home. */
    private fun openToday(name: String) = compose.onNode(hasText(name, substring = true) and hasClickAction()).performScrollTo().performClick()

    /** UI-7: the log is on its own tab. */
    private fun openLogOf(name: String) {
        openToday(name)
        compose.onNode(hasText("Log") and isSelectable()).performScrollTo().performClick()
    }

    private fun corner(name: String) = compose.onNodeWithContentDescription(name).performClick()

    private fun tab(name: String) = compose.onNodeWithContentDescription(name).performClick()

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    /** If the overview has the same word. */
    private fun tapLast(text: String) = compose.onAllNodesWithText(text).onLast().performScrollTo().performClick()

    private fun rate(title: String, value: Int) = compose.onNodeWithContentDescription(title).performScrollTo()
        .performSemanticsAction(SemanticsActions.SetProgress) { check(it(value.toFloat())) }

    private fun type(label: String, text: String) =
        compose.onNode(hasSetTextAction() and hasText(label)).performScrollTo().performTextInput(text)

    private fun press(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    /** The pages about my time and values, with 45 minutes on weekday evenings. */
    private fun timesAndValues(isShort: Boolean = false) {
        compose.onNodeWithText("Next").performScrollTo().assertIsNotEnabled()
        repeat(3) { compose.onNodeWithContentDescription("More, Weekday evening").performScrollTo().performClick() }
        // CAL-29: too little time is worth a word, but stops nothing.
        if (isShort) compose.onNodeWithText("Good to know").performScrollTo().assertIsDisplayed()
        press(if (isShort) "Continue anyway" else "Next")
        press("I don't know any of them")
    }

    /** UI-14, UI-18: the last two pages of the first start. */
    private fun endFirstStart(tour: Boolean = false, statsFirst: Boolean = false) {
        press(if (statsFirst) "Add injuries or exercises first" else "Next")
        press(if (tour) "Show me around" else "Not now")
    }

    private val timesSaved = listOf("available_weekday_morning_s" to 0.0, "available_weekday_evening_s" to 2700.0, "available_weekend_morning_s" to 0.0, "available_weekend_evening_s" to 0.0)
        .map { (name, seconds) -> UserStat(name, "2027-01-05", seconds) }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun `a new device outside the US starts in metric units (UI-15)`() {
        show(newHere, logOf())
        press("Start")
        press("Next")
        press("None of this applies")
        press("Beginner")
        press("Next")
        press("Yes, with a date")
        press("Next")
        press("Olympic")
        press("My race has other distances")
        compose.onNodeWithText("Swim (m)").performScrollTo().assertTextContains("1500")
        compose.onNodeWithText("Run (km)").performScrollTo().assertTextContains("10")
        compose.onNodeWithContentDescription("Back").performClick()
        press("No race")
        press("Next")
        timesAndValues()
        press("This device")
        press("Next")
        endFirstStart()
        assertEquals(
            listOf("units" to "metric", "pool" to "25m", "settling_in" to "swim bike run", "level" to "beginner", "training_for" to "none"),
            added.dropLast(4).map { (it as UserStat).name to it.text },
        )
    }

    @Test
    fun `units are chosen in User stats (UI-15)`() {
        show(TestRides.home, logOf(UserStat("easy_run_pace_s_per_mi", "2027-01-01", 482.8032)))
        tab("Settings")
        tap("User stats")
        compose.onNodeWithText("8:03 per mi").assertExists()
        compose.onNodeWithText("25 yd").assertExists()
        compose.onNode(hasText("Units") and hasClickAction()).performScrollTo().performClick()
        tap("Metric (km, kg)")
        assertEquals(UserStat("units", "2027-01-05", text = "metric"), added.single())
        log = logOf(UserStat("easy_run_pace_s_per_mi", "2027-01-01", 482.8032), UserStat("units", "2027-01-05", text = "metric"))
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("5:00 per km").assertExists()
        compose.onNodeWithText("25 yd").assertExists()
    }

    @Test
    fun `a race I did not start needs no times and no recovery (CAL-17)`() {
        val race = Race("Invented", today.minusDays(1).toString(), Race.A)
        show(TestRides.home, logOf(race))
        compose.onNodeWithText("What comes next?").performScrollTo().assertIsDisplayed()
        tap("I didn't start")
        assertEquals(race.copy(notStarted = true), corrected)
        log = logOf(race.copy(notStarted = true), Race("Next one", "2027-11-07", Race.A))
        compose.onNodeWithText("Enter your times").assertDoesNotExist()
        compose.onNodeWithText("What comes next?").assertDoesNotExist()
        tab("Settings")
        tap("User stats")
        compose.onNodeWithText("Did not start").assertExists()
        tap("Invented")
        compose.onNodeWithText("Run min").assertDoesNotExist()
        tap("I didn't start")
        compose.onNodeWithText("Run min").assertExists()
        tap("Save")
        assertEquals("the answer can be taken back", race, corrected)
    }

    // UI-14, CAL-20: a new user without a date
    @Test
    fun `the first start asks for all that a plan needs, and can lead to User stats`() {
        show(newHere, logOf())
        compose.onNodeWithContentDescription("Calendar").assertDoesNotExist()
        press("Start")
        press("Next")
        press("None of this applies")
        compose.onNodeWithText("Next").assertIsNotEnabled()
        press("Beginner")
        compose.onNodeWithText("Did you train about this much last week?").assertDoesNotExist()
        press("Next")
        press("Yes, no date yet")
        press("Next")
        compose.onNodeWithText("Next").performScrollTo().assertIsNotEnabled()
        press("Sprint")
        press("Next")
        timesAndValues(isShort = true)
        compose.onNodeWithText("Next").performScrollTo().assertIsNotEnabled()
        press("This device")
        press("Next")
        compose.onNodeWithText("Your first full week begins on Monday.", substring = true).assertExists()
        assertTrue("nothing is saved before the end", added.isEmpty())
        press("Add injuries or exercises first")
        assertTrue("nor before the last answer", added.isEmpty())
        press("Not now")
        assertEquals(false, ui.wantsTour)
        // The times come last: with them, the plan is made.
        assertEquals(
            listOf(UserStat("settling_in", "2027-01-05", text = "swim bike run"), UserStat("level", "2027-01-05", text = "beginner"), UserStat("training_for", "2027-01-05", text = "sprint")) + timesSaved,
            added.toList(),
        )
        compose.onNodeWithText("User stats").assertIsDisplayed()
        compose.onNodeWithContentDescription("Calendar").assertIsDisplayed()
    }

    // UI-14
    @Test
    fun `the first start can end without a race or a server`() {
        show(newHere, logOf())
        press("Start")
        press("Next")
        press("Something applies, or I'm not sure")
        compose.onNodeWithText("See a doctor", substring = true).performScrollTo().assertIsDisplayed()
        press("Continue")
        press("Advanced")
        compose.onNodeWithText("Next").performScrollTo().assertIsNotEnabled()
        press("No, or less")
        press("Next")
        press("No race")
        press("Next")
        timesAndValues(isShort = true)
        press("My own server")
        press("Next")
        press("Do this later")
        endFirstStart()
        assertEquals(listOf("swim bike run", "advanced", "beginner", "none"), added.dropLast(4).map { (it as UserStat).text })
        compose.onNodeWithText("Tuesday, January 5").assertIsDisplayed()
    }

    // UI-14, CAL-26: the app only finds out what I don't know
    @Test
    fun `values that I know are saved in the first start`() {
        show(newHere, logOf())
        press("Start")
        press("Next")
        press("None of this applies")
        press("Beginner")
        press("Next")
        press("No race")
        press("Next")
        compose.onNodeWithContentDescription("Less, Weekend morning").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithContentDescription("More, Weekend morning").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Weekend morning: 15 min").assertExists()
        press("Continue anyway")
        compose.onNodeWithText("Next").performScrollTo().assertIsNotEnabled()
        fun answers(text: String, at: Int) = compose.onAllNodesWithText(text)[at].performScrollTo().performClick()
        answers("I don't know", 0)
        answers("I know it", 1)
        type("Watts", "100")
        compose.onNodeWithText("I don't know any of them").assertDoesNotExist()
        compose.onNodeWithText("Next").performScrollTo().assertIsNotEnabled()
        answers("I know it", 2)
        type("Minutes", "12")
        type("Seconds", "30")
        press("Next")
        press("This device")
        press("Next")
        endFirstStart()
        val saved = added.map { it as UserStat }
        assertEquals("swim", saved.first().text)
        assertEquals(listOf("ftp" to 100.0, "easy_run_pace_s_per_mi" to 750.0), saved.filter { it.name in listOf("ftp", "easy_run_pace_s_per_mi", "pool_pace_s_per_100yd") }.map { it.name to it.value })
    }

    // UI-14, CAL-19: a race needs its name, date and course
    @Test
    fun `the first start asks for the whole race`() {
        show(newHere, logOf())
        press("Start")
        press("Next")
        press("None of this applies")
        press("Intermediate")
        press("Yes, about as much")
        press("Next")
        press("Yes, with a date")
        press("Next")
        compose.onNodeWithText("Next").performScrollTo().assertIsNotEnabled()
        press("Olympic")
        press("Next")
        type("Name", "Invented")
        compose.onNodeWithText("Next").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Date").performScrollTo().assertIsDisplayed()
    }

    // UI-14: nothing is lost on the way back
    @Test
    fun `going back in the first start keeps the answers`() {
        show(newHere, logOf())
        press("Start")
        press("Next")
        press("Something applies, or I'm not sure")
        compose.onNodeWithContentDescription("Back").performClick()
        press("None of this applies")
        press("Beginner")
        press("Next")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Beginner").performScrollTo().assertIsSelected()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Before you start").assertIsDisplayed()
    }

    /** Until the tour, which runs by itself, says [title]. */
    private fun waitForStop(title: String) {
        repeat(120) {
            if (compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()) return
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
        }
        compose.onNodeWithText(title).assertIsDisplayed()
    }

    private val stops = listOf("This is Home", "A workout", "Its log", "Your calendar", "Change your plan", "Your progress", "Your reviews", "Your settings", "You're all set")

    // UI-18
    @Test
    fun `the tour runs and speaks by itself, and changes nothing of mine`() {
        show(TestRides.home.copy(wantsTour = true), logOf())
        stops.forEach(::waitForStop)
        // It waits at the end, where it began.
        compose.mainClock.advanceTimeBy(60_000)
        compose.onNodeWithText("You're all set").assertExists()
        assertEquals("each page once, and in order", stops, said.map { it.substringBefore(".") }.distinct())
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("You're all set").assertDoesNotExist()
        compose.onNodeWithText("Tuesday, January 5").assertIsDisplayed()
        assertEquals(false, ui.wantsTour)
        assertTrue(added.isEmpty() && changes.isEmpty() && answers.isEmpty() && replaced.isEmpty() && savedAll.isEmpty())
    }

    // UI-18
    @Test
    fun `the tour opens the page it speaks about, and touches do nothing meanwhile`() {
        show(TestRides.home.copy(wantsTour = true), logOf())
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.onNodeWithContentDescription("Reports").performClick()
        compose.onNodeWithText("This is Home").assertIsDisplayed()
        repeat(5) { compose.onNodeWithContentDescription("Next step").performClick() }
        compose.onNodeWithText("Your progress").assertIsDisplayed()
        compose.onNodeWithContentDescription("Fitness, from 18 to 28").assertExists()
        compose.onNodeWithContentDescription("Next step").performClick()
        compose.onNodeWithText("Your first weekly review appears here", substring = true).assertExists()
    }

    // UI-18
    @Test
    fun `the tour can be paused, muted and turned back`() {
        show(TestRides.home.copy(wantsTour = true), logOf())
        compose.onNodeWithContentDescription("Pause").performClick()
        compose.mainClock.advanceTimeBy(60_000)
        compose.onNodeWithText("This is Home").assertIsDisplayed()
        compose.onNodeWithContentDescription("Previous step").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Next step").performClick()
        compose.onNodeWithText("A workout").assertIsDisplayed()
        compose.onNodeWithContentDescription("Previous step").performClick()
        compose.onNodeWithText("This is Home").assertIsDisplayed()
        compose.onNodeWithContentDescription("Sound off").performClick()
        val before = said.size
        compose.onNodeWithContentDescription("Go on").performClick()
        // Without a voice it goes on after the time it takes to read.
        waitForStop("Your calendar")
        assertEquals(before, said.size)
    }

    // UI-18, UI-10: a screen reader reads by itself, so nothing may move on or speak over it
    @Test
    fun `with a screen reader the tour waits at each step`() {
        shadowOf(ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        show(TestRides.home.copy(wantsTour = true), logOf())
        compose.mainClock.advanceTimeBy(60_000)
        compose.onNodeWithText("This is Home").assertIsDisplayed()
        assertEquals(emptyList<String>(), said)
        repeat(stops.size - 1) { compose.onNodeWithContentDescription("Next step").performClick() }
        compose.onNodeWithText("You're all set").assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        assertEquals(false, ui.wantsTour)
    }

    // UI-18, UI-1: the tablet's menu is hidden, and stays open during the tour
    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun `the tour opens the menu of the tablet`() {
        show(TestRides.home.copy(wantsTour = true), logOf())
        (stops.take(3) + "The menu" + stops.drop(3)).forEach(::waitForStop)
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("Tuesday, January 5").assertIsDisplayed()
        compose.onNode(hasText("Calendar") and isSelectable()).assertIsNotDisplayed()
    }

    // UI-18
    @Test
    fun `the tour can be skipped and shown again`() {
        show(TestRides.home.copy(wantsTour = true), logOf())
        compose.onNodeWithText("Skip the tour").performClick()
        compose.onNodeWithText("This is Home").assertDoesNotExist()
        assertEquals(false, ui.wantsTour)
        tab("Settings")
        tap("Show the tour again")
        compose.onNodeWithText("This is Home").assertIsDisplayed()
    }

    // UI-18: on a device, the end of the tour is saved a moment later
    @Test
    fun `the tour does not start over while its end is saved`() {
        savesTourLater = true
        show(TestRides.home.copy(wantsTour = true), logOf())
        compose.onNodeWithText("Skip the tour").performClick()
        compose.onNodeWithText("Tuesday, January 5").assertIsDisplayed()
        compose.onNodeWithText("This is Home").assertDoesNotExist()
        ui = ui.copy(wantsTour = false)
        savesTourLater = false
        tab("Settings")
        tap("Show the tour again")
        compose.onNodeWithText("This is Home").assertIsDisplayed()
    }

    // UI-18, UI-14: User stats come first if I chose them
    @Test
    fun `the tour waits until I am on Home`() {
        show(newHere, logOf())
        press("Start")
        press("Next")
        press("None of this applies")
        press("Beginner")
        press("Next")
        press("No race")
        press("Next")
        timesAndValues()
        press("This device")
        press("Next")
        endFirstStart(tour = true, statsFirst = true)
        assertEquals(true, ui.wantsTour)
        compose.onNodeWithText("This is Home").assertDoesNotExist()
        compose.onNodeWithText("User stats").assertIsDisplayed()
        tab("Home")
        compose.onNodeWithText("This is Home").assertIsDisplayed()
    }

    // UI-14: never for someone who already uses the app
    @Test
    fun `a device with an FTP never shows the first start`() {
        show(TestRides.home.copy(introduced = false), logOf())
        compose.onNodeWithText("Welcome to Opeka").assertDoesNotExist()
        compose.onNodeWithText("Tuesday, January 5").assertIsDisplayed()
    }

    // UI-14
    @Test
    fun `home lists what a plan still needs until there is one`() {
        show(TestRides.home, logOf(UserStat("training_for", "2027-01-05", text = "none"), UserStat("ftp", "2027-01-05", 140.0)))
        compose.onNodeWithText("Whether you trained last week", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Your FTP", substring = true).assertDoesNotExist()
        compose.onNodeWithText("The login to your server", substring = true).performScrollTo().assertIsDisplayed()
        press("Hide")
        compose.onNodeWithText("Your plan").assertDoesNotExist()
    }

    // UI-14, SYS-24
    @Test
    fun `a device without a server needs none for its plan`() {
        show(TestRides.home, logOf(UserStat("training_for", "2027-01-05", text = "none")).copy(plansItself = true))
        compose.onNodeWithText("Whether you trained last week", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("server", substring = true).assertDoesNotExist()
    }

    // SYS-24
    @Test
    fun `home says when the plan could not be updated`() {
        show(TestRides.home, logOf().copy(plansItself = true, planFailed = true))
        compose.onNodeWithText("Your plan could not be updated", substring = true).assertIsDisplayed()
    }

    // LIB-7, SYS-24
    @Test
    fun `new training rules are used only after my yes`() {
        val days = listOf(
            DayChange(LocalDate.parse("2027-01-06"), listOf("Easy run, 30 min, morning"), listOf("Easy run, 40 min, morning")),
            DayChange(LocalDate.parse("2027-01-07"), emptyList(), listOf("Easy swim, 20 min, evening")),
        )
        show(TestRides.home, logOf().copy(plansItself = true, newRules = NewRules("rules-1", days)))
        compose.onNodeWithText("would plan 2 days in another way", substring = true).assertIsDisplayed()
        press("See the changes")
        compose.onNodeWithText("Now: Easy run, 30 min, morning").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("New: Easy run, 40 min, morning").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Now: nothing").performScrollTo().assertIsDisplayed()
        assertEquals(emptyList<String>(), approvedRules)
        answering = ServerSaving(message = "Not saved. The plan changed. Look at it again.")
        compose.onNodeWithText("The plan changed", substring = true).performScrollTo().assertIsDisplayed()
        press("Approve all changes")
        assertEquals(listOf("rules-1"), approvedRules)
        compose.onNodeWithText("Your plan follows the newest rules.").assertIsDisplayed()
    }

    // SYS-17, RIDE-12: there is no default FTP
    @Test
    fun `without an FTP I ride by feel`() {
        val ride = CustomWorkout(LoggedSport.INDOOR_BIKE, "Invented ride", "2027-01-05", 1800, workoutJson = WorkoutJson.write(TestRides.threshold))
        show(newHere.copy(introduced = true), logOf(ride))
        openToday("Invented ride")
        compose.onNodeWithText("The trainer starts at 50 W", substring = true).performScrollTo().assertIsDisplayed()
        press("Ride by feel")
        assertEquals(listOf("log-0"), started.toList())
        assertNull(firstTest)
    }

    private val rampTest = CustomWorkout(LoggedSport.INDOOR_BIKE, "Invented test", "2027-01-05", 1800, workoutJson = WorkoutJson.write(FirstTest.GENTLE.workout("t").copy(referenceWatts = null)))

    // TEST-8
    @Test
    fun `without an FTP a ramp test offers the two first tests`() {
        show(newHere.copy(introduced = true), logOf(rampTest))
        openToday("Invented test")
        compose.onNodeWithText("adds 20 W each minute, up to 400 W", substring = true).performScrollTo().assertIsDisplayed()
        press("Ride the gentle test")
        assertEquals(FirstTest.GENTLE, firstTest)
    }

    // TEST-8
    @Test
    fun `a beginner's first test comes after four weeks`() {
        val beginner = UserStat("level", "2027-01-05", text = "beginner")
        fun run(day: String) = LoggedWorkout(LoggedSport.RUN, day, 1200)
        show(newHere.copy(introduced = true), logOf(rampTest, beginner, run("2026-12-09")))
        openToday("Invented test")
        compose.onNodeWithText("after 4 weeks", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Ride the gentle test").assertDoesNotExist()
        log = logOf(rampTest, beginner, run("2026-12-08"))
        compose.onNodeWithText("Ride the gentle test").performScrollTo().assertIsEnabled()
    }

    // SYS-23
    @Test
    fun `the backup file needs a long password twice, and no server`() {
        show(TestRides.home, logOf())
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Save a backup").performScrollTo().assertIsNotEnabled()
        type("Password for the file", "invented words")
        compose.onNodeWithText("Save a backup").performScrollTo().assertIsNotEnabled()
        type("The same password again", "invented words")
        compose.onNodeWithText("Save a backup").performScrollTo().assertIsEnabled()
    }

    // CUST-3, UI-2
    @Test
    fun `home shows only what is left today, never the library`() {
        show(TestRides.home, logOf(run, run.copy(name = "Old", day = "2027-01-04")))
        compose.onNodeWithText("Tuesday, January 5").assertIsDisplayed()
        compose.onNodeWithText("CUSTOM - Easy").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Old", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Endurance", substring = true).assertCountEquals(0)
    }

    // CUST-1, CUST-2, CUST-5
    @Test
    fun `a template from the library is added to today with one tap`() {
        show(TestRides.home, logOf(UserStat("ftp", "2027-01-05", 140.0), plan = TestPlans.withTemplates(TestPlans.ride("bike-tempo", ""), TestPlans.run("run-easy", ""))))
        compose.onNodeWithText("Today is a rest day.").performScrollTo().assertIsDisplayed()
        tap("+ New Workout")
        compose.onNodeWithText("Easy run with drills").assertDoesNotExist()
        compose.onNodeWithContentDescription("Expected effort over", substring = true).assertExists()
        tap("Tempo")
        val ride = added.single() as CustomWorkout
        assertEquals(listOf("Tempo", "2027-01-05", 2400L, null), listOf(ride.name, ride.day, ride.durationS, ride.targetRpe))
        assertEquals(3, ride.rideOrNull()!!.expand().size - 2)

        added.clear()
        tap("+ New Workout")
        compose.onNodeWithContentDescription("Run").performClick()
        compose.onNodeWithText("27 min · Easy · Run tall.").assertExists()
        tap("Easy run with drills")
        log = logOf(added.single(), plan = log.plan)
        openToday("CUSTOM - Easy run with drills")
        compose.onNodeWithText("1. 22 min easy at RPE 3.").assertExists()
        compose.onNodeWithText("March").assertExists()
    }

    // TEST-8
    @Test
    fun `without an FTP a new indoor ride can be a first test`() {
        show(newHere.copy(introduced = true), logOf())
        press("+ New Workout")
        press("First FTP test, gentle")
        val test = added.single() as CustomWorkout
        assertEquals(FirstTest.GENTLE.referenceWatts, WorkoutJson.parse(checkNotNull(test.workoutJson)).referenceWatts)
    }

    // P2, GOAL-8
    @Test
    fun `a pool swim shows the race target pace as a reference`() {
        val target = UserStat(Stat.TARGET_SWIM.wire, "2027-01-01", 2400.0)
        val old = Race("Old one", "2026-07-01", Race.A, DisplayUnit.YARDS.toStored(1000.0))
        val next = Race("Invented", "2027-11-07", Race.A, DisplayUnit.YARDS.toStored(2112.0))
        val pool = CustomWorkout(LoggedSport.SWIM, "Laps", "2027-01-05", 1800, targetRpe = 3.0)
        show(TestRides.home, logOf(target, old, next, pool))
        openToday("CUSTOM - Laps")
        compose.onNodeWithText("Race target pace: 1:54 per 100 yd. Only for reference: swim by RPE.").assertExists()
        log = logOf(target, old, pool)
        compose.onNodeWithText("Race target pace", substring = true).assertDoesNotExist()
    }

    // TEST-2, CUST-2
    @Test
    fun `a run test from a template gives its result`() {
        val test = test("run", "30-minute test", """{"minutes":30.0,"hr_minutes":20.0}""")
        show(TestRides.home, logOf(plan = TestPlans.of().copy(templates = TestPlans.of(test).workouts)))
        tap("+ New Workout")
        compose.onNodeWithContentDescription("Run").performClick()
        tap("30-minute test")
        log = logOf(added.single(), plan = log.plan)
        added.clear()
        openLogOf("CUSTOM - 30-minute test")
        type("Miles in 30 min", "3")
        tap("Save")
        compose.onNodeWithText("Use them").performClick()
        assertEquals(600.0, added.filterIsInstance<UserStat>().single().value!!, 1e-9)
    }

    // P3
    @Test
    fun `a hard run before the first run test asks first`() {
        val hills = TestPlans.workout("run-hills", "", "run", """"name":"Hill repeats","minutes":35,"rpe":8.5,"hard":true,"lines":["Up."],"blocks":[[2100,8.5]]""")
        show(TestRides.home, logOf(plan = TestPlans.withTemplates(hills)))
        tap("+ New Workout")
        compose.onNodeWithContentDescription("Run").performClick()
        tap("Hill repeats")
        compose.onNodeWithText("Until your first run test, all runs should be easy.").assertIsDisplayed()
        assertEquals(emptyList<LogRecord>(), added)
        compose.onNodeWithText("Do it anyway").performClick()
        assertEquals(1, added.size)
    }

    // CUST-7, STR-20
    @Test
    fun `a custom strength workout is built one exercise at a time`() {
        show(TestRides.home)
        tap("+ New Workout")
        compose.onNodeWithContentDescription("Strength").performClick()
        tap("Custom")
        tap("Add an exercise")
        compose.onNodeWithText("Increase after a successful week", substring = true).assertDoesNotExist()
        type("Name", "Invented squat")
        type("Sets", "3")
        type("Reps", "5")
        type("Weight (lb)", "100")
        tap("Lower body")
        tap("Add to today")
        compose.onNodeWithText("Add or cancel the open exercise first.", substring = true).assertExists()
        tap("Add exercise")
        compose.onNodeWithText("3 × 5 at 100 lb, lower body").assertExists()
        tap("Add an exercise")
        type("Name", "Invented plank")
        tap("For time")
        tap("Per side")
        type("Sets", "2")
        type("Seconds", "30")
        tap("Add exercise")
        tap("Add to today")
        val (squat, plank) = (added.single() as CustomWorkout).strengthOrNull()!!.exercises!!
        assertEquals(listOf(true, 3, 5, 100.0), listOf(squat.lower, squat.targetSets, squat.targetReps, squat.targetWeight))
        assertEquals(listOf(false, true, 30, null), listOf(plank.lower, plank.perSide, plank.targetHoldS, plank.targetWeight))
    }

    // CUST-7
    @Test
    fun `a custom run asks for its effort`() {
        show(TestRides.home)
        tap("+ New Workout")
        compose.onNodeWithContentDescription("Run").performClick()
        compose.onNodeWithText("The templates come with your plan.", substring = true).assertExists()
        tap("Custom")
        type("Distance (mi)", "3")
        tap("Add to today")
        compose.onNodeWithText("Enter a distance, a duration and how hard it should be.", substring = true).assertExists()
        tap("Time")
        compose.onNode(hasSetTextAction() and hasText("Distance (mi)")).assertDoesNotExist()
        type("Minutes", "30")
        tap("Add to today")
        compose.onNodeWithText("Enter a duration and how hard it should be.", substring = true).assertExists()
        rate("How hard should it be?", 4)
        tap("Add to today")
        assertEquals(listOf(CustomWorkout(LoggedSport.RUN, "Run", "2027-01-05", 1800, targetRpe = 4.0)), added)
    }

    // CUST-7
    @Test
    fun `a custom swim asks for its distance`() {
        show(TestRides.home)
        tap("+ New Workout")
        compose.onNodeWithContentDescription("Swim").performClick()
        tap("Custom")
        compose.onNode(hasSetTextAction() and hasText("Minutes")).assertDoesNotExist()
        type("Distance (yd)", "1000")
        rate("How hard should it be?", 3)
        tap("Add to today")
        // At the usual 3:00 per 100 yd, until there is a pace (P55).
        assertEquals(listOf(CustomWorkout(LoggedSport.SWIM, "Swim", "2027-01-05", 1800, targetRpe = 3.0, distanceM = 914.4)), added)
    }

    // RIDE-8
    @Test
    fun `an indoor ride can be started once a trainer is chosen`() {
        val ride = customOf(TestRides.rides.first(), today)
        show(TestRides.home.copy(savedTrainer = null), logOf(ride))
        tap("CUSTOM - Endurance 45 min")
        compose.onNodeWithText("Ride").assertIsNotEnabled()
        ui = TestRides.home
        compose.onNodeWithText("Ride").performScrollTo().assertIsEnabled().performClick()
        assertEquals(listOf("log-0"), started)
    }

    // LOG-1, LOG-2, LOG-5
    @Test
    fun `a workout is logged with what I enter and nothing more`() {
        show(TestRides.home, logOf(run))
        openLogOf(run.name)
        type("Distance (mi)", "3")
        tap("Save")
        val logged = added.single() as LoggedWorkout
        assertEquals(1800, logged.durationS)
        assertNull("saved is real", logged.durationEstimated)
        assertEquals(4828.032, logged.distanceM!!, 1e-9)
        assertEquals("log-0", logged.planId)
        assertEquals(null, logged.rpe)
    }

    // LOG-7
    @Test
    fun `a rating far above the plan asks for a reason`() {
        show(TestRides.home, logOf(run))
        openLogOf(run.name)
        rate("How hard was the session?", 9)
        tap("Save")
        assertEquals(emptyList<LogRecord>(), added)
        compose.onNodeWithText("Weather").performClick()
        compose.onNodeWithText("Save reason").performClick()
        assertEquals("weather", (added.single() as LoggedWorkout).rpeReason)
    }

    // LOG-8
    @Test
    fun `a rating far below the plan has to be confirmed`() {
        show(TestRides.home, logOf(run.copy(targetRpe = 8.0)))
        openLogOf(run.name)
        rate("How hard was the session?", 2)
        tap("Save")
        compose.onNodeWithText("Did this really feel like 2/10?").assertIsDisplayed()
        compose.onNode(hasText("Yes") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(true, (added.single() as LoggedWorkout).rpeConfirmed)
    }

    // LOG-4: the page opens over the form, which keeps what was typed
    @Test
    fun `logging an injury from the form does not lose the form`() {
        show(TestRides.home, logOf(run))
        openLogOf(run.name)
        type("Distance (mi)", "3")
        tap(LOG_INJURY)
        tap("Knee")
        rate("Severity", 3)
        tap("Save")
        assertEquals(InjuryIllness("injury", "2027-01-05", location = "knee", severity = 3), added.single())
        compose.onNode(hasSetTextAction() and hasText("Distance (mi)") and hasText("3")).assertExists()
    }

    // LOG-3
    @Test
    fun `a logged workout can be corrected`() {
        show(TestRides.home, logOf(LoggedWorkout(LoggedSport.SWIM, "2027-01-05", 1800, rpe = 4)))
        tab("Calendar")
        compose.onNodeWithContentDescription("Swim, 30 min, done").performClick()
        corner("Edit")
        type("Average HR (bpm)", "120")
        tap("Save")
        assertEquals(LoggedWorkout(LoggedSport.SWIM, "2027-01-05", 1800, rpe = 4, avgHr = 120), corrected)
    }

    // LOG-9
    @Test
    fun `a workout is deleted only after a confirmation`() {
        show(TestRides.home, logOf(LoggedWorkout(LoggedSport.SWIM, "2027-01-05", 1800)))
        tab("Calendar")
        compose.onNodeWithContentDescription("Swim, 30 min, done").performClick()
        corner("Delete")
        compose.onNodeWithText("Keep it").performClick()
        assertEquals(emptyList<String>(), deleted)
        corner("Delete")
        compose.onNodeWithText("Delete it").performClick()
        assertEquals(listOf("log-0"), deleted)
    }

    // LOG-3, LOG-9, UI-5
    @Test
    fun `an injury in the calendar can be opened and deleted`() {
        show(TestRides.home, logOf(InjuryIllness("injury", "2027-01-05", location = "knee", severity = 3)))
        tab("Calendar")
        compose.onNodeWithContentDescription("Tuesday, January 5: injury").performClick()
        compose.onNodeWithText("See injury").performClick()
        compose.onNodeWithText("Severity: 3/10").assertIsDisplayed()
        tap("Delete")
        compose.onNodeWithText("Delete it").performClick()
        assertEquals(listOf("log-0"), deleted)
    }

    private val knee = InjuryIllness("injury", "2027-01-02", location = "knee", side = "left", severity = 3)

    private fun gone(text: String) = compose.onNodeWithText(text, substring = true).assertDoesNotExist()

    // PAIN-4, PAIN-5
    @Test
    fun `an injury is asked about on a day with a workout`() {
        val plan = TestPlans.season(TestPlans.run("run", "2027-01-05"))
        show(TestRides.home, logOf(knee, plan = plan))
        compose.onNodeWithText("Since January 2. Last time: 3/10.").assertExists()
        gone("professional")
        rate("Right now", 2)
        tap("Yes")
        compose.onNodeWithText("professional", substring = true).assertExists()
        // The readings below have their own.
        compose.onAllNodesWithText("Save")[0].performScrollTo().performClick()
        val check = InjuryCheck("log-0", "2027-01-05", 2, walking = true)
        assertEquals(check, added.single())
        log = logOf(knee, check, plan = plan)
        gone("How is your left knee")
        // Not on a day off, and not with an older server.
        log = logOf(knee, plan = TestPlans.season())
        gone("How is your left knee")
        log = logOf(knee, plan = TestPlans.of(TestPlans.run("run", "2027-01-05")))
        gone("How is your left knee")
    }

    // PAIN-2, CUST-1
    @Test
    fun `an injury offers another sport instead of the run`() {
        val plan = TestPlans.season(TestPlans.run("run", "2027-01-05"))
        show(TestRides.home, logOf(knee, InjuryCheck("log-0", "2027-01-05", 5), plan = plan))
        compose.onNodeWithText("Left knee 5/10").assertExists()
        tap("Easy ride, 27 min")
        tap("Easy swim, 27 min")
        val (ride, swim) = added.map { it as CustomWorkout }
        assertEquals(listOf("run", "run"), listOf(ride.replacesId, swim.replacesId))
        assertEquals(listOf(1620 to 62.0), checkNotNull(ride.rideOrNull()).expand().map { it.seconds to it.fromPct })
        assertEquals(1620L to 3.0, swim.durationS to swim.targetRpe)
        // The run is only in that card, until I keep it.
        compose.onNode(hasText("Easy run with drills") and hasClickAction()).assertDoesNotExist()
        tap("Keep the run")
        gone("Left knee 5/10")
        compose.onNode(hasText("Easy run with drills", substring = true) and hasClickAction()).assertExists()
    }

    // PAIN-1
    @Test
    fun `an illness is over when I say so and a fever asks once more`() {
        val ill = InjuryIllness("illness", "2027-01-03", fever = true)
        val plan = TestPlans.season()
        show(TestRides.home, logOf(ill, plan = plan))
        compose.onNodeWithText("You are ill since January 3").assertExists()
        gone("Are you cleared")
        tap("I'm well again")
        assertEquals(ill.copy(endDay = "2027-01-05"), corrected)
        log = logOf(ill.copy(endDay = "2027-01-05"), plan = plan)
        gone("You are ill since")
        tap("Yes")
        assertEquals(ill.copy(endDay = "2027-01-05", clearedOn = "2027-01-05"), corrected)
        tap("Not yet")
        val waits = ill.copy(endDay = "2027-01-05", notClearedOn = "2027-01-05")
        assertEquals(waits, corrected)
        log = logOf(waits, plan = plan)
        gone("Are you cleared")
        log = logOf(waits.copy(notClearedOn = "2026-12-29"), plan = plan)
        compose.onNodeWithText("Are you cleared to train hard?").assertExists()
        log = logOf(ill.copy(endDay = "2027-01-05", fever = false), plan = plan)
        gone("Are you cleared")
    }

    // PAIN-1, LOG-4
    @Test
    fun `an illness is logged with whether there was a fever`() {
        val stopped = LoggedWorkout(LoggedSport.SWIM, "2027-01-04", 600, status = "partial", endReason = "illness")
        show(TestRides.home, logOf(stopped, plan = TestPlans.season()))
        tap("Log it")
        tap("Illness")
        tap("Yes")
        compose.onNodeWithText(FEVER, substring = true).assertExists()
        tap("Save")
        assertEquals(InjuryIllness("illness", "2027-01-05", fever = true), added.single())
        log = logOf(stopped, InjuryIllness("illness", "2027-01-05"), plan = TestPlans.season())
        gone("You stopped because")
    }

    // Correcting keeps what Home asked meanwhile
    @Test
    fun `correcting an illness keeps its end`() {
        val ill = InjuryIllness("illness", "2027-01-05", endDay = "2027-01-05", fever = true, clearedOn = "2027-01-05")
        show(TestRides.home, logOf(ill))
        tab("Calendar")
        compose.onNodeWithContentDescription("Tuesday, January 5: illness").performClick()
        compose.onNodeWithText("See illness").performClick()
        tap("Edit")
        tap("Save")
        assertEquals(ill, corrected)
    }

    // P42, STR-9
    @Test
    fun `Home says how the way back after a break looks`() {
        val back = SeasonPlan.Break(
            "run:2026-12-22", "run", 14, "2027-01-05",
            listOf(SeasonPlan.Stage("2027-01-05", "2027-01-11", 50.0, easy = true), SeasonPlan.Stage("2027-01-12", "2027-01-18", 75.0)),
            slowerPercent = 3.0, expectedS = 24_120, slowerS = 300,
        )
        val plan = TestPlans.season(TestPlans.run("run", "2027-01-05")).copy(breaks = listOf(back))
        show(TestRides.home, logOf(plan = plan))
        listOf("Back to running after 14 days", "January 5 to January 11", "50%, easy", "75%", "From January 19", "Paces are 3% slower.").forEach {
            compose.onNodeWithText(it).assertExists()
        }
        compose.onNodeWithText("Expected race time: 6:42, 5 min slower than before.").assertExists()
        tap("OK")
        gone("Back to running")
        // I haven't run again, and there is no run today.
        log = logOf(plan = TestPlans.season().copy(breaks = listOf(back)))
        gone("Back to running")
    }

    private fun openLog(title: String) {
        tab("Settings")
        tap("User stats")
        tap(title)
    }

    private fun pickDate() {
        tap("Choose")
        compose.onNodeWithText("OK").performClick()
    }

    // UI-9, LOG-4
    @Test
    fun `the injury log has every injury and an old note to complete`() {
        val note = UserStat(Stat.INJURIES.wire, "2027-01-01", text = "Invented knee pain")
        val illness = InjuryIllness("illness", "2027-01-03", notes = "Invented cold")
        show(TestRides.home, logOf(note, InjuryIllness("injury", "2027-01-04", location = "hip", severity = 2), illness))
        openLog("Injury history")
        compose.onNodeWithText("Hip").assertExists()
        compose.onNodeWithText("Invented cold").assertDoesNotExist()
        compose.onNodeWithText("Incomplete").assertExists()
        compose.onAllNodesWithText("Edit")[0].performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Invented knee pain")).assertExists()
        tap("Knee")
        compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        pickDate()
        tap("Save")
        val made = replaced.single()
        assertEquals("log-0" to "knee", made.first to (made.second as InjuryIllness).location)
        assertEquals("Invented knee pain", (made.second as InjuryIllness).notes)
        assertEquals(emptyList<LogRecord>(), added)
    }

    // UI-9, LOG-3
    @Test
    fun `the open-water log has every such swim and an old note to complete`() {
        val note = UserStat(Stat.OPEN_WATER.wire, "2027-01-01", text = "Invented lake")
        val swim = LoggedWorkout(LoggedSport.SWIM, "2027-01-04", 1800, rpe = 4, water = "open_water")
        show(TestRides.home, logOf(note, swim, swim.copy(durationS = 2400, water = "pool")))
        openLog("Open-water experience")
        compose.onNodeWithText("30 min, RPE 4").assertExists()
        compose.onNodeWithText("40 min, RPE 4").assertDoesNotExist()
        tap("Edit")
        compose.onNodeWithText("Pool").assertDoesNotExist()
        type("Minutes", "25")
        compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        pickDate()
        tap("Save")
        val made = replaced.single().second as LoggedWorkout
        assertEquals(listOf("open_water", 1500L, "Invented lake"), listOf(made.water, made.durationS, made.notes))
    }

    // UI-9
    @Test
    fun `an earlier injury can be added`() {
        show(TestRides.home)
        openLog("Injury history")
        compose.onNodeWithText("Nothing logged.").assertExists()
        tap("Add an injury")
        tap("Foot")
        tap("Save")
        assertEquals(InjuryIllness("injury", "2027-01-05", location = "foot"), added.single())
    }

    // UI-6
    @Test
    fun `a week shows its total, and each sport on request`() {
        val swim = LoggedWorkout(LoggedSport.SWIM, "2027-01-04", 1800, rpe = 4)
        show(TestRides.home, logOf(swim, swim.copy(sport = LoggedSport.RUN, durationS = 3600)))
        tab("Calendar")
        compose.onNodeWithText("1 hr, 30 min").assertIsDisplayed()
        compose.onNodeWithText("Stress 75").assertIsDisplayed()
        compose.onNodeWithText("Stress 50").assertDoesNotExist()
        compose.onNodeWithText("Week total").performClick()
        compose.onNodeWithText("Stress 50").assertExists()
        compose.onNodeWithText("Stress 25").assertExists()
    }

    // RIDE-7
    @Test
    fun `an unfinished ride must be resumed or saved before another starts`() {
        val ride = customOf(TestRides.rides.first(), today)
        show(TestRides.home.copy(unfinished = UnfinishedRide("ride-1", "Endurance 45 min", Instant.EPOCH)), logOf(ride))
        compose.onNodeWithText("Resume").assertIsDisplayed()
        compose.onNodeWithText("Finish and save").assertIsDisplayed()
        openToday(ride.name)
        compose.onNodeWithText("Ride").assertIsNotEnabled()
    }

    // LOG-5, LOG-6, UI-1
    @Test
    fun `after a ride the answers given are saved and the rest stays blank`() {
        show(TestRides.home.copy(finished = FinishedRide("ride-1", TrainerProblem.NOT_RELEASED_AT_END)))
        compose.onNodeWithText("Resistance may still be high", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Calendar").assertDoesNotExist()
        tap("Time")
        rate("How hard was the session?", 7)
        tap("Save")
        assertEquals(listOf(RideAnswers(rpe = 7, reason = EndReason.TIME)), saved)
        compose.onNodeWithContentDescription("Calendar").assertExists()
    }

    // LOG-5
    @Test
    fun `all answers can be skipped`() {
        show(TestRides.home.copy(finished = FinishedRide("ride-1")))
        tap("Skip for now")
        assertEquals(emptyList<RideAnswers>(), saved)
        compose.onNodeWithContentDescription("Calendar").assertExists()
    }

    @Test
    fun `a past ride shows the FTP of the time and what happened`() {
        val ride = TestRides.summary.copy(localDate = today)
        show(TestRides.home.copy(ftpWatts = 200), logOf(rides = listOf(ride)))
        tab("Calendar")
        compose.onNodeWithContentDescription("Threshold 3 x 10, 20 min, done").performClick()
        compose.onNode(hasText("140 W")).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Intensity 100% to 95%").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("The app stopped and the ride was resumed, 1:01 not recorded").assertExists()
    }

    // SYS-8
    @Test
    fun `the app has no export`() {
        show(TestRides.home)
        tab("Settings")
        compose.onAllNodesWithText("Export", substring = true).assertCountEquals(0)
    }

    // UI-9
    @Test
    fun `user stats show the newest value, take a new one and keep the history`() {
        show(TestRides.home, logOf(UserStat("ftp", "2026-12-01", 100.0), UserStat("ftp", "2027-01-02", 110.0)))
        tab("Settings")
        tap("User stats")
        compose.onNodeWithText("110 W").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("100 W").assertCountEquals(0)
        tap("FTP")
        compose.onNodeWithText("100 W").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Save").assertIsNotEnabled()
        type("Watts", "121")
        tap("Save")
        assertEquals(UserStat("ftp", "2027-01-05", 121.0), added.single())
    }

    // UI-9
    @Test
    fun `an old value can be corrected or deleted, but the only FTP stays`() {
        val height = UserStat("height_m", "2027-01-02", 1.8288)
        show(TestRides.home, logOf(UserStat("ftp", "2027-01-02", 110.0), height))
        tab("Settings")
        tap("User stats")
        tap("FTP")
        compose.onNodeWithText("Delete").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        tap("Height")
        tap("Edit")
        tap("Save change")
        assertEquals(height, corrected)
        tap("Delete")
        compose.onNodeWithText("Delete it").performClick()
        assertEquals(listOf("log-1"), deleted)
    }

    @Test
    fun `two different FTPs are asked about`() {
        show(TestRides.home.copy(otherFtp = 150))
        compose.onNodeWithContentDescription("Calendar").assertDoesNotExist()
        tap("140 W, from this device")
        assertEquals(140, savedFtp)
        tap("150 W, from the other device")
        assertTrue(tookOther)
    }

    // WT-3, WT-6
    @Test
    fun `a phase needs an end, and a cut before the race is refused`() {
        show(TestRides.home, logOf(WeightPhase("cut", "2027-10-01", "2027-11-01", 0.5, WeightUnit.LB), Race("Invented", "2027-09-01", Race.A)))
        tab("Settings")
        tap("User stats")
        tap("Add a phase")
        compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithContentDescription("Back").performClick()
        tap("Cut, 0.5 lb per week")
        compose.onNodeWithText("Save").performScrollTo().performClick()
        assertEquals(WeightPhase("cut", "2027-10-01", "2027-11-01", 0.5, WeightUnit.LB), corrected)
    }

    // CAL-8, TIME-1
    @Test
    fun `only unknown distances of a race are left to me`() {
        val race = Race("Invented", "2027-11-07", Race.A, DisplayUnit.YARDS.toStored(2112.0))
        show(TestRides.home, logOf(race))
        tab("Settings")
        tap("User stats")
        tap("Invented")
        compose.onNodeWithText("2112").performScrollTo().assertIsDisplayed()
        type("Bike climb (ft)", "1000")
        tap("Save")
        assertEquals(race.copy(climbM = 304.8), corrected)
    }

    // CAL-16
    @Test
    fun `settings asks for the next season from the day after the A race`() {
        val over = Race("Old one", "2027-01-04", Race.A)
        val next = Race("Next one", "2027-11-07", Race.A)
        show(TestRides.home, logOf(over))
        compose.onNodeWithText("!", useUnmergedTree = true).assertExists()
        log = logOf(over.copy(day = "2027-01-05"))
        compose.onNodeWithText("!", useUnmergedTree = true).assertDoesNotExist()
        log = logOf(over, next, Race("Short", "2027-06-01", Race.C), Race("Shorter", "2027-05-01", Race.C))
        compose.onNodeWithText("!", useUnmergedTree = true).assertDoesNotExist()
        tab("Settings")
        tap("User stats")
        compose.onNodeWithText("Past races").assertExists()
        // Only one A race in a season, but the old one can still be changed.
        tap("Short")
        compose.onNodeWithText("Save").performScrollTo().assertIsEnabled()
        tap("A race")
        compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithContentDescription("Back").performScrollTo().performClick()
        tap("Old one")
        compose.onNodeWithText("Save").performScrollTo().assertIsEnabled()
    }

    // CAL-16, CAL-20: a race is optional
    @Test
    fun `without a race I choose what I train for`() {
        show(TestRides.home, logOf())
        compose.onNodeWithText("!", useUnmergedTree = true).assertExists()
        tab("Settings")
        tap("User stats")
        tap("Training for")
        tap("Olympic")
        tap("Save")
        assertEquals(UserStat("training_for", today.toString(), text = "olympic"), added.single())
        log = logOf(UserStat("training_for", "2027-01-02", text = "none"))
        compose.onNodeWithText("!", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performScrollTo().performClick()
        compose.onNodeWithText("No race").assertExists()
    }

    // CAL-19: the distances are filled in and can be changed
    @Test
    fun `a race distance fills in its course`() {
        show(TestRides.home, logOf(Race("Next one", "2027-11-07", Race.A)))
        tab("Settings")
        tap("User stats")
        tap("Next one")
        tap("70.3")
        for ((label, value) in listOf("Swim (yd)" to "2112", "Bike (mi)" to "56", "Run (mi)" to "13.11")) {
            compose.onNode(hasSetTextAction() and hasText(label)).assertTextContains(value)
        }
        tap("Sprint")
        compose.onNode(hasSetTextAction() and hasText("Bike (mi)")).performTextReplacement("13")
        tap("Save")
        val race = corrected as Race
        assertEquals(listOf(750, 20_921, 5_005), listOf(race.swimM, race.bikeM, race.runM).map { it!!.roundToInt() })
    }

    // CAL-23
    @Test
    fun `a race that is close is said without speeding up`() {
        val reach = SeasonPlan.Reach("full", 12, 28, 150, 70, 330, 150)
        show(TestRides.home, logOf(Race("Next one", "2027-11-07", Race.A), plan = TestPlans.season().copy(reach = reach)))
        tab("Settings")
        tap("User stats")
        compose.onNodeWithText("you have 12 weeks, and 140.6 needs at least 28", substring = true).assertExists()
        compose.onNodeWithText("Longest ride before the race: 2 hr, 30 min (goal 5 hr, 30 min)", substring = true).assertExists()
    }

    // RACE-1
    @Test
    fun `Home asks for the times of a race until they are entered`() {
        val race = Race("Invented", today.minusDays(3).toString(), Race.C)
        show(TestRides.home, logOf(race.copy(day = today.minusDays(4).toString())))
        compose.onNodeWithText("Enter your times").assertDoesNotExist()
        log = logOf(race.copy(runS = 1))
        compose.onNodeWithText("Enter your times").assertDoesNotExist()
        log = logOf(race)
        tap("Enter your times")
        type("Run min", "75")
        compose.onNodeWithText("Save").performScrollTo().assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasText("Run min")).performTextReplacement("52")
        type("Run sec", "10")
        tap("Save")
        assertEquals(race.copy(runS = 3130), corrected)
    }

    // RACE-2
    @Test
    fun `the old last race is filled in for a past race`() {
        val stats = arrayOf(UserStat("last_swim_s", "2027-01-02", 2400.0), UserStat("last_run_s", "2027-01-02", 8000.0))
        show(TestRides.home, logOf(*stats))
        tab("Settings")
        tap("User stats")
        compose.onNodeWithText("Last race").assertDoesNotExist()
        compose.onNodeWithText("⚠ Add your last race with its date.").assertExists()
        tap("Add a past race")
        compose.onNodeWithText("Your times").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        // Once a race has a result, the old values are not offered again.
        log = logOf(*stats, Race("Invented", "2026-09-06", Race.C, swimS = 2000))
        compose.onNodeWithText("Add your last race", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Swim 0:33:20").assertExists()
    }

    // TIME-1, TIME-2, GOAL-4, GOAL-9
    @Test
    fun `Analytics shows the race estimate and what is missing`() {
        val part = RaceEstimate.Part(7200, 7800, 1)
        val estimate = RaceEstimate(
            "Invented", emptyList(), mapOf("swim" to part, "bike" to part, "run" to part), 600, RaceEstimate.Range(22_200, 24_000),
            listOf(RaceEstimate.Rank("swim"), RaceEstimate.Rank("run")), listOf(RaceEstimate.Check("Old", "bike")),
        )
        show(TestRides.home, logOf(UserStat("goal_time_s", "2027-01-02", 21_600.0)).copy(estimate = estimate))
        tab("Analytics")
        compose.onNodeWithText("6:10").assertExists()
        compose.onNodeWithText("6:40").assertExists()
        compose.onNodeWithText("The expected time is 10 min slower than your goal.").assertExists()
        compose.onNodeWithText("Swimming saves the most race time per training hour.").assertExists()
        compose.onNodeWithText("Check your bike time in Old", substring = true).assertExists()
        log = log.copy(estimate = RaceEstimate(missing = listOf("your A race")))
        compose.onNodeWithText("Still to enter: your A race.").assertExists()
    }

    // CAL-16
    @Test
    @Config(qualifiers = "sw800dp-w1280dp-h800dp-land")
    fun `the tablet shows the badge on the closed menu`() {
        show(TestRides.home)
        compose.onNodeWithContentDescription("Menu").assertExists()
        assertTrue(compose.onAllNodesWithText("!", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    // UI-1, REV-9
    @Test
    fun `reports have their own place and the workout page has none`() {
        show(TestRides.home)
        compose.onNodeWithContentDescription("Workout").assertDoesNotExist()
        tab("Reports")
        compose.onNodeWithText("Your first weekly review appears here", substring = true).assertIsDisplayed()
    }

    private val lift = Review.Item(
        "lift", "less", "waiting", "Strength, invented lift", "100 lb", "95 lb", "Invented reason.", Review.Edit(95.0, 100.0, 5.0, "lb"),
    )
    private val easyRun = Review.Item("run", "same", "waiting", "Run, weekly time", "30 min", "30 min, not 33 min", "Harder than expected.")
    private val intervals = Review.Item("bike", "more", "waiting", "Bike, threshold", "3 × 10 min", "3 × 11.5 min, not 3 × 11 min", "Easier than expected.")

    /** On a Monday unless [day] is another one. */
    private fun showReview(vararg reviews: Review, day: String = "2027-01-11") {
        val done = LoggedWorkout(LoggedSport.RUN, "2027-01-05", 3600, rpe = 5)
        val logged = LogUi.of(listOf(LogEntry("done", done)), emptyList(), emptyMap(), LocalDate.parse(day), ZoneId.of("UTC"), null)
        show(TestRides.home, logged.copy(reviews = reviews.toList()))
        tab("Reports")
    }

    private fun review(vararg items: Review.Item, open: Boolean = true, monday: String = "2027-01-11") =
        Review("review", monday, open, !open, 25_800, listOf("There are no warning signs."), items.toList())

    private fun badges() = compose.onAllNodesWithText("!", useUnmergedTree = true).fetchSemanticsNodes().size

    // REV-2, REV-9, ADJ-6
    @Test
    fun `the review shows what waits and takes all answers at once`() {
        showReview(review(lift, easyRun, intervals))
        compose.onNodeWithText("Week of January 4").assertExists()
        compose.onNodeWithText("7 hr, 10 min").assertExists()
        compose.onNodeWithText("Stress").assertExists()
        for (text in listOf("▼ Decrease", "■ Same as last week", "▲ Larger step than planned", "3 changes wait for you until the end of Monday.")) {
            compose.onNodeWithText(text).assertExists()
        }
        val before = badges()
        tap("Approve all 3 changes")
        assertEquals("review" to listOf("lift", "run", "bike").map { ReviewAnswer(it, "approve") }, answers.single())

        log = log.copy(reviews = listOf(review(lift.copy(status = "approved"), easyRun.copy(status = "rejected"), intervals.copy(status = "approved"))))
        compose.onNodeWithText("All answered. The rest of the week is up to date.").assertExists()
        assertEquals("the badge is gone", before - 1, badges())
        // An answered one is a closed line.
        compose.onNodeWithText("Undo").assertDoesNotExist()
        compose.onNodeWithText("✓ Bike, threshold").assertExists()
        tap("Rejected: Run, weekly time")
        compose.onNodeWithText("The plan goes on.").assertExists()
        tap("Undo")
        assertEquals(listOf(ReviewAnswer("run", "none")), answers.last().second)
    }

    // FTP-3, TEST-6
    @Test
    fun `a new FTP or pace has its own words`() {
        val ftp = Review.Item("ftp", "more", "waiting", "FTP", "100 W", "103 W", "Invented reason.", label = "▲ FTP increase")
        val pace = Review.Item("pace", "value", "rejected", "Easy run pace", "11:40 per mile", "11:05 per mile", "Invented.", label = "● New value")
        showReview(review(ftp, pace))
        compose.onNodeWithText("▲ FTP increase").assertExists()
        compose.onNodeWithText("▼ Decrease").assertDoesNotExist()
        tap("Rejected: Easy run pace")
        compose.onNodeWithText("It stays at 11:40 per mile.").assertExists()
        compose.onNodeWithText("Edit").assertDoesNotExist()
    }

    // ADJ-6: only a strength decrease can be edited, and never above what it is now
    @Test
    fun `a decrease is edited before it is approved`() {
        showReview(review(lift, easyRun))
        compose.onAllNodesWithText("Edit").assertCountEquals(1)
        tap("Edit")
        compose.onNodeWithContentDescription("Less").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Less").performClick()
        compose.onNodeWithText("85 lb").assertExists()
        repeat(3) { compose.onNodeWithContentDescription("More").performClick() }
        compose.onNodeWithContentDescription("More").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Less").performClick()
        compose.onNodeWithContentDescription("Less").performClick()
        tap("OK")
        assertEquals(listOf(ReviewAnswer("lift", "approve", 90.0)), answers.single().second)
    }

    // ADJ-7
    @Test
    fun `after Monday the review says what applied and can undo it`() {
        val closed = arrayOf(lift.copy(status = "automatic"), intervals.copy(status = "not_applied"))
        val earlier = review(easyRun.copy(status = "approved"), open = false, monday = "2027-01-04").copy(id = "earlier", canUndo = false)
        showReview(review(*closed, open = false), earlier, day = "2027-01-12")
        compose.onNodeWithText("Applied without your answer").assertExists()
        compose.onNodeWithText("Not applied without your answer").assertExists()
        compose.onNodeWithText("Approve").assertDoesNotExist()
        compose.onNodeWithText("Run, weekly time").assertDoesNotExist()
        tap("Undo these")
        assertEquals("review" to listOf(ReviewAnswer("lift", "reject")), answers.single())
        // Earlier ones can be read on any day.
        tap("Week of December 28")
        compose.onNodeWithText("Run, weekly time").assertExists()
    }

    // PROG-6: it only asks
    @Test
    fun `a stall asks for causes, and the answer becomes one line`() {
        val stall = Review.Stall(listOf("Swim pace", "Strength score"))
        val before = review().copy(stall = stall)
        showReview(before)
        assertEquals("no badge", 0, log.reviews.sumOf { it.waiting(log.today).size })
        compose.onNodeWithText("Swim pace").assertExists()
        tapLast("Stress")
        tap("Poor sleep")
        tap("Poor sleep")
        tap("Save")
        assertEquals("review" to listOf("stress"), stalls.single())
        log = log.copy(reviews = listOf(before.copy(stall = stall.copy(causes = listOf("stress")))))
        compose.onNodeWithText("Save").assertDoesNotExist()
        tap("✓ Progress is flat")
        compose.onAllNodesWithText("Stress").assertCountEquals(2)
        tap("Undo")
        assertEquals("review" to null, stalls.last())
    }

    private val shoeCheck = Review.Check("shoe", Equipment.SHOE, "Invented shoe", "320 of about 400 miles (80%). Look out for:", listOf("A worn outsole"))

    // GEAR-5, GEAR-6
    @Test
    fun `worn shoes are checked in the review, and discarded only after a confirmation`() {
        val before = review().copy(equipment = listOf(shoeCheck))
        showReview(before)
        val badges = badges()
        for (text in listOf("■ Check your shoes", "Invented shoe", "• A worn outsole")) compose.onNodeWithText(text).assertExists()
        compose.onNodeWithText("Nothing needs your answer this week.").assertDoesNotExist()
        tap("Discard")
        assertTrue("not yet", checked.isEmpty())
        compose.onNodeWithText("Keep them").performClick()
        tap("Still good")
        assertEquals(listOf(Triple("review", "shoe", "good")), checked)
        tap("Discard")
        compose.onNode(hasText("Discard them") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(Triple("review", "shoe", "discarded"), checked.last())
        log = log.copy(reviews = listOf(before.copy(equipment = listOf(shoeCheck.copy(answer = "good")))))
        assertEquals("the badge is gone", badges - 1, badges())
        compose.onNodeWithText("Still good").assertDoesNotExist()
        compose.onNodeWithText("✓ Invented shoe: still good").assertExists()
    }

    // GEAR-5, GEAR-6, REV-9
    @Test
    fun `a chain can be checked after Monday too, but without the badge`() {
        val chain = Review.Check("chain", Equipment.CHAIN, "Invented chain", "2,000 miles.", listOf("Measure it"))
        val shown = review(open = false).copy(equipment = listOf(chain))
        showReview(shown, day = "2027-01-13")
        assertEquals(false, log.reviewNeedsMe)
        tap("Replaced")
        compose.onNodeWithText("Start again at 0 miles?").assertExists()
        compose.onNode(hasText("Replaced") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(Triple("review", "chain", "replaced"), checked.single())
        assertEquals("the next review asks", 0, shown.toCheck(LocalDate.parse("2027-01-18")).size)
    }

    private val shoe = Equipment(Equipment.SHOE, "Invented shoe", lifespanM = 643_737.6, startM = 160_934.4)

    // GEAR-2, GEAR-3
    @Test
    fun `the log of a run offers my shoes, and a swim or strength doesn't`() {
        show(TestRides.home, logOf(run, shoe, shoe.copy(name = "Other shoe")))
        openLogOf(run.name)
        tap("Other shoe")
        type("Distance (mi)", "3")
        tap("Save")
        assertEquals("log-2", (added.single() as LoggedWorkout).shoeId)
        log = logOf(run.copy(sport = LoggedSport.SWIM), shoe)
        openLogOf(run.name)
        compose.onNodeWithText("Invented shoe").assertDoesNotExist()
    }

    // GEAR-1, UI-9
    @Test
    fun `equipment is entered in user stats`() {
        show(TestRides.home, logOf(shoe))
        log = log.copy(wear = mapOf("log-0" to Wear("log-0", 193_121.28)))
        tab("Settings")
        tap("User stats")
        compose.onNodeWithText("120 of 400 mi").assertExists()
        tap("Chain")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        type("Name", "Invented chain")
        type("Miles so far", "100")
        tap("Save")
        assertEquals(Equipment(Equipment.CHAIN, "Invented chain", startM = 160_934.4, startDay = "2027-01-05"), added.single())
        tap("Brakes")
        type("Name", "Invented brakes")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        tap("Rim")
        tap("Save")
        assertEquals(Equipment(Equipment.BRAKES, "Invented brakes", brakeType = "rim"), added.last())
        tap("Add shoes")
        type("Name", "New shoe")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        type("Estimated lifespan (mi)", "300")
        tap("Save")
        assertEquals(300.0, (added.last() as Equipment).lifespanM!! / 1609.344, 1e-9)
        tap("Invented shoe")
        tap("Discard")
        compose.onNode(hasText("Discard them") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("log-0"), deleted)
    }

    // GEAR-6
    @Test
    fun `a new chain starts again, and other miles forget the last check`() {
        val chain = Equipment(Equipment.CHAIN, "Invented chain", startM = 1_609_344.0, startDay = "2026-12-01", checkedM = 3_218_688.0)
        show(TestRides.home, logOf(chain))
        tab("Settings")
        tap("User stats")
        tap("Chain")
        tap("Save")
        assertEquals("nothing changed", chain, corrected)
        tap("Chain")
        type("Miles when you added it", "9")
        tap("Save")
        assertEquals(null, (corrected as Equipment).checkedM)
        tap("Chain")
        tap("I replaced it")
        compose.onNode(hasText("Replaced") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(chain.copy(startM = 0.0, startDay = "2027-01-05", checkedM = null), corrected)
    }

    // REV-8, WT-5, GOAL-7
    @Test
    fun `the review shows weight, race targets and notable workouts below the answers`() {
        val shown = review(easyRun).copy(
            notable = listOf(Note("2027-01-05", "Tempo Run", "RPE 10, where 5.5 was expected.")),
            weight = Review.Weight("+0.9% a week", "up to +0.5% a week", "Eat a little less."),
            targets = listOf(Review.Target("Race target, bike", "3:20:00", "3:17:00", "Invented reason.")),
        )
        showReview(shown)
        val waits = compose.onNodeWithText("Run, weekly time").getUnclippedBoundsInRoot().top
        val target = compose.onNodeWithText("After: 3:17:00").getUnclippedBoundsInRoot().top
        assertTrue(waits < target)
        compose.onNodeWithText("+0.9% a week").assertExists()
        compose.onNodeWithText("Tuesday: Tempo Run").assertDoesNotExist()
        tap("1 notable workout")
        compose.onNodeWithText("Tuesday: Tempo Run").assertExists()
    }

    private fun month(until: String = "2027-02-08") = MonthReview(
        until.take(7), until = until,
        findings = listOf(MonthReview.Fact("Biggest gain", "FTP, 3% better than 4 weeks ago")),
        metrics = listOf(
            MonthReview.Metric(
                "FTP", "103 W", "watts",
                listOf(MonthReview.Fact("4 weeks ago", "100 W, now 3% better"), MonthReview.Fact("12 weeks ago", "Too little history")),
                listOf(MonthReview.Point(LocalDate.parse("2027-01-10"), 100.0), MonthReview.Point(LocalDate.parse("2027-01-31"), 103.0)),
            ),
            MonthReview.Metric("Swim speed at a similar effort", null, "percent", listOf(MonthReview.Fact("12 weeks ago", "Too little history"))),
        ),
        training = listOf(MonthReview.Window(4, "2027-01-04", "2027-02-01", listOf(MonthReview.SportTime("run", 3, 2, 10_800, 3600)), "Run falls short the most: 1 fewer session than planned.")),
        race = MonthReview.Outlook(listOf("Your goal is 5:00:00."), listOf(MonthReview.Metric("Finish time", "5:20:00 to 5:50:00", "time")), 18_000),
        patterns = listOf(MonthReview.Section("Your notes, 4 weeks", notes = listOf(Note("2027-01-11", "Easy Run", "My words;  exactly.")))),
    )

    // REV-6, REV-10 to REV-14
    @Test
    fun `the monthly review shows findings, trends, training, the race and my notes, and asks nothing`() {
        showReview(review(open = false, monday = "2027-02-08"), day = "2027-02-09")
        log = log.copy(months = listOf(month()))
        tap("Monthly")
        compose.onNodeWithText("Up to February 7").assertExists()
        compose.onNodeWithText("FTP, 3% better than 4 weeks ago").assertExists()
        compose.onNodeWithText("103 W").assertExists()
        tap("FTP")
        compose.onNodeWithText("100 W, now 3% better").assertExists()
        compose.onNodeWithContentDescription("FTP, from 100 to 103").assertExists()
        // REV-14: no trend without enough history
        tap("Swim speed at a similar effort")
        compose.onAllNodesWithText("Too little history").assertCountEquals(3)
        compose.onNodeWithContentDescription("Swim speed", substring = true).assertDoesNotExist()
        tap("Last 4 weeks")
        compose.onNodeWithText("2 of 3").assertExists()
        compose.onNodeWithText("1 hr of 3 hr").assertExists()
        // The load of the invented run of January 5, as in Analytics. No plan is there to compare with.
        val load = log.doneIn(LocalDate.parse("2027-01-04"), LocalDate.parse("2027-02-01")).mapNotNull { it.stress }.sum().roundToInt()
        compose.onNodeWithText("$load of --").assertExists()
        compose.onNodeWithText("Your goal is 5:00:00.").assertExists()
        tap("Your notes, 4 weeks")
        compose.onNodeWithText("My words;  exactly.").assertExists()
        compose.onNodeWithText("Approve", substring = true).assertDoesNotExist()
    }

    // REV-9
    @Test
    fun `monthly reviews have their own page, and earlier ones stay`() {
        val old = MonthReview("2026-12", 81, listOf(MonthReview.Section("Progress", listOf(MonthReview.Fact("Strength score", "100 → 103")))))
        showReview(review(open = false, monday = "2027-02-08"), day = "2027-02-09")
        log = log.copy(months = listOf(month(), old))
        compose.onNodeWithText("Week of February 1").assertExists()
        compose.onNodeWithText("Up to February 7").assertDoesNotExist()
        tap("Monthly")
        compose.onNodeWithText("Up to February 7").assertExists()
        compose.onNodeWithText("Week of February 1").assertDoesNotExist()
        compose.onNodeWithText("81%").assertDoesNotExist()
        // Made before server 0.26, for a calendar month.
        tap("December 2026")
        compose.onNodeWithText("81%").assertExists()
        tap("Progress")
        compose.onNodeWithText("100 → 103").assertExists()
        // The menu always opens the weekly one, also from here.
        tab("Reports")
        compose.onNodeWithText("Week of February 1").assertExists()
        tap("Monthly")
        tab("Home")
        tab("Reports")
        compose.onNodeWithText("Week of February 1").assertExists()
        tap("Monthly")
        log = log.copy(months = emptyList())
        compose.onNodeWithText("Your first monthly review appears here", substring = true).assertExists()
    }

    // REV-10, REV-11
    @Test
    fun `the weeks that the monthly review compares are chosen in Settings`() {
        show(TestRides.home)
        tab("Settings")
        tap("8 weeks")
        tap("16 weeks")
        // A tap on what is chosen already saves nothing.
        tap("4 weeks")
        assertEquals(
            listOf("review_weeks_short" to 8.0, "review_weeks_long" to 16.0),
            added.filterIsInstance<UserStat>().map { it.name to it.value },
        )
    }

    // ADJ-7: the server may not have been reached since Monday
    @Test
    fun `an old copy of the review takes no answers`() {
        showReview(review(lift), day = "2027-01-12")
        compose.onNodeWithText("Not answered in time").assertExists()
        compose.onNodeWithText("Approve").assertDoesNotExist()
        compose.onNodeWithText("Undo these").assertDoesNotExist()
    }

    // Requirements section 11: approvals need the server
    @Test
    fun `an answer that was not saved is told`() {
        showReview(review(lift))
        answering = ServerSaving(busy = true)
        compose.onNodeWithText("Approve").assertIsNotEnabled()
        answering = ServerSaving(message = "Not saved. Invented reason.")
        compose.onNodeWithText("⚠ Not saved. Invented reason.").assertExists()
        compose.onNodeWithText("Approve").assertIsEnabled()
    }

    // CAL-3
    @Test
    fun `the time to train is typed in`() {
        show(TestRides.home)
        tab("Settings")
        tap("User stats")
        tap("Weekday evening")
        type("Hours", "1")
        type("Minutes", "15")
        tap("Save")
        assertEquals(UserStat("available_weekday_evening_s", "2027-01-05", 4500.0), added.single())
    }

    // UI-1
    @Test
    @Config(qualifiers = "sw800dp-w1280dp-h800dp-land")
    fun `the tablet has a menu with names instead of the bar`() {
        show(TestRides.home)
        compose.onNodeWithContentDescription("Calendar").assertDoesNotExist()
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Calendar").performClick()
        compose.onNodeWithText("January 2027").assertIsDisplayed()
    }

    // STR-1, STR-15, STR-17, CUST-2
    @Test
    fun `a strength workout is added from my exercises and logged by ticking sets`() {
        show(TestRides.home, logOf(TestRides.lift, TestRides.hold))
        tap("+ New Workout")
        compose.onNodeWithContentDescription("Strength").performClick()
        tap("Upper body A")
        val made = added.single() as CustomWorkout
        assertEquals("three sets and two rests, one of them longer", 90L + 120 + 180, made.durationS)
        log = logOf(TestRides.lift, TestRides.hold, made)
        added.clear()
        openToday("Upper body A")
        compose.onNodeWithText("1. Invented lift, 2 × 8 at 100 lb").assertExists()
        compose.onNode(hasText("Log") and isSelectable()).performScrollTo().performClick()
        compose.onNodeWithContentDescription("Invented lift, set 1 done").performScrollTo().performClick()
        tap("Save")
        val done = (added.single() as LoggedWorkout).exercises()
        assertEquals(listOf(true, false, false), done.flatMap { it.sets }.map { it.done })
    }

    // STR-2, STR-6
    @Test
    fun `an exercise can be skipped or swapped for a new one today`() {
        val workout = customOf("Upper body A", listOf(TestRides.lift.toDo("lift"), TestRides.hold.toDo("hold")), today)!!
        show(TestRides.home, logOf(workout))
        openLogOf("Upper body A")
        compose.onAllNodesWithText("Swap or skip")[1].performScrollTo().performClick()
        tap("Skip it today")
        compose.onNodeWithText("Skipped today").assertExists()
        tap("Swap or skip")
        tap("New exercise")
        compose.onNodeWithText("Use it today").assertIsNotEnabled()
        type("Name", "Another")
        type("Sets", "1")
        type("Reps", "5")
        type("Weight (lb)", "50")
        tap("Use it today")
        tap("Tick every set")
        tap("Save")
        val (first, second) = (added.single() as LoggedWorkout).exercises()
        assertEquals(listOf("Another", "lift", "5 × 50 lb"), listOf(first.name, first.insteadOf, first.doneText()))
        assertEquals("hold" to "skipped", second.exerciseId to second.doneText())
    }

    // STR-2
    @Test
    fun `replacing an exercise for good puts the new one in its place`() {
        show(TestRides.home, logOf(TestRides.lift, TestRides.hold))
        tab("Settings")
        tap("Strength exercises")
        tap("Upper body A")
        tap("Invented hold")
        tap("Replace from now on")
        type("Name", "Another")
        tap("Bodyweight")
        type("Sets", "3")
        type("Reps", "12")
        tap("Save")
        val (new, old) = savedExercises.single()
        assertEquals(Exercise("Another", ExerciseKind.BODYWEIGHT, sets = 3, reps = 12, upperA = 1), new.exercise)
        assertEquals(ExerciseChange("log-1", TestRides.hold.copy(upperA = null)), old)
        compose.onNodeWithText("Add an exercise").assertExists()
    }

    // UI-1
    @Test
    @Config(qualifiers = "w1480dp-h924dp-mdpi")
    fun `a page is as wide as the tablet`() {
        show(TestRides.home)
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val button = compose.onNode(hasText("New Workout", substring = true) and hasClickAction()).getUnclippedBoundsInRoot()
        assertEquals(16f, (button.left - screen.left).value, 1f)
        assertEquals(16f, (screen.right - button.right).value, 1f)
    }

    // WT-1, SLEEP-1, SLEEP-3
    @Test
    fun `each morning reading leaves the card once saved`() {
        val old = BodyWeight("2027-01-03", 100.0, WeightUnit.LB)
        show(TestRides.home, logOf(old))
        compose.onNodeWithText("Morning Stats").assertExists()
        compose.onNodeWithText("days ago", substring = true).assertDoesNotExist()
        type("Weight (lb)", "100.1")
        compose.onNodeWithContentDescription("Save weight").performScrollTo().performClick()
        val new = BodyWeight("2027-01-05", 100.1, WeightUnit.LB)
        assertEquals(listOf<LogRecord>(new), added)
        log = logOf(old, new)
        compose.onNodeWithContentDescription("Save weight").assertDoesNotExist()
        type("Sleep score (0-100)", "101")
        compose.onNodeWithContentDescription("Save sleep score").assertIsNotEnabled()
        log = logOf(old, new, SleepScore("2027-01-05", 50))
        compose.onNodeWithContentDescription("Save sleep score").assertDoesNotExist()
        type("Training Readiness (0-100)", "60")
        compose.onNodeWithContentDescription("Save training readiness").performScrollTo().performClick()
        assertEquals(TrainingReadiness("2027-01-05", 60), added.last())
        log = logOf(old, new, SleepScore("2027-01-05", 50), TrainingReadiness("2027-01-05", 60))
        compose.onNodeWithText("Morning Stats").assertDoesNotExist()
    }

    // WT-1: a new user chooses first, and sees no empty box before that
    @Test
    fun `a new user chooses what to enter in the morning`() {
        show(TestRides.home, logOf().copy(asksMorning = true))
        compose.onNodeWithContentDescription("Save weight").assertDoesNotExist()
        tap("Not now")
        compose.onNodeWithText("Morning Stats").assertDoesNotExist()
        tab("Settings")
        tap("Sleep score")
        tab("Home")
        compose.onNodeWithContentDescription("Save sleep score").assertExists()
        compose.onNodeWithContentDescription("Save weight").assertDoesNotExist()
        log = log.copy(asksMorning = true)
        tap("Yes, track these")
        compose.onNodeWithContentDescription("Save weight").assertExists()
    }

    // CAL-26
    @Test
    fun `home says what a workout of the first weeks changed, and takes it back`() {
        val one = SeasonPlan.Settled("ride", "run", "2027-01-06", "Your run on Monday felt harder than expected, so the next one is 10% shorter.")
        val over = SeasonPlan.Settled("old", "swim", "2027-01-04", "Over")
        val plan = SeasonPlan(settled = listOf(over, one))
        show(TestRides.home, logOf(plan = plan))
        compose.onNodeWithText("Over").assertDoesNotExist()
        compose.onNodeWithText(one.text).assertExists()
        tap("Undo")
        val kept = UserStat("settling_kept", "2027-01-05", text = "ride")
        assertEquals(listOf<LogRecord>(kept), added)
        log = logOf(kept, plan = plan)
        compose.onNodeWithText(one.text).assertDoesNotExist()
        log = logOf(plan = plan)
        tap("OK")
        compose.onNodeWithText(one.text).assertDoesNotExist()
    }

    // UI-19
    @Test
    fun `reminders are offered on Home and can be changed in Settings`() {
        val chosen = mutableListOf<Boolean>()
        reminders = ReminderChoice(asks = true) { chosen += it; reminders = ReminderChoice(isOn = it, isBlocked = it) }
        show(TestRides.home, logOf())
        tap("Turn on")
        compose.onNodeWithText("Turn on").assertDoesNotExist()
        tab("Settings")
        compose.onNodeWithText("Android blocks notifications", substring = true).assertExists()
        reminders = ReminderChoice(isOn = true) { chosen += it }
        tap("At 8 am and 6 pm")
        assertEquals(listOf(true, false), chosen)
    }

    // WT-9
    @Test
    fun `the waist is asked only on Mondays`() {
        show(TestRides.home, logOf())
        compose.onNodeWithText("Waist (in), optional").assertDoesNotExist()
        log = logOf().copy(today = LocalDate.parse("2027-01-11"))
        compose.onNodeWithText("Relaxed, at the navel.").assertExists()
        type("Waist (in), optional", "32.5")
        compose.onNodeWithContentDescription("Save waist").performScrollTo().performClick()
        val saved = added.single() as UserStat
        assertEquals(listOf("waist_m", "2027-01-11", "32.5 in"), listOf(saved.name, saved.day, saved.shownText()))
        assertEquals(0.8255, saved.value!!, 1e-9)
        log = logOf(saved).copy(today = LocalDate.parse("2027-01-11"))
        compose.onNodeWithText("Waist (in), optional").assertDoesNotExist()
    }

    // WT-1
    @Test
    fun `saving one morning reading keeps what is typed in the others`() {
        show(TestRides.home, logOf())
        type("Weight (lb)", "100.1")
        type("Sleep score (0-100)", "50")
        type("Training Readiness (0-100)", "60")
        val weight = BodyWeight("2027-01-05", 100.1, WeightUnit.LB)
        val sleep = SleepScore("2027-01-05", 50)
        compose.onNodeWithContentDescription("Save weight").performScrollTo().performClick()
        log = logOf(weight)
        compose.onNodeWithContentDescription("Save sleep score").performScrollTo().performClick()
        log = logOf(weight, sleep)
        compose.onNodeWithContentDescription("Save training readiness").performScrollTo().performClick()
        assertEquals(listOf(weight, sleep, TrainingReadiness("2027-01-05", 60)), added)
    }

    // UI-10
    @Test
    fun `analytics shows only the chosen charts, and a tap on weight opens the entries`() {
        show(TestRides.home, logOf(BodyWeight("2027-01-05", 100.0, WeightUnit.LB), TestRides.lift))
        tab("Analytics")
        compose.onNodeWithText("Fitness, fatigue and form").assertExists()
        compose.onNodeWithContentDescription("Body").performClick()
        compose.onNodeWithText("Fitness, fatigue and form").assertDoesNotExist()
        compose.onNodeWithContentDescription("Weight (lb), from 100.0 to 100.0").performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        tap("Edit")
        type("Weight (lb)", "101")
        tap("Save")
        assertEquals(BodyWeight("2027-01-05", 101.0, WeightUnit.LB), corrected)
    }

    // UI-7, CAL-10, SYS-5
    @Test
    fun `a planned run shows its steps, pace and drills, and is logged with its copy`() {
        show(TestRides.home, logOf(UserStat("easy_run_pace_s_per_mi", "2027-01-01", 700.0), plan = TestPlans.of(TestPlans.run("a", "2027-01-05"))))
        compose.onNodeWithText("Morning · 27 min").performScrollTo().assertIsDisplayed()
        openToday("Easy run with drills")
        compose.onNodeWithText("1. 22 min easy at RPE 3.").assertExists()
        compose.onNodeWithText("Your easy pace is 11:40 per mi.").assertExists()
        compose.onNodeWithText("• You lean back: lift it less").assertDoesNotExist()
        tap("March")
        compose.onNodeWithText("• You lean back: lift it less").assertExists()
        compose.onNode(hasText("Log") and isSelectable()).performScrollTo().performClick()
        tap("Save")
        val logged = added.single() as LoggedWorkout
        assertEquals("a" to "Easy run with drills", logged.planId to PlannedWorkout.read(logged.planJson!!)!!.name)
    }

    // LOG-3, CUST-5
    @Test
    @Config(qualifiers = "w800dp-h1200dp")
    fun `a missed workout can be logged from the calendar, a coming one can't`() {
        val plan = TestPlans.of(TestPlans.swim("a", "2027-01-04"), TestPlans.run("b", "2027-01-06"))
        show(TestRides.home, logOf(Race("Invented race", "2027-01-08", Race.C), plan = plan))
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Calendar").performClick()
        compose.onNodeWithContentDescription("Race: Invented race").assertExists()
        compose.onNodeWithContentDescription("Easy run with drills, Easy, 27 min").performClick()
        compose.onNodeWithText("Save").assertDoesNotExist()
        compose.onNode(hasText("Log") and isSelectable()).assertDoesNotExist()
        compose.onNodeWithContentDescription("Edit workout").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Open-water practice, Easy, 40 min, open water, missed").performClick()
        compose.onNode(hasText("Log") and isSelectable()).performClick()
        tap("Save")
        val logged = added.single() as LoggedWorkout
        assertEquals(listOf("2027-01-04", "open_water", "a"), listOf(logged.day, logged.water, logged.planId))
    }

    // CUST-1
    @Test
    fun `changing a planned workout replaces it for today`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("a", "2027-01-05"))))
        openToday("Easy run with drills")
        corner("Edit workout")
        compose.onNode(hasSetTextAction() and hasText("Minutes")).performScrollTo().performTextReplacement("20")
        tap("Use this today")
        val made = added.single() as CustomWorkout
        assertEquals(listOf("a", 1200L, "2027-01-05"), listOf(made.replacesId, made.durationS, made.day))
    }

    // CAL-9
    @Test
    fun `an outdoor brick is logged with one save, each part with its own rating`() {
        show(TestRides.home, logOf(plan = TestPlans.of(*TestPlans.brick("2027-01-05", "outdoor_bike").toTypedArray())))
        openLogOf("Brick, easy run")
        val sliders = compose.onAllNodesWithContentDescription("How hard was the session?")
        sliders.assertCountEquals(2)
        sliders[0].performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { check(it(4f)) }
        sliders[1].performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { check(it(9f)) }
        tap("Save")
        // LOG-7: only the run was far harder.
        compose.onNodeWithText("Weather").performClick()
        compose.onNodeWithText("Save reason").performClick()
        val logs = added.map { it as LoggedWorkout }
        assertEquals(listOf("bike", "run"), logs.map { it.planId })
        assertEquals(listOf(4 to null, 9 to "weather"), logs.map { it.rpe to it.rpeReason })
        assertEquals(listOf(4800L, 1200L), logs.map { it.durationS })
    }

    // CAL-9, RIDE-8
    @Test
    fun `an indoor brick is ridden first and then its run is logged`() {
        val plan = TestPlans.of(*TestPlans.brick("2027-01-05", "indoor_bike").toTypedArray())
        show(TestRides.home, logOf(plan = plan))
        openToday("Brick, easy run")
        compose.onNodeWithText("Save").assertDoesNotExist()
        tap("Ride")
        assertEquals(listOf("bike"), started)

        val copy = plan.workouts.first().toJson()
        val ridden = TestRides.detail.summary.copy(id = "ridden", localDate = today, planId = "bike", planJson = copy)
        log = logOf(rides = listOf(ridden), plan = plan)
        compose.onNodeWithText("Done.").assertExists()
        compose.onNode(hasText("Log") and isSelectable()).performScrollTo().performClick()
        tap("Save")
        assertEquals("run", (added.single() as LoggedWorkout).planId)
    }

    // TEST-1: not guided yet
    @Test
    fun `a planned bike test can be logged but not ridden`() {
        val test = TestPlans.workout("a", "2027-01-05", "indoor_bike", """"name":"Ramp test","minutes":34,"test":true,"lines":["10 min warm-up at 50% of FTP."]""")
        show(TestRides.home, logOf(plan = TestPlans.of(test)))
        openLogOf("Ramp test")
        compose.onNodeWithText("Ride").assertDoesNotExist()
        compose.onNodeWithText("Save").assertExists()
    }

    private fun test(sport: String, name: String, values: String, more: String = "") =
        TestPlans.workout("t", "2027-01-05", sport, """"name":"$name","minutes":45,"test":true,"test_values":$values,"lines":["Invented step."]$more""")

    /** Holds the first of these cards and lets it go where it is. */
    private fun hold(card: String) {
        val at = compose.onAllNodesWithContentDescription(card)[0].getUnclippedBoundsInRoot()
        compose.onRoot().performTouchInput { down(Offset((at.left + 6.dp).toPx(), (at.top + 6.dp).toPx())) }
        compose.mainClock.advanceTimeBy(HOLD_MS + 100)
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
    }

    /** Holds a card and drags it to the middle of a day. The calendar starts at this week. */
    private fun drag(card: String, column: Int, holdMs: Long = HOLD_MS + 100) {
        val from = compose.onNodeWithContentDescription(card).getUnclippedBoundsInRoot()
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val x = screen.right * ((column + 0.5f) / 7)
        compose.onRoot().performTouchInput { down(Offset((from.left + 6.dp).toPx(), (from.top + 6.dp).toPx())) }
        compose.mainClock.advanceTimeBy(holdMs)
        compose.onRoot().performTouchInput {
            moveTo(Offset(x.toPx(), (from.top + 8.dp).toPx()))
            up()
        }
        compose.waitForIdle()
    }

    private val swim = "Open-water practice, Easy, 40 min, open water"

    // CAL-4
    @Test
    fun `a card moves to another day of the week by holding and dragging it`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.swim("s", "2027-01-05").replace("morning", "evening"))))
        tab("Calendar")
        drag(swim, column = 5)
        compose.onNodeWithText("Move Open-water practice?").assertIsDisplayed()
        compose.onNodeWithText("Tuesday, January 5 → Saturday, January 9").assertIsDisplayed()
        assertEquals("nothing before I agree", emptyList<Any>(), savedAll)
        compose.onNodeWithText("Only this one").assertDoesNotExist()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<Any>(), savedAll)
        drag(swim, column = 5)
        compose.onNodeWithText("Move").performClick()
        assertEquals(listOf(RecordWork("s", PlanChange("Open-water practice", "2027-01-09", "evening"))), savedAll)
        compose.onNodeWithText("Move Open-water practice?").assertDoesNotExist()
    }

    // CAL-4, CAL-5
    @Test
    fun `a short press or a day that is over moves nothing`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.swim("s", "2027-01-05"), TestPlans.run("old", "2027-01-04"))))
        tab("Calendar")
        drag(swim, column = 5, holdMs = 100)
        drag(swim, column = 0)
        drag("Easy run with drills, Easy, 27 min, missed", column = 3)
        compose.onNodeWithText("→", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription(swim).performClick()
        compose.onNodeWithContentDescription("Edit workout").assertExists()
    }

    // CAL-4
    @Test
    fun `holding a card at the bottom edge scrolls to later weeks`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.swim("s", "2027-01-05"))))
        tab("Calendar")
        val card = compose.onNodeWithContentDescription(swim).getUnclippedBoundsInRoot()
        val bottom = compose.onNodeWithContentDescription("Calendar").getUnclippedBoundsInRoot().top
        compose.onRoot().performTouchInput { down(Offset((card.left + 6.dp).toPx(), (card.top + 6.dp).toPx())) }
        compose.mainClock.advanceTimeBy(HOLD_MS + 100)
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { moveTo(Offset((card.left + 6.dp).toPx(), (bottom - 40.dp).toPx())) }
        compose.mainClock.advanceTimeBy(3_000)
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        val text = compose.onNodeWithText("→", substring = true).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        val day = LocalDate.parse("${text.substringAfter("→ ")} 2027", DateTimeFormatter.ofPattern("EEEE, MMMM d yyyy", Locale.ENGLISH))
        assertTrue(text, day >= LocalDate.parse("2027-02-09"))
        assertEquals(DayOfWeek.TUESDAY, day.dayOfWeek)
    }

    // CAL-4, CAL-7
    @Test
    fun `the window says which rule a move breaks`() {
        val long = TestPlans.run("long", "2027-01-08").replace("Easy run with drills", "Long run").replace(""""easy_pace"""", """"long_run":true,"easy_pace"""")
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("a", "2027-01-05"), long)))
        tab("Calendar")
        drag("Easy run with drills, Easy, 27 min", column = 3)
        compose.onNodeWithText("Thursday is the day before a hard or long run.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Evening").performClick()
        compose.onNodeWithText("Move anyway").performClick()
        assertEquals("nothing else changes", listOf(RecordWork("a", PlanChange("Easy run with drills", "2027-01-07", "evening"))), savedAll)
    }

    // CAL-4, CAL-9
    @Test
    fun `a brick is dragged as one card`() {
        show(TestRides.home, logOf(plan = TestPlans.of(*TestPlans.brick("2027-01-05", "outdoor_bike").toTypedArray())))
        tab("Calendar")
        drag("Brick, easy run, Easy, 1 hr, 40 min", column = 2)
        compose.onNodeWithText("Move").performClick()
        assertEquals(listOf(RecordWork("brick", PlanChange("Brick, easy run", "2027-01-06", "morning"))), savedAll)
    }

    // CAL-4, UI-7
    @Test
    fun `a workout is removed from its edit page and can be put back`() {
        val plan = TestPlans.of(TestPlans.run("a", "2027-01-05"))
        show(TestRides.home, logOf(plan = plan))
        openToday("Easy run with drills")
        corner("Delete workout")
        compose.onNodeWithText("Delete Easy run with drills?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<Any>(), changes)
        corner("Delete workout")
        compose.onNodeWithText("Delete").performClick()
        val (id, change) = changes.single()
        assertEquals("a" to true, id to change.removed)
        log = LogUi.of(listOf(LogEntry(id, change)), emptyList(), emptyMap(), today, ZoneId.of("UTC"), plan)
        compose.onNodeWithText("Today is a rest day.").assertExists()
        tab("Calendar")
        compose.onNodeWithContentDescription("Add").performClick()
        tap("Easy run with drills, Tuesday, January 5")
        tap("Put it back")
        assertEquals("a" to change.copy(removed = false), changes.last())
    }

    // CAL-4, CUST-1
    @Test
    fun `my version of a workout goes alone or with the planned one`() {
        val mine = CustomWorkout(LoggedSport.RUN, "Mine", "2027-01-05", 1200, targetRpe = 3.0, replacesId = "a")
        show(TestRides.home, logOf(mine, plan = TestPlans.of(TestPlans.run("a", "2027-01-05"))))
        openToday("CUSTOM - Mine")
        corner("Delete workout")
        compose.onNodeWithText("Back to the planned workout").performClick()
        assertEquals(listOf("log-0") to emptyList<Any>(), deleted to changes)
        openToday("CUSTOM - Mine")
        corner("Delete workout")
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("log-0", "log-0") to listOf("a" to true), deleted to changes.map { (id, it) -> id to it.removed })
    }

    // CAL-9
    @Test
    fun `the parts of a brick are edited alone and removed together`() {
        show(TestRides.home, logOf(plan = TestPlans.of(*TestPlans.brick("2027-01-05", "outdoor_bike").toTypedArray())))
        openToday("Brick, easy run")
        corner("Edit workout")
        compose.onNodeWithText("The run").performClick()
        compose.onNodeWithText("Edit workout").assertIsDisplayed()
        compose.onNodeWithContentDescription("Delete workout").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        corner("Delete workout")
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("brick" to true), changes.map { (id, it) -> id to it.removed })
    }

    // STR-1
    @Test
    fun `strength workouts open with a tap, and an exercise is dragged to its place`() {
        val lift = TestRides.lift.copy(upperA = 0)
        show(TestRides.home, logOf(lift, TestRides.hold.copy(upperA = 1)))
        tab("Settings")
        tap("Strength exercises")
        compose.onNodeWithText(lift.name).assertDoesNotExist()
        compose.onNodeWithText("2 exercises, ${lift.sets + TestRides.hold.sets} sets").assertExists()
        tap("Upper body A")
        compose.onNodeWithContentDescription("Move ${lift.name}").performScrollTo().performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, 12.dp.toPx())) }
            up()
        }
        assertEquals(listOf("log-1" to 0, "log-0" to 1), savedExercises.single().map { it.id to it.exercise.upperA })
    }

    // UI-9
    @Test
    fun `the longest workouts come from the log`() {
        fun swim(day: String, meters: Double) = LoggedWorkout(LoggedSport.SWIM, day, 1800, distanceM = meters)
        val entered = UserStat(Stat.LONGEST_RUN.wire, "2027-01-01", 5000.0)
        show(TestRides.home, logOf(swim("2026-12-01", 914.4), swim("2026-12-10", 457.2), entered, LoggedWorkout(LoggedSport.OUTDOOR_BIKE, "2027-01-04", 5400)))
        tab("Settings")
        tap("User stats")
        compose.onNodeWithText("1000 yd").assertExists()
        compose.onNodeWithText("The last one was 26 days ago.").assertExists()
        compose.onNodeWithText("3.11 mi").assertExists()
        compose.onNodeWithText("1 hr, 30 min").assertExists()
    }

    // CAL-5
    @Test
    @Config(qualifiers = "w800dp-h1200dp")
    fun `a missed workout can't be moved`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("a", "2027-01-04"))))
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Calendar").performClick()
        compose.onNodeWithContentDescription("Easy run with drills, Easy, 27 min, missed").performClick()
        for (button in listOf("Delete workout", "Edit workout")) compose.onNodeWithContentDescription(button).assertDoesNotExist()
        compose.onNode(hasText("Log") and isSelectable()).performClick()
        compose.onNodeWithText("Save").assertExists()
    }

    // CAL-4, CUST-1
    @Test
    fun `a workout can be added to a later day`() {
        show(TestRides.home, logOf())
        tap("+ New Workout")
        tap("Jan 5, 2027")
        // The calendar of January, with nothing before today.
        compose.onNode(hasText("Monday, January 4, 2027", substring = true)).assertIsNotEnabled()
        compose.onNode(hasText("Thursday, January 7, 2027", substring = true)).performClick()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("Every Thursday").assertDoesNotExist()
        compose.onNodeWithContentDescription("Run").performClick()
        tap("Custom")
        tap("Time")
        compose.onNode(hasSetTextAction() and hasText("Minutes")).performScrollTo().performTextReplacement("20")
        rate("How hard should it be?", 3)
        tap("Add to January 7")
        assertEquals("2027-01-07", (added.single() as CustomWorkout).day)
    }

    // TEST-2
    @Test
    fun `a run test asks before it uses the new values`() {
        val old = UserStat(Stat.RUN_HR.wire, "2027-01-01", 160.0)
        show(TestRides.home, logOf(old, plan = TestPlans.of(test("run", "30-minute test", """{"minutes":30,"hr_minutes":20}"""))))
        openLogOf("30-minute test")
        compose.onNode(hasSetTextAction() and hasText("Miles in 30 min")).performScrollTo().performTextReplacement("3")
        compose.onNode(hasSetTextAction() and hasText("HR, last 20 min")).performScrollTo().performTextReplacement("150")
        tap("Save")
        compose.onNodeWithText("Run threshold pace: 10:00 per mi").assertIsDisplayed()
        compose.onNodeWithText("Run LTHR: 160 bpm → 150 bpm").assertIsDisplayed()
        compose.onNodeWithText("Bike LTHR: 145 bpm (estimated)").assertIsDisplayed()
        assertEquals("nothing before I agree", emptyList<LogRecord>(), added)
        compose.onNodeWithText("Use them").performClick()
        val log = added.first() as LoggedWorkout
        assertEquals("t" to "Test: 3 mi in 30 min, average HR 150 over the last 20 min.", log.planId to log.notes)
        assertEquals(
            listOf(UserStat(Stat.RUN_THRESHOLD.wire, "2027-01-05", 600.0), UserStat(Stat.RUN_HR.wire, "2027-01-05", 150.0)), added.drop(1),
        )
    }

    // TEST-3
    @Test
    fun `a swim test can be logged without using its result`() {
        show(TestRides.home, logOf(plan = TestPlans.of(test("swim", "400 and 200 yd test", """{"first_yards":400,"second_yards":200}"""))))
        openLogOf("400 and 200 yd test")
        val typed = listOf("8", "10", "4", "0")
        val fields = compose.onAllNodes(hasSetTextAction() and (hasText("Minutes") or hasText("Seconds")))
        typed.forEachIndexed { index, it -> fields[index].performScrollTo().performTextReplacement(it) }
        tap("Save")
        compose.onNodeWithText("Swim threshold pace: 2:05 per 100 yd").assertIsDisplayed()
        compose.onNodeWithText("Don't use them").performClick()
        assertEquals("Test: 400 yd in 8:10, 200 yd in 4:00.", (added.single() as LoggedWorkout).notes)
    }

    // TEST-1
    @Test
    fun `the FTP of a ramp test applies only after I accept it`() {
        val plan = TestPlans.of(test("indoor_bike", "Ramp test", """{"ftp_percent":75}"""))
        val ride = TestRides.detail.copy(
            summary = TestRides.summary.copy(localDate = today, planId = "t", planJson = plan.workouts.single().toJson()),
            samples = TestRides.detail.samples.map { it.copy(powerW = 200) },
            events = listOf(RideDetail.Event(600_000, "test_start", emptyMap()), RideDetail.Event(780_000, "test_end", emptyMap())),
        )
        val ftp = UserStat(Stat.FTP.wire, "2027-01-01", 140.0)
        compose.setContent { OpekaTheme { Page("Test") { FtpResult(ride, log) { newFtp += it } } } }
        log = logOf(ftp)
        compose.onNodeWithText("FTP: 140 W → 150 W").assertExists()
        assertEquals(emptyList<Int>(), newFtp)
        tap("Use 150 W")
        assertEquals(listOf(150), newFtp)
        log = logOf(ftp, ftp.copy(day = "2027-01-05", value = 150.0))
        compose.onNodeWithText("Your FTP is now 150 W.").assertExists()
    }

    // P1, TEST-2
    @Test
    fun `after a test each effort of a run has a pace range`() {
        val run = TestPlans.run("a", "2027-01-05").replace(""""easy_pace":true""", """"easy_pace":true,"paces":[{"effort":"easy","fast":113,"slow":129},{"effort":"very easy","fast":129}]""")
        show(TestRides.home, logOf(UserStat(Stat.RUN_THRESHOLD.wire, "2027-01-01", 600.0), plan = TestPlans.of(run)))
        openToday("Easy run with drills")
        compose.onNodeWithText("Easy: 11:18-12:54 per mi").assertExists()
        compose.onNodeWithText("Very easy: slower than 12:54 per mi").assertExists()
    }

    // BIKE-3, P29
    @Test
    fun `an outdoor ride shows a heart rate range once the threshold is entered`() {
        val ride = TestPlans.workout("a", "2027-01-05", "outdoor_bike", """"name":"Outside","minutes":60,"heart_rates":[{"effort":"easy","low":81,"high":89},{"effort":"firm","low":90,"high":93}]""")
        show(TestRides.home, logOf(UserStat(Stat.BIKE_HR.wire, "2027-01-01", 160.0), plan = TestPlans.of(ride)))
        openToday("Outside")
        compose.onNodeWithText("Easy: 130-142 bpm").assertExists()
        compose.onNodeWithText("Firm: 144-149 bpm").assertExists()
    }

    // TEST-1
    @Test
    fun `after a ramp test the app asks at once whether to use the new FTP`() {
        val plan = TestPlans.of(test("indoor_bike", "Ramp test", """{"ftp_percent":75}"""))
        val ride = TestRides.detail.copy(
            summary = TestRides.summary.copy(localDate = today, planId = "t", planJson = plan.workouts.single().toJson()),
            samples = TestRides.detail.samples.map { it.copy(powerW = 200) },
            events = listOf(RideDetail.Event(600_000, "test_start", emptyMap()), RideDetail.Event(780_000, "test_end", emptyMap())),
        )
        compose.setContent { OpekaTheme { Page("Test") { FtpResult(ride, log, ask = true) { newFtp += it } } } }
        log = logOf(UserStat(Stat.FTP.wire, "2027-01-01", 140.0))
        compose.onNodeWithText("Use the new FTP?").assertIsDisplayed()
        compose.onNodeWithText("Keep the old one").performClick()
        compose.onNodeWithText("Use the new FTP?").assertDoesNotExist()
        assertEquals(emptyList<Int>(), newFtp)
        compose.onNodeWithText("Use 150 W").assertExists()
    }

    private val hills = TestPlans.workout("h", "2027-01-05", "run", """"name":"Hill repeats","minutes":34,"rpe":6,"hard":true,"blocks":[[600,3],[90,8.5],[120,2]]""")

    // LOG-10, TEST-6
    @Test
    fun `a higher max HR is offered when an intense workout is logged`() {
        show(TestRides.home, logOf(UserStat(Stat.MAX_HR.wire, "2027-01-01", 180.0), plan = TestPlans.of(hills)))
        openLogOf("Hill repeats")
        type("Highest HR (bpm)", "185")
        tap("Save")
        compose.onNodeWithText("180 bpm → 185 bpm").assertIsDisplayed()
        assertEquals(emptyList<LogRecord>(), added)
        compose.onNodeWithText("Use it").performClick()
        assertEquals(UserStat(Stat.MAX_HR.wire, "2027-01-05", 185.0), added.first())
        assertEquals(185, (added.last() as LoggedWorkout).maxHr)
        assertEquals(2, added.size)
    }

    // LOG-10, TEST-6
    @Test
    fun `a max HR that is kept or not beaten changes no stat, and the workout is saved`() {
        show(TestRides.home, logOf(UserStat(Stat.MAX_HR.wire, "2027-01-01", 180.0), plan = TestPlans.of(hills)))
        openLogOf("Hill repeats")
        type("Highest HR (bpm)", "185")
        tap("Save")
        compose.onNodeWithText("Keep the old one").performClick()
        assertEquals(185, (added.single() as LoggedWorkout).maxHr)
        added.clear()
        openLogOf("Hill repeats")
        type("Highest HR (bpm)", "170")
        tap("Save")
        assertEquals(170, (added.single() as LoggedWorkout).maxHr)
    }

    // LOG-10
    @Test
    fun `an easy workout asks for its highest HR only if it felt hard`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("a", "2027-01-05"))))
        openLogOf("Easy run with drills")
        compose.onNodeWithText("Highest HR (bpm)").assertDoesNotExist()
        rate("How hard was the session?", 8)
        compose.onNodeWithText("Highest HR (bpm)").assertExists()
    }

    // LOG-10
    @Test
    fun `a threshold ride asks only for its average HR`() {
        val ride = TestRides.detail.copy(summary = TestRides.summary.copy(workout = TestRides.rides.first { it.id == "sample-threshold-3x10" }))
        val answers = mutableListOf<RideAnswers>()
        compose.setContent { OpekaTheme { FinishScreen(ride, null, {}, answers::add, {}) } }
        compose.onNodeWithText("Highest HR (bpm)").assertDoesNotExist()
        type("Average HR (bpm)", "150")
        tap("Save")
        assertEquals(RideAnswers(avgHr = 150), answers.single())
    }

    // TEST-6, TEST-7
    @Test
    fun `user stats mark an estimated max HR, and say when a threshold can't be right`() {
        val born = UserStat(Stat.BIRTH_DATE.wire, "2027-01-01", text = "1986-06-01")
        val threshold = UserStat(Stat.RUN_HR.wire, "2027-01-01", 182.0)
        compose.setContent { OpekaTheme { StatsScreen(log, {}, {}, {}, SetupActions(openRace = {}), {}) } }
        log = logOf(born, threshold)
        compose.onNodeWithText("180 bpm (estimated)").assertExists()
        compose.onNodeWithText("177 bpm (estimated)").assertExists()
        compose.onNodeWithText("An LTHR is as high", substring = true).assertDoesNotExist()
        log = logOf(born, threshold, UserStat(Stat.MAX_HR.wire, "2027-01-02", 180.0))
        compose.onNodeWithText("180 bpm").assertExists()
        compose.onNodeWithText("An LTHR is as high", substring = true).assertExists()
    }

    // CAL-4, CAL-31
    @Test
    fun `holding a workout without moving it offers to edit or delete it`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("a", "2027-01-06"), TestPlans.run("b", "2027-01-13"), TestPlans.swim("s", "2027-01-08"))))
        tab("Calendar")
        val runs = "Easy run with drills, Easy, 27 min"
        hold(runs)
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete this one").performClick()
        assertEquals(listOf("a" to true), changes.map { (id, it) -> id to it.removed })
        hold(runs)
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Delete all Wednesday runs").performClick()
        compose.onNodeWithText("2 workouts from Wednesday, January 6 on", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Delete all").performClick()
        assertEquals(listOf("a", "b"), savedAll.filter { (it.record as? PlanChange)?.removed == true }.map { it.id })
        assertEquals("later weeks too", WeeklySeries.Kind.REMOVE, savedAll.firstNotNullOf { it.record as? WeeklySeries }.kind)
        // There is only one of these, so nothing to ask.
        hold(swim)
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithText("Edit workout").assertIsDisplayed()
    }

    // CAL-31
    @Test
    fun `all of a kind are edited at once`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("a", "2027-01-06"), TestPlans.run("b", "2027-01-13"))))
        tab("Calendar")
        hold("Easy run with drills, Easy, 27 min")
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithText("All Wednesday runs").performClick()
        compose.onNodeWithText("Edit all Wednesday runs").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Minutes")).performScrollTo().performTextReplacement("40")
        tap("Change all")
        val made = savedAll.mapNotNull { it.record as? CustomWorkout }
        assertEquals(listOf("a" to 2400L, "b" to 2400L), made.map { it.replacesId to it.durationS })
        assertTrue(added.isEmpty())
    }

    // CAL-4, CAL-5, LOG-4
    @Test
    fun `the free part of a day adds a workout or logs an injury`() {
        show(TestRides.home, logOf())
        tab("Calendar")
        compose.onNodeWithContentDescription("Monday, January 4").performClick()
        compose.onNodeWithText("Add workout").assertDoesNotExist()
        compose.onNodeWithText("Log injury, illness or travel").performClick()
        tap("Knee")
        rate("Severity", 3)
        tap("Save")
        assertEquals(InjuryIllness("injury", "2027-01-04", location = "knee", severity = 3), added.single())
        added.clear()
        compose.onNodeWithContentDescription("Wednesday, January 6").performClick()
        compose.onNodeWithText("Add workout").performClick()
        compose.onNodeWithText("Jan 6, 2027").assertExists()
        compose.onNodeWithContentDescription("Swim").performClick()
        tap("Custom")
        type("Distance (yd)", "1000")
        rate("How hard should it be?", 3)
        tap("Add to January 6")
        assertEquals("2027-01-06", (added.single() as CustomWorkout).day)
    }

    // CAL-31
    @Test
    fun `a workout of every week asks what to do with days that have one`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.swim("s", "2027-01-13"))))
        tab("Calendar")
        compose.onNodeWithContentDescription("Wednesday, January 6").performClick()
        compose.onNodeWithText("Add workout").performClick()
        compose.onNodeWithContentDescription("Swim").performClick()
        tap("Every Wednesday")
        tap("Custom")
        type("Distance (yd)", "1000")
        rate("How hard should it be?", 3)
        tap("Add every week")
        compose.onNodeWithText("One of these days has a workout").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(savedAll.isEmpty())
        tap("Add every week")
        compose.onNodeWithText("Replace the planned one").performClick()
        val series = savedAll.single().record as WeeklySeries
        assertEquals(listOf(WeeklySeries.Kind.ADD, "swim", "2027-01-06", WeeklySeries.Conflicts.REPLACE), listOf(series.kind, series.sport, series.day, series.conflicts))
    }

    // CAL-4
    @Test
    fun `a workout is dragged to another place in its day`() {
        val evening = TestPlans.swim("s", "2027-01-05").replace("morning", "evening")
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("r", "2027-01-05"), evening)))
        tab("Calendar")
        val run = compose.onNodeWithContentDescription("Easy run with drills, Easy, 27 min").getUnclippedBoundsInRoot()
        val below = compose.onNodeWithContentDescription(swim).getUnclippedBoundsInRoot()
        compose.onRoot().performTouchInput { down(Offset((run.left + 6.dp).toPx(), (run.top + 6.dp).toPx())) }
        compose.mainClock.advanceTimeBy(HOLD_MS + 100)
        compose.onRoot().performTouchInput {
            moveTo(Offset((run.left + 6.dp).toPx(), (below.bottom - 2.dp).toPx()))
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("s" to 0, "r" to 1), savedAll.map { it.id to (it.record as PlanChange).place })
        assertEquals("below an evening workout it is one too", "evening", (savedAll.last().record as PlanChange).part)
        assertTrue(changes.isEmpty())
    }

    // CAL-31
    @Test
    fun `dragging one of a kind offers to move all of them`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("a", "2027-01-05"), TestPlans.run("b", "2027-01-12"), TestPlans.swim("s", "2027-01-07"))))
        tab("Calendar")
        val at = compose.onAllNodesWithContentDescription("Easy run with drills, Easy, 27 min")[0].getUnclippedBoundsInRoot()
        val x = compose.onRoot().getUnclippedBoundsInRoot().right * (5.5f / 7)
        compose.onRoot().performTouchInput { down(Offset((at.left + 6.dp).toPx(), (at.top + 6.dp).toPx())) }
        compose.mainClock.advanceTimeBy(HOLD_MS + 100)
        compose.onRoot().performTouchInput {
            moveTo(Offset(x.toPx(), (at.top + 8.dp).toPx()))
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithText("Move Easy run with drills?").assertIsDisplayed()
        compose.onNodeWithText("All Tuesday runs").performClick()
        compose.onNodeWithText("Move all Tuesday runs?").assertIsDisplayed()
        compose.onNode(hasClickAction() and (hasText("Move") or hasText("Move anyway"))).performClick()
        val moved = savedAll.mapNotNull { work -> (work.record as? PlanChange)?.let { work.id to it.newDay } }
        assertEquals(listOf("a" to "2027-01-09", "b" to "2027-01-16"), moved)
        assertEquals("2027-01-09", savedAll.firstNotNullOf { it.record as? WeeklySeries }.move()?.day)
    }

    // CAL-4: the cards show where it lands
    @Test
    fun `the other cards make room for the one I hold`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("r", "2027-01-05"), TestPlans.swim("s", "2027-01-05"), TestPlans.swim("t", "2027-01-07"), TestPlans.ride("b", "2027-01-07"))))
        tab("Calendar")
        val run = compose.onNodeWithContentDescription("Easy run with drills, Easy, 27 min").getUnclippedBoundsInRoot()
        val swims = compose.onAllNodesWithContentDescription(swim)
        val step = swims[0].getUnclippedBoundsInRoot().top - run.top
        val second = swims[0].getUnclippedBoundsInRoot().top
        val thursday = swims[1].getUnclippedBoundsInRoot()
        compose.onRoot().performTouchInput { down(Offset((run.left + 6.dp).toPx(), (run.top + 6.dp).toPx())) }
        compose.mainClock.advanceTimeBy(HOLD_MS + 300)
        compose.waitForIdle()
        assertEquals("nothing moves until I do", second.value, swims[0].getUnclippedBoundsInRoot().top.value, 1f)
        // Past the middle of the one below, which takes its place.
        compose.onRoot().performTouchInput { moveTo(Offset((run.left + 6.dp).toPx(), (run.top + 6.dp + step * 0.7f).toPx())) }
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        assertEquals(run.top.value, swims[0].getUnclippedBoundsInRoot().top.value, 1f)
        // On another day, above its first card.
        compose.onRoot().performTouchInput { moveTo(Offset((thursday.left + 6.dp).toPx(), (thursday.top + 6.dp).toPx())) }
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        assertEquals((thursday.top + step).value, swims[1].getUnclippedBoundsInRoot().top.value, 1f)
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        compose.onNode(hasClickAction() and (hasText("Move") or hasText("Move anyway"))).performClick()
        assertEquals(listOf("r" to 0, "t" to 1, "b" to 2), savedAll.map { it.id to (it.record as PlanChange).place })
        assertEquals("2027-01-07", (savedAll.first().record as PlanChange).newDay)
    }

    // CAL-31
    @Test
    fun `the pencil and the trash can also ask about all of a kind, but only from the calendar`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("a", "2027-01-05"), TestPlans.run("b", "2027-01-12"))))
        val card = "Easy run with drills, Easy, 27 min"
        compose.onAllNodes(hasText("Easy run with drills", substring = true))[0].performScrollTo().performClick()
        compose.onNodeWithContentDescription("Edit workout").performClick()
        compose.onNodeWithText("Edit which workouts?").assertDoesNotExist()
        tab("Calendar")
        compose.onAllNodesWithContentDescription(card)[0].performClick()
        compose.onNodeWithContentDescription("Delete workout").performClick()
        compose.onNodeWithText("Delete all Tuesday runs").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("Edit workout").performClick()
        compose.onNodeWithText("All Tuesday runs").performClick()
        compose.onNodeWithText("Edit all Tuesday runs").assertIsDisplayed()
    }

    // CAL-31
    @Test
    fun `a single workout can become one of every week`() {
        show(TestRides.home, logOf(plan = TestPlans.of(TestPlans.run("a", "2027-01-06"))))
        tab("Calendar")
        hold("Easy run with drills, Easy, 27 min")
        compose.onNodeWithText("Edit").performClick()
        tap("Every Wednesday")
        tap("Do this every week")
        val series = savedAll.firstNotNullOf { it.record as? WeeklySeries }
        assertEquals(listOf(WeeklySeries.Kind.ADD, "2027-01-06"), listOf(series.kind, series.day))
        assertEquals("a", savedAll.firstNotNullOf { it.record as? CustomWorkout }.replacesId)
    }

    // LOG-6
    @Test
    fun `a workout far shorter than planned asks why`() {
        show(TestRides.home, logOf(run))
        openLogOf(run.name)
        compose.onNodeWithText("Did you finish it?").assertDoesNotExist()
        val minutes = compose.onNode(hasSetTextAction() and hasText("Minutes"))
        minutes.performScrollTo().performTextReplacement("27")
        tap("Save")
        // 10% less is still finished.
        assertEquals("completed" to null, (added.single() as LoggedWorkout).let { it.status to it.endReason })
        added.clear()
        openLogOf(run.name)
        minutes.performScrollTo().performTextReplacement("26")
        tap("Save")
        compose.onNodeWithText("Why did you stop early?", substring = true).assertIsDisplayed()
        assertTrue(added.isEmpty())
        compose.onNodeWithText("Time").performClick()
        compose.onNodeWithText("Save reason").performClick()
        assertEquals("partial" to "time", (added.single() as LoggedWorkout).let { it.status to it.endReason })
    }

    // UI-7
    @Test
    fun `a workout opens on its log only from Home, and only the second time`() {
        val plan = TestPlans.of(TestPlans.run("a", "2027-01-05"))
        show(TestRides.home, logOf(plan = plan))
        openToday("Easy run with drills")
        val onLog = compose.onNode(hasText("Log") and isSelectable())
        onLog.assertIsNotSelected()
        compose.onNodeWithContentDescription("Back").performClick()
        openToday("Easy run with drills")
        onLog.assertIsSelected()
        compose.onNodeWithContentDescription("Back").performClick()
        tab("Calendar")
        compose.onNodeWithContentDescription("Easy run with drills, Easy, 27 min").performClick()
        onLog.assertIsNotSelected()
    }

    // UI-2, UI-8
    @Test
    fun `a logged workout leaves Home, and the last one of the day is celebrated`() {
        val swimToday = run.copy(sport = LoggedSport.SWIM, name = "Laps")
        show(TestRides.home, logOf(run, swimToday))
        fun save(name: String) {
            openLogOf(name)
            tap("Save")
        }
        save(run.name)
        compose.onNodeWithText("+ New Workout").assertExists()
        log = logOf(run, swimToday, added.last())
        compose.waitForIdle()
        compose.onNodeWithText("CUSTOM - Easy").assertDoesNotExist()
        compose.onNodeWithText("That was the last one", substring = true).assertDoesNotExist()
        save("Laps")
        compose.mainClock.autoAdvance = false
        log = logOf(run, swimToday, added.first(), added.last())
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithText("That was the last one for today. Well done!").assertExists()
        compose.mainClock.advanceTimeBy(6_000)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("That was the last one", substring = true).assertDoesNotExist()
        compose.onNodeWithText("All of today's workouts are done. Enjoy and get some rest.").assertExists()
        compose.onNodeWithText("+ New Workout").assertExists()
    }

    // CAL-30
    @Test
    fun `a level that went up is said on Home and can be taken back`() {
        val beginner = UserStat("level", "2026-06-01", text = "beginner")
        val up = arrayOf(beginner, UserStat("level", "2027-01-04", text = "intermediate"), UserStat("level_up", "2027-01-04", text = "intermediate"))
        show(TestRides.home, logOf(*up))
        compose.onNodeWithText("You reached the intermediate level").performScrollTo().assertIsDisplayed()
        tap("Undo")
        assertEquals(UserStat("level", "2027-01-05", text = "beginner"), added.single())
        log = logOf(*up, added.single())
        compose.onNodeWithText("You reached", substring = true).assertDoesNotExist()
        log = logOf(*up)
        tap("OK")
        compose.onNodeWithText("You reached", substring = true).assertDoesNotExist()
        // One that I chose myself is no news.
        log = logOf(beginner, UserStat("level", "2027-01-04", text = "intermediate"))
        compose.onNodeWithText("You reached", substring = true).assertDoesNotExist()
    }

    // CAL-29
    @Test
    fun `a race that is too close is said before I save it, and stops nothing`() {
        show(TestRides.home, logOf(UserStat("level", "2027-01-01", text = "beginner"), Race("Next one", "2027-02-07", Race.A)))
        tab("Settings")
        tap("User stats")
        tap("Next one")
        tap("140.6")
        compose.onNodeWithText("Preparing for", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("usually takes at least 42 weeks, and yours is in 4 weeks", substring = true).assertExists()
        tap("Save anyway")
        assertEquals("2027-02-07", (corrected as Race).day)
    }

    private fun checkCardHeights(run: String) {
        val swim = TestPlans.swim("s", "2027-01-06")
        show(TestRides.home, logOf(plan = TestPlans.of(*TestPlans.brick("2027-01-05", "outdoor_bike").toTypedArray(), swim)))
        openCalendar()
        fun height(start: String) = compose.onNodeWithContentDescription(start, substring = true).getUnclippedBoundsInRoot().let { it.bottom - it.top }
        assertEquals(height(run).value, height("Brick, easy run").value, 0.5f)
    }

    private fun openCalendar() {
        if (compose.onAllNodesWithContentDescription("Menu").fetchSemanticsNodes().isEmpty()) return tab("Calendar").let { }
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Calendar").performClick()
    }

    // UI-13
    @Test
    fun `a brick is as high as any other card on a phone`() = checkCardHeights("Open-water practice")

    @Test
    @Config(qualifiers = "w1200dp-h800dp")
    fun `a brick is as high as any other card on a tablet`() = checkCardHeights("Open-water practice")
}
