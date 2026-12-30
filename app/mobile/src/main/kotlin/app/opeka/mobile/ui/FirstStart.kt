package app.opeka.mobile.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.LogRecord
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.PlanNeeds
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.RaceDistance
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UserStat
import java.time.DayOfWeek
import java.time.LocalDate

private enum class Step { WELCOME, JOIN, RESTORE, PRIVATE, HEALTH, LEVEL, GOAL, DISTANCE, RACE, PLACE, SERVER, VALUES }

private const val BEGINNER = "beginner"
private const val DATED = "dated"
private const val UNDATED = "undated"
private const val NO_RACE = "none"
private const val HERE = "here"
private const val AT_HOME = "server"

/** The pages after Start, in order. Some depend on the answers. */
private fun steps(goal: String?, place: String?) = listOfNotNull(
    Step.PRIVATE, Step.HEALTH, Step.LEVEL, Step.GOAL, Step.DISTANCE.takeIf { goal != NO_RACE }, Step.RACE.takeIf { goal == DATED },
    Step.PLACE, Step.SERVER.takeIf { place == AT_HOME }, Step.VALUES,
)

/**
 * UI-14: the first start, on a device without an FTP. Nothing is saved before the last page, so going back never leaves
 * half an answer behind. If a server already has my values, the FTP arrives with them and the app opens by itself.
 */
