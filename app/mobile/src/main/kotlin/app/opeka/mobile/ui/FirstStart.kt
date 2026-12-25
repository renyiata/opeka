package app.opeka.mobile.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.LogRecord
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.RaceDistance
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.PlanNeeds
import java.time.LocalDate

private enum class Step { WELCOME, JOIN, RESTORE, HEALTH, LEVEL, GOAL, TOUR, PLACE, SERVER, VALUES }

private const val BEGINNER = "beginner"
private const val DATED = "dated"
private const val UNDATED = "undated"
private const val NO_RACE = "none"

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
    val back: () -> Unit = {
        step = when (step) {
            Step.WELCOME, Step.JOIN, Step.RESTORE, Step.HEALTH -> Step.WELCOME
            Step.LEVEL -> Step.HEALTH
            Step.GOAL -> Step.LEVEL
            Step.TOUR -> Step.GOAL
            Step.PLACE -> Step.TOUR
            Step.SERVER, Step.VALUES -> Step.PLACE
        }
    }
    BackHandler(step != Step.WELCOME, back)

    when (step) {
        Step.WELCOME -> Page("Welcome to Opeka") {
            Text("Opeka plans and logs your swim, bike, run and strength training, and runs indoor rides on a smart trainer.")
            Text("There is no account, no ads and no tracking. What you enter stays on this device, or goes only to a server that you run yourself.")
            WideButton("Start") { step = Step.HEALTH }
            OutlinedButton({ step = Step.JOIN }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("I already use Opeka with a server") }
            OutlinedButton({ step = Step.RESTORE }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Restore a backup file") }
            if (LocalIsTablet.current) {
                HorizontalDivider()
                Text("Or use this tablet only for rides. It then gets no other data, and you don't enter your password here.")
                OutlinedButton(becomeRideOnly) { Text("Set up as a ride-only tablet") }
            }
        }
        Step.JOIN -> Page("Connect to your server", back) {
            Text("Your values, plan and workouts then come from there. The app opens when they arrive.")
            ServerSection(sync, syncActions)
            if (sync.address != null && !sync.busy) {
                Dim("If it doesn't open by itself, the server has no FTP yet.")
                OutlinedButton({ finish(emptyList(), true) }) { Text("Open the app") }
            }
        }
        Step.RESTORE -> Page("Restore a backup", back) { RestoreSection(backup, restore) }
        Step.HEALTH -> Page("Before you start", back) {
            Text("Does any of this apply to you?")
            Text("• Chest pain, dizziness, fainting or unusual shortness of breath, at rest or during exercise")
            Text("• A heart, kidney or metabolic disease, such as diabetes")
            Dim("Your answer is not saved. Opeka is not medical advice.")
            WideButton("None of this applies") { step = Step.LEVEL }
            OutlinedButton({ mustAsk = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Something applies, or I'm not sure") }
            if (mustAsk) {
                Warning("See a doctor before you start or go on training. You can still set up the app.")
                OutlinedButton({ step = Step.LEVEL }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Continue") }
            }
        }
        Step.LEVEL -> Page("Your experience", back) {
            Text("This sets your first weeks and how fast your plan builds up. You can change it later.")
            Choice(Stat.LEVEL.choices, level) { level = it }
            LEVELS[level]?.let { Text(it) }
            // CAL-24: a beginner starts with the smallest week in any case.
            val asks = level != null && level != BEGINNER
            if (asks) {
                Text("Did you train about this much last week?")
                Choice(Stat.FIRST_WEEK.choices, trained) { trained = it }
                if (trained == BEGINNER) Dim("Your plan then starts with a beginner's first week and builds up from there.")
            }
            WideButton("Next", enabled = level != null && (!asks || trained != null)) { step = Step.GOAL }
        }
        Step.GOAL -> Page("Your race", back) {
            Text("Are you training for a main race?")
            Choice(listOf(DATED to "Yes, with a date", UNDATED to "Yes, no date yet", NO_RACE to "No race"), goal) { goal = it }
            when (goal) {
                DATED -> {
                    OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                    DateField("Date", day) { day = it }
                    CourseFields(swim, bike, run) { newSwim, newBike, newRun ->
                        swim = newSwim
                        bike = newBike
                        run = newRun
                    }
                }
                UNDATED -> {
                    Choice(RaceDistance.entries.map { it.wire to it.title }, distance) { distance = it }
                    Dim("The plan first builds up the longest workouts for this distance, then your speed.")
                }
                NO_RACE -> Dim("The plan builds up slowly, up to the time you have.")
            }
            val isPast = day?.let { LocalDate.parse(it) < today } == true
            if (goal == DATED && isPast) Warning("This date is over.")
            val race = course(swim, bike, run)
            val isAnswered = when (goal) {
                DATED -> name.isNotBlank() && day != null && !isPast && race != null
                UNDATED -> distance != null
                else -> goal != null
            }
            WideButton("Next", enabled = isAnswered) { step = Step.TOUR }
        }
        Step.TOUR -> Page("A quick look around", back) {
            TOUR.forEach { (icon, title, text) -> Place(icon, title, text) }
            WideButton("Next") { step = Step.PLACE }
        }
        Step.PLACE -> Page("Where your data is kept", back) {
            ProsAndCons(
                "Only on this device",
                listOf("Makes your season plan, with weekly and monthly reviews", "No server or network needed", "Nothing ever leaves this device"),
                listOf("One device only", "No backup by itself: save an encrypted file now and then, in Settings"),
            )
            WideButton("Use only this device") { step = Step.VALUES }
            ProsAndCons(
                "With your own server",
                listOf(
                    "Makes the same season plan and reviews",
                    "Keeps your phone and tablet the same",
                    "A tablet can be ride-only, with nothing personal on it",
                    "Makes a checked backup every night",
                ),
                listOf("Needs a computer at home that is always on", "Takes some setup, explained in docs/setup.md", "Syncs only while the app can reach it. In between, the app works offline"),
            )
            WideButton("Connect my server") { step = Step.SERVER }
            Dim("You can connect a server later, in Settings. Your log is then sent there, and the server makes the plan from then on.")
        }
        Step.SERVER -> Page("Your server", back) {
            ServerSection(sync, syncActions)
            WideButton(if (sync.address == null) "Do this later" else "Next", enabled = !sync.busy) { step = Step.VALUES }
        }
        Step.VALUES -> Page("Your values", back) {
            Text("The next page is User stats. Enter what you know and are comfortable with. All of it stays with you.")
            SectionTitle("What a plan needs")
            PlanNeeds.VALUES.forEach { (_, text) -> Text("• $text") }
            Dim("If you don't know your FTP or paces, leave them out. Indoor rides then go by feel, runs go by time and effort, and the app helps you find the values later.")
            Dim("Injuries and strength exercises are optional, but make the plan safer and more complete.")
            WideButton("Open User stats") { finish(answers(today, level, trained, goal, distance, name, day, course(swim, bike, run)), true) }
            OutlinedButton({ finish(answers(today, level, trained, goal, distance, name, day, course(swim, bike, run)), false) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Later")
            }
        }
    }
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

/** P50 */
private val LEVELS = mapOf(
    BEGINNER to "3 workouts in the first week: a swim, a ride and a run, about 1.5 hours together. It builds up very slowly, with at least 2 rest days a week.",
    "intermediate" to "5 workouts in the first week, about 3.25 hours together. It builds up at a moderate pace.",
    "advanced" to "7 workouts in the first week, one of them strength, about 5.5 hours together. It builds up at a moderate pace.",
)

private val TOUR = listOf(
    Triple(BrickIcons.home, "Home", "Today's workouts, and anything that needs an answer. Tap a workout to see what to do, ride it or log it."),
    Triple(BrickIcons.calendar, "Calendar", "Your plan and everything you did. Hold a workout to move it to another day."),
    Triple(BrickIcons.analytics, "Analytics", "How your training and fitness change over time."),
    Triple(BrickIcons.report, "Reports", "A review of each week, with changes to your plan that you can approve or reject, and one of each month."),
    Triple(BrickIcons.settings, "Settings", "Your values and races under User stats, strength exercises, your trainer, and your backup or your server."),
)

@Composable
private fun Place(icon: ImageVector, title: String, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
    BrickIcon(icon, null)
    Column {
        SectionTitle(title)
        Text(text)
    }
}

@Composable
private fun ProsAndCons(title: String, pros: List<String>, cons: List<String>) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        pros.forEach { Text("+ $it") }
        cons.forEach { Dim("− $it") }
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