@Composable
fun FirstStartScreen(
    today: LocalDate,
    sync: SyncUi,
    syncActions: SyncActions,
    becomeRideOnly: () -> Unit,
    backup: BackupUi,
    restore: (Uri, String) -> Unit,
    /** With what to save, and whether to open User stats. */
    finish: (List<LogRecord>, Boolean) -> Unit,
) {
    var step by rememberSaveable { mutableStateOf(Step.WELCOME) }
    var level by rememberSaveable { mutableStateOf<String?>(null) }
    var trained by rememberSaveable { mutableStateOf<String?>(null) }
    var mustAsk by rememberSaveable { mutableStateOf(false) }
    var goal by rememberSaveable { mutableStateOf<String?>(null) }
    var distance by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf<String?>(null) }
    var swim by rememberSaveable { mutableStateOf("") }
    var bike by rememberSaveable { mutableStateOf("") }
    var run by rememberSaveable { mutableStateOf("") }
    var ownCourse by rememberSaveable { mutableStateOf(false) }
    var place by rememberSaveable { mutableStateOf<String?>(null) }
    var comparing by rememberSaveable { mutableStateOf(false) }

    val steps = steps(goal, place)
    val next = { step = steps[steps.indexOf(step) + 1] }
    val back: () -> Unit = {
        if (step == Step.HEALTH && mustAsk) mustAsk = false else step = steps.getOrNull(steps.indexOf(step) - 1) ?: Step.WELCOME
    }
    BackHandler(step != Step.WELCOME, back)

    AnimatedContent(
        step,
        transitionSpec = {
            // Forward comes from the right, back from the left.
            val way = if (targetState > initialState) 1 else -1
            (slideInHorizontally { way * it / 4 } + fadeIn()) togetherWith (slideOutHorizontally { -way * it / 4 } + fadeOut())
        },
        label = "step",
    ) { shown ->
        val progress = steps.indexOf(shown).takeIf { it >= 0 }?.let { Progress(it, steps.size) }
        when (shown) {
            Step.WELCOME -> IntroPage(
                "Welcome to Opeka", "Your swim, bike, run and strength training, planned for you.",
                picture = {
                    Column(verticalArrangement = Arrangement.spacedBy(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        OpekaLogo(if (LocalIsTablet.current) 168.dp else 128.dp)
                        SportMedals(if (LocalIsTablet.current) 84.dp else 60.dp)
                    }
                },
            ) {
                BigButton("Start") { step = Step.PRIVATE }
                FlowRow(horizontalArrangement = Arrangement.Center) {
                    QuietButton("I already use Opeka") { step = Step.JOIN }
                    QuietButton("Restore a backup") { step = Step.RESTORE }
                    if (LocalIsTablet.current) QuietButton("Use this tablet only for rides", becomeRideOnly)
                }
            }
            Step.JOIN -> IntroPage("Connect to your server", "Your values, plan and workouts come from there. The app opens when they arrive.", back) {
                Form {
                    ServerSection(sync, syncActions)
                    if (sync.address != null && !sync.busy) Dim("If the app doesn't open by itself, the server has no FTP yet.")
                }
                if (sync.address != null && !sync.busy) BigOutlinedButton("Open the app") { finish(emptyList(), true) }
            }
            Step.RESTORE -> IntroPage("Restore a backup", back = back) { Form { RestoreSection(backup, restore) } }
            Step.PRIVATE -> IntroPage(
                "Your data stays yours", "No account. No ads. No tracking.", back, progress, { Medal(BrickIcons.shield, Brick.medalOf(LoggedSport.INDOOR_BIKE), 148.dp, 80) },
            ) {
                IntroText("What you enter stays on this device, or goes only to a server that you run yourself.", Brick.dim)
                BigButton("Next", onClick = next)
            }
            Step.HEALTH -> IntroPage("Before you start", "Does any of this apply to you?", back, progress, { Medal(BrickIcons.heart, Brick.medalOf(LoggedSport.RUN), 104.dp, 80) }) {
                Card(Modifier.widthIn(max = 620.dp).fillMaxWidth(), RoundedCornerShape(28.dp)) {
                    Column(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp)) {
                        Symptom("Chest pain, dizziness, fainting or unusual shortness of breath, at rest or during exercise")
                        Symptom("A heart, kidney or metabolic disease, such as diabetes")
                    }
                }
                if (mustAsk) {
                    IntroText("⚠ See a doctor before you start or go on training. You can still set up the app.", Brick.warn)
                    BigButton("Continue", onClick = next)
                } else {
                    BigButton("None of this applies", onClick = next)
                    BigOutlinedButton("Something applies, or I'm not sure") { mustAsk = true }
                }
                IntroNote("Your answer is not saved. Opeka is not medical advice.")
            }
            Step.LEVEL -> IntroPage("Your experience", back = back, progress = progress) {
                PictureCards(LEVELS) { one, modifier ->
                    PictureCard(one.title, one.week, level == one.wire, modifier, { level = one.wire }) { LevelBars(LEVELS.indexOf(one) + 1) }
                }
                LEVELS.find { it.wire == level }?.let { one ->
                    val small = one.smallStart?.takeIf { trained == BEGINNER }
                    WeekPicture(if (small == null) "Your first week could look like this" else "You start with a smaller week, for example", small ?: one.days, one.pace)
                }
                // CAL-24: a beginner starts with the smallest week in any case.
                val asks = level != null && level != BEGINNER
                if (asks) {
                    IntroText("Did you train about this much last week?")
                    ShortAnswers(Stat.FIRST_WEEK.choices, trained) { trained = it }
                }
                BigButton("Next", level != null && (!asks || trained != null), next)
                IntroNote("You can change your level later, in Settings.")
            }
            Step.GOAL -> IntroPage("Your goal", "Are you training for a main race?", back, progress) {
                PictureCards(GOALS) { (wire, title, text), modifier ->
                    PictureCard(title, text, goal == wire, modifier, { goal = wire }) {
                        when (wire) {
                            DATED -> Medal(BrickIcons.race, Brick.medalOf(LoggedSport.RUN), 72.dp)
                            UNDATED -> Medal(BrickIcons.target, Brick.medalOf(LoggedSport.SWIM), 72.dp)
                            else -> Medal(BrickIcons.heart, Brick.medalOf(LoggedSport.INDOOR_BIKE), 72.dp)
                        }
                    }
                }
                BigButton("Next", goal != null, next)
            }
            Step.DISTANCE -> IntroPage("How far?", if (goal == DATED) null else "The plan first builds up your longest workouts, then your speed.", back, progress) {
                val filled = RaceDistance.entries.find { it.texts() == listOf(swim, bike, run) }
                PictureCards(RaceDistance.entries) { one, modifier ->
                    val isChosen = if (goal == DATED) filled == one else distance == one.wire
                    val text = listOf(
                        "Swim ${distanceWithUnit(one.swimM, LoggedSport.SWIM)}", "Bike ${distanceWithUnit(one.bikeM, LoggedSport.OUTDOOR_BIKE)}",
                        "Run ${distanceWithUnit(one.runM, LoggedSport.RUN)}",
                    ).joinToString("\n")
                    PictureCard(one.title, text, isChosen, modifier, {
                        distance = one.wire
                        one.texts().let { (newSwim, newBike, newRun) ->
                            swim = newSwim
                            bike = newBike
                            run = newRun
                        }
                    }) { LevelBars(one.ordinal + 1, RaceDistance.entries.size) }
                }
                if (goal == DATED) {
                    if (ownCourse) {
                        Form {
                            CourseBoxes(swim, bike, run) { newSwim, newBike, newRun ->
                                swim = newSwim
                                bike = newBike
                                run = newRun
                            }
                        }
                    } else {
                        QuietButton("My race has other distances") { ownCourse = true }
                    }
                }
                BigButton("Next", if (goal == DATED) course(swim, bike, run) != null else distance != null, next)
            }
            Step.RACE -> IntroPage("Your race", "What is it called, and when is it?", back, progress, { Medal(BrickIcons.race, Brick.medalOf(LoggedSport.RUN), 104.dp, 80) }) {
                val isPast = day?.let { LocalDate.parse(it) < today } == true
                Form {
                    OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                    DateField("Date", day, minHeight = 64.dp) { day = it }
                    if (isPast) Warning("This date is over.")
                }
                BigButton("Next", name.isNotBlank() && day != null && !isPast, next)
            }
            Step.PLACE -> IntroPage("Where your data lives", "Both make the same plan and reviews.", back, progress) {
                PictureCards(PLACES) { one, modifier ->
                    PictureCard(one.title, one.text, place == one.wire, modifier, { place = one.wire }) {
                        val isHere = one.wire == HERE
                        Medal(if (isHere) BrickIcons.device else BrickIcons.server, Brick.medalOf(if (isHere) LoggedSport.INDOOR_BIKE else LoggedSport.SWIM), 72.dp)
                    }
                }
                if (comparing) PictureCards(PLACES) { one, modifier -> ProsAndCons(one, modifier) } else QuietButton("Compare them") { comparing = true }
                BigButton("Next", place != null, next)
                IntroNote("You can connect a server later, in Settings.")
            }
            Step.SERVER -> IntroPage("Your server", back = back, progress = progress) {
                Form { ServerSection(sync, syncActions) }
                BigButton(if (sync.address == null) "Do this later" else "Next", !sync.busy, next)
            }
            Step.VALUES -> IntroPage("Almost there!", "Your plan needs a few values. Enter what you know.", back, progress, { SportMedals(if (LocalIsTablet.current) 72.dp else 56.dp) }) {
                Card(Modifier.widthIn(max = 620.dp).fillMaxWidth(), RoundedCornerShape(28.dp)) {
                    Column(Modifier.padding(24.dp), Arrangement.spacedBy(16.dp)) {
                        PlanNeeds.VALUES.forEach { (_, text) -> Point(BrickIcons.clock, "Needed: ${text.replaceFirstChar(Char::lowercase)}") }
                        Point(BrickIcons.target, "If you know them: your FTP and paces. Without them, workouts go by feel, and the app helps you find them later.")
                        Point(BrickIcons.heart, "Optional: injuries and strength exercises. They make the plan safer and more complete.")
                    }
                }
                val made = { answers(today, level, trained, goal, distance, name, day, course(swim, bike, run)) }
                BigButton("Enter my values") { finish(made(), true) }
                QuietButton("Later") { finish(made(), false) }
            }
        }
    }
}

/** What is read from left to right, such as boxes to type in, under a centered title. */
@Composable
private fun Form(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.widthIn(max = 620.dp).fillMaxWidth(), Arrangement.spacedBy(16.dp), content = content)

@Composable
private fun Symptom(text: String) = Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Box(Modifier.padding(top = 8.dp).size(10.dp).background(Brick.warn, CircleShape))
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Normal)
}

@Composable
private fun Point(icon: ImageVector, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
    BrickIcon(icon, null, 32.dp)
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

private fun answers(
    today: LocalDate, level: String?, trained: String?, goal: String?, distance: String?, name: String, day: String?, course: Triple<Double, Double, Double>?,
): List<LogRecord> = listOfNotNull(
    level?.let { UserStat(Stat.LEVEL.wire, today.toString(), text = it) },
    trained?.takeIf { level != BEGINNER }?.let { UserStat(Stat.FIRST_WEEK.wire, today.toString(), text = it) },
    when (goal) {
        DATED -> if (day == null || course == null) null else Race(name.trim(), day, Race.A, course.first, course.second, course.third)
        UNDATED -> distance?.let { UserStat(Stat.TRAINING_FOR.wire, today.toString(), text = it) }
        NO_RACE -> UserStat(Stat.TRAINING_FOR.wire, today.toString(), text = NO_RACE)
        else -> null
    },
)

/** P50 and, for `intermediate`, the first of the milestones. A test compares the weeks with the planner's. */
internal class LevelCard(
    val wire: String, val title: String, val week: String, val days: Map<DayOfWeek, List<LoggedSport>>, val pace: String,
    /** The first week if I trained less before (CAL-24). */
    val smallStart: Map<DayOfWeek, List<LoggedSport>>? = null,
)

internal val LEVELS = listOf(
    LevelCard(
        BEGINNER, "Beginner", "Starts with 3 workouts\nin about 1.5 hours a week",
        mapOf(DayOfWeek.TUESDAY to listOf(LoggedSport.RUN), DayOfWeek.THURSDAY to listOf(LoggedSport.INDOOR_BIKE), DayOfWeek.SUNDAY to listOf(LoggedSport.SWIM)),
        "After that, your weekly training time grows very slowly. You always have at least 2 rest days a week.",
    ),
    LevelCard(
        "intermediate", "Intermediate", "Starts with 5 workouts\nin about 3.25 hours a week",
        mapOf(
            DayOfWeek.TUESDAY to listOf(LoggedSport.RUN), DayOfWeek.THURSDAY to listOf(LoggedSport.INDOOR_BIKE), DayOfWeek.FRIDAY to listOf(LoggedSport.SWIM),
            DayOfWeek.SATURDAY to listOf(LoggedSport.RUN), DayOfWeek.SUNDAY to listOf(LoggedSport.INDOOR_BIKE),
        ),
        "After that, your weekly training time grows at a moderate pace.",
        mapOf(
            DayOfWeek.TUESDAY to listOf(LoggedSport.RUN), DayOfWeek.THURSDAY to listOf(LoggedSport.INDOOR_BIKE), DayOfWeek.FRIDAY to listOf(LoggedSport.SWIM),
            DayOfWeek.SUNDAY to listOf(LoggedSport.INDOOR_BIKE),
        ),
    ),
    LevelCard(
        "advanced", "Advanced", "Starts with 7 workouts\nin about 5.5 hours a week",
        mapOf(
            DayOfWeek.TUESDAY to listOf(LoggedSport.RUN, LoggedSport.SWIM), DayOfWeek.THURSDAY to listOf(LoggedSport.INDOOR_BIKE, LoggedSport.STRENGTH),
            DayOfWeek.FRIDAY to listOf(LoggedSport.SWIM), DayOfWeek.SATURDAY to listOf(LoggedSport.RUN), DayOfWeek.SUNDAY to listOf(LoggedSport.INDOOR_BIKE),
        ),
        "After that, your weekly training time grows at a moderate pace.",
        mapOf(DayOfWeek.TUESDAY to listOf(LoggedSport.RUN, LoggedSport.SWIM), DayOfWeek.THURSDAY to listOf(LoggedSport.INDOOR_BIKE), DayOfWeek.FRIDAY to listOf(LoggedSport.SWIM)),
    ),
)

private val GOALS = listOf(
    Triple(DATED, "Yes, with a date", "The plan leads up to race day."),
    Triple(UNDATED, "Yes, no date yet", "Get ready for a distance, and choose a race later."),
    Triple(NO_RACE, "No race", "Your training time grows slowly, up to what you have time for."),
)

private class DataPlace(val wire: String, val title: String, val text: String, val pros: List<String>, val cons: List<String>)

private val PLACES = listOf(
    DataPlace(
        HERE, "This device", "Ready right away. No server or network needed.",
        listOf("Makes your season plan, with weekly and monthly reviews", "Nothing ever leaves this device"),
        listOf("One device only", "No backup by itself: save an encrypted file now and then, in Settings"),
    ),
    DataPlace(
        AT_HOME, "My own server", "Keeps your phone and tablet the same. Takes some setup.",
        listOf("Makes the same season plan and reviews", "A tablet can be ride-only, with nothing personal on it", "Makes a checked backup every night"),
        listOf("Needs a computer at home that is always on", "Its setup is explained in docs/setup.md", "Syncs only while the app can reach it. In between, the app works offline"),
    ),
)

@Composable
private fun ProsAndCons(one: DataPlace, modifier: Modifier) = Card(modifier) {
    Column(Modifier.padding(20.dp), Arrangement.spacedBy(8.dp)) {
        one.pros.forEach { Text("+ $it") }
        one.cons.forEach { Dim("− $it") }
    }
}

/** UI-14, on Home until there is a plan. Never on a device that already has one. */
@Composable
fun PlanNeedsCard(log: LogUi, sync: SyncUi, openStats: () -> Unit, openSettings: () -> Unit, hide: () -> Unit) {
    val needs = log.planNeeds ?: return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            SectionTitle("Your plan")
            if (needs.isEmpty() && log.plansItself) {
                Text("Everything is entered. The plan appears here in a moment and starts on a Monday.")
            } else if (needs.isEmpty() && sync.address != null) {
                Text("Everything is entered. The plan comes with the next sync and starts on a Monday.")
            } else {
                Text("Before there is a plan, these are missing:")
                needs.forEach { Text("• $it") }
                if (sync.address == null && !log.plansItself) Text("• The login to your server, which makes the plan")
                Dim("You can already log workouts and ride your own.")
            }
            if (needs.isNotEmpty()) OutlinedButton(openStats) { Text("User stats") }
            if (sync.address == null && !log.plansItself) OutlinedButton(openSettings) { Text("Connect a server") }
            OutlinedButton(hide) { Text("Hide") }
        }
    }
}
