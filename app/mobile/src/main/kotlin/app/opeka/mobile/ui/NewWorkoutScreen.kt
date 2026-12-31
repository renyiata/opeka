package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.opeka.core.load.StrengthSets
import app.opeka.core.load.durationText
import app.opeka.core.strength.WorkoutExercise
import app.opeka.core.uuidV7
import app.opeka.core.workout.CustomStep
import app.opeka.core.workout.FirstTest
import app.opeka.core.workout.Role
import app.opeka.core.workout.Workout
import app.opeka.core.workout.WorkoutJson
import app.opeka.core.workout.customRide
import app.opeka.mobile.data.CustomWorkout
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.PlannedWorkout
import app.opeka.mobile.data.RecordWork
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.SeriesPlanner
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.StrengthWorkout
import app.opeka.mobile.data.WeeklySeries
import app.opeka.mobile.data.customDay
import app.opeka.mobile.data.isRampTest
import app.opeka.mobile.data.plain
import app.opeka.mobile.data.rideOrNull
import app.opeka.mobile.data.strengthOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.json.Json

/** Everything typed on the page. Text, so a half-typed number survives a rotation. */
data class CustomInput(
    val sport: LoggedSport = LoggedSport.INDOOR_BIKE,
    val name: String = "",
    val hours: String = "",
    val minutes: String = "",
    val effort: Int? = null,
    /** The distance of a swim or run, in the unit shown. */
    val distance: String = "",
    /** A run is planned by time instead of distance. */
    val byTime: Boolean = false,
    /** Minutes and % of FTP of each step. A new ride starts with one empty step (CUST-7). */
    val steps: List<Pair<String, String>> = listOf("" to ""),
    /** The exercises of a strength workout, in order. */
    val exercises: List<WorkoutExercise> = emptyList(),
    /** The exercise being typed. The workout can't be saved while it is open, or it would be lost. */
    val open: OpenExercise? = null,
) {
    val strength: StrengthSets? get() = StrengthSets.of(exercises)

    /** A swim is planned by its distance, a run by either (CUST-7). */
    val asksDistance get() = sport == LoggedSport.SWIM || (sport == LoggedSport.RUN && !byTime)

    fun meters(): Double? = distance.toDoubleOrNull()?.takeIf { it > 0 && asksDistance }?.let { distanceUnit(sport).toStored(it) }

    /** How long the distance takes. Null without a pace: then the user enters the time too. */
    fun paceSeconds(secondsPerMeter: Double?): Long? = secondsPerMeter?.let { pace -> meters()?.let { (it * pace).roundToLong().coerceAtLeast(1) } }

    /** Null if something is missing. [secondsPerMeter] is the user's pace in this sport. */
    fun toCustom(day: LocalDate, secondsPerMeter: Double? = null): CustomWorkout? {
        val name = name.trim().ifEmpty { sport.kind.text }
        val blank = CustomWorkout(sport, name, day.toString(), durationS = 0)
        return when (sport) {
            LoggedSport.INDOOR_BIKE -> {
                val parsed = steps.filter { it != "" to "" }.map { (minutes, percent) ->
                    val time = minutes.toIntOrNull()?.takeIf { it in 1..CustomStep.MAX_MINUTES } ?: return null
                    CustomStep(time, percent.toIntOrNull()?.takeIf { it in 1..CustomStep.MAX_PERCENT } ?: return null)
                }
                if (parsed.isEmpty()) return null
                customOf(customRide(uuidV7().toString(), name, parsed), day)
            }
            LoggedSport.STRENGTH -> customOf(name, exercises, day).takeIf { open == null }
            else -> {
                val meters = meters()
                if (asksDistance && meters == null) return null
                val seconds = paceSeconds(secondsPerMeter) ?: mapOf(Field.HOURS to hours, Field.MINUTES to minutes).enteredSeconds() ?: return null
                blank.copy(durationS = seconds, targetRpe = effort?.toDouble() ?: return null, distanceM = meters)
            }
        }
    }

    companion object {
        val Saver = listSaver<CustomInput, Any?>(
            save = {
                listOf(
                    it.sport.name, it.name, it.hours, it.minutes, it.effort, Json.encodeToString(it.exercises), Json.encodeToString(it.open),
                    it.distance, it.byTime,
                ) +
                    it.steps.flatMap { (minutes, percent) -> listOf(minutes, percent) }
            },
            restore = { saved ->
                val steps = saved.drop(9).chunked(2) { (minutes, percent) -> (minutes as String) to (percent as String) }
                CustomInput(
                    LoggedSport.valueOf(saved[0] as String), saved[1] as String, saved[2] as String, saved[3] as String,
                    saved[4] as Int?, saved[7] as String, saved[8] as Boolean, steps, Json.decodeFromString(saved[5] as String),
                    Json.decodeFromString(saved[6] as String),
                )
            },
        )

        /**
         * The form for an existing workout. A ramp becomes a step at its middle, because a custom step has one target.
         */
        fun of(custom: CustomWorkout, secondsPerMeter: Double? = null): CustomInput {
            // A planned swim has only its time here, so this is about how far it is.
            val meters = custom.distanceM
                ?: secondsPerMeter?.takeIf { custom.sport == LoggedSport.SWIM }?.let { roundedSwim(custom.durationS / it) }
            val minutes = wholeMinutes(custom.durationS)
            // The ramp of a test is no ride to change.
            val steps = custom.rideOrNull()?.expand()?.takeIf { it.none { step -> step.role == Role.TEST } }?.map {
                wholeMinutes(it.seconds.toLong()).coerceAtLeast(1).toString() to ((it.fromPct + it.toPct) / 2).roundToInt().toString()
            }
            return CustomInput(
                sport = custom.sport,
                name = custom.name,
                hours = (minutes / 60).takeIf { it > 0 }?.toString().orEmpty(),
                minutes = (minutes % 60).toString(),
                effort = custom.targetRpe?.roundToInt(),
                distance = meters?.let { distanceText(it, custom.sport) }.orEmpty(),
                byTime = custom.sport == LoggedSport.RUN && custom.distanceM == null,
                steps = steps ?: listOf("" to ""),
                exercises = custom.strengthOrNull()?.exercises.orEmpty(),
            )
        }
    }
}

/** A shorter distance as the user would enter it, in their unit (CAL-31). */
fun enteredDistance(meters: Double, sport: LoggedSport): Double = if (sport == LoggedSport.SWIM) {
    roundedSwim(meters)
} else {
    distanceUnit(sport).let { it.toStored((it.fromStored(meters) * 10).roundToInt().coerceAtLeast(1) / 10.0) }
}

/** To a multiple of 50 yd or m, as in every pool. */
private fun roundedSwim(meters: Double): Double = Shown.units.swim.let { it.toStored((it.fromStored(meters) / 50).roundToInt().coerceAtLeast(1) * 50.0) }

fun customOf(ride: Workout, day: LocalDate) = CustomWorkout(
    sport = LoggedSport.INDOOR_BIKE,
    name = ride.name,
    day = day.toString(),
    durationS = ride.expand().sumOf { it.seconds.toLong() },
    workoutJson = WorkoutJson.write(ride),
)

/** A copy of a template for one day (CUST-2). Null if this version of the app can't read its ride. */
fun customOf(template: PlannedWorkout, day: LocalDate): CustomWorkout? {
    val isRidden = template.sport == LoggedSport.INDOOR_BIKE
    // A new ID: a ride keeps pointing to the steps it was ridden with.
    val ride = if (isRidden) template.rideOrNull()?.copy(id = uuidV7().toString()) ?: return null else null
    return CustomWorkout(
        sport = template.sport,
        name = template.name,
        day = day.toString(),
        durationS = template.minutes * 60L,
        targetRpe = template.rpe.takeIf { !isRidden },
        workoutJson = ride?.let(WorkoutJson::write),
        // The steps of an indoor ride are already in the workout.
        templateJson = (if (isRidden) template.copy(ride = null) else template).toJson(),
    )
}

/** Null without any exercises. Its duration and effort come from the sets (STR-17). */
fun customOf(name: String, exercises: List<WorkoutExercise>, day: LocalDate): CustomWorkout? = StrengthSets.of(exercises)?.let {
    CustomWorkout(LoggedSport.STRENGTH, name, day.toString(), it.seconds, targetRpe = it.rpe, workoutJson = Json.encodeToString(it))
}

/** The values to start from when a planned workout is changed for its day (CUST-1). A test has none. */
fun DayWorkout.asCustom() = CustomWorkout(
    sport = sport,
    name = name,
    day = day.toString(),
    durationS = seconds,
    targetRpe = expectedRpe.takeIf { sport != LoggedSport.INDOOR_BIKE },
    workoutJson = when (sport) {
        LoggedSport.INDOOR_BIKE -> workout?.takeIf { !isRampTest }?.let(WorkoutJson::write)
        else -> StrengthSets.of(exercises)?.let { Json.encodeToString(it) }
    },
)

/** Adds a workout for today or a later day, or changes one: a template from the library, or a custom one (CUST-1 to CUST-7). */
@Composable
fun NewWorkoutScreen(
    /** The workout to change, or null for a new one. */
    current: CustomWorkout?,
    log: LogUi,
    openExercises: () -> Unit,
    save: (CustomWorkout) -> Unit,
    back: () -> Unit,
    /** The planned workout that it replaces. */
    instead: DayWorkout? = null,
    corner: @Composable () -> Unit = {},
    /** The day that was tapped in the calendar, which also offers a weekly workout. Null on Home. */
    firstDay: LocalDate? = null,
    /** Changes all workouts of its kind (CAL-31). */
    all: Boolean = false,
    saveAll: (List<RecordWork>) -> Unit = {},
    /** Whether the changed workout can repeat from now on. */
    offersWeekly: Boolean = false,
) {
    var input by rememberSaveable(stateSaver = CustomInput.Saver) { mutableStateOf(current?.let { CustomInput.of(it, log.secondsPerMeter(it.sport)) } ?: CustomInput()) }
    var chosen by rememberSaveable { mutableStateOf((instead?.day ?: firstDay ?: log.today).toString()) }
    var weekly by rememberSaveable { mutableStateOf(false) }
    var clash by remember { mutableStateOf<CustomWorkout?>(null) }
    var testWeekly by remember { mutableStateOf(false) }
    // One that has no more of its kind can become a weekly workout.
    val canRepeat = if (instead == null) firstDay != null else offersWeekly && !all && instead.brick == null && !log.hasMoreLike(listOf(instead))
    val title = if (all && instead != null) "Edit all ${instead.kindText}" else if (current == null) "New workout" else "Edit workout"
    Page(title, back, corner, listOf(input.sport)) {
    val day = maxOf(LocalDate.parse(chosen), log.today)
    fun addWeekly(made: CustomWorkout, conflicts: WeeklySeries.Conflicts?) = saveAll(
        if (instead != null) log.series.repeat(instead, made, conflicts, uuidV7().toString()) else listOf(RecordWork(uuidV7().toString(), WeeklySeries(WeeklySeries.Kind.ADD, made.sport.plain(), made.day, SeriesPlanner.write(made), conflicts))),
    )
    fun finish(made: CustomWorkout) {
        testWeekly = (weekly || all) && customDay("new", made).content?.test == true
        when {
            testWeekly -> Unit
            all && instead != null -> saveAll(log.series.changeAll(instead, made, uuidV7().toString()))
            !weekly -> save(made)
            log.series.conflictsOf(made, instead).isNotEmpty() -> clash = made
            else -> addWeekly(made, null)
        }
    }
    clash?.let { made -> ConflictDialog(made, instead, log, { clash = null }) { addWeekly(made, it) } }
    // The parts of a brick stay together.
    if (instead?.brick == null) DateField("Day", day.toString(), range = log.today..log.today.plusDays(DAYS_AHEAD)) { chosen = it }
    if (canRepeat) {
        Choice(listOf("once" to "Once", "weekly" to "Every ${day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}"), if (weekly) "weekly" else "once") { weekly = (it ?: if (weekly) "weekly" else "once") == "weekly" }
    }
    if (weekly || all) Dim("Shorter in recovery and taper weeks, and none in the week of an A race or the recovery after it.")
    if (testWeekly) Warning("A test can't repeat every week. Choose another workout, or only once.")
    WithWarnings({ log.warnings(listOf(customDay("new", it)), listOfNotNull(instead)) }, ::finish) { check ->
    // A change starts from the values of the workout.
    var custom by rememberSaveable { mutableStateOf(current != null) }
    var incomplete by rememberSaveable { mutableStateOf(false) }

    SportPicker(input.sport.kind) {
        input = input.copy(sport = it.sport)
        incomplete = false
    }
    if (input.sport.kind == SportKind.BIKE) {
        val places = listOf(LoggedSport.INDOOR_BIKE.name to "Indoors", LoggedSport.OUTDOOR_BIKE.name to "Outdoors")
        Choice(places, input.sport.name) { it?.let { place -> input = input.copy(sport = LoggedSport.valueOf(place)) } }
    }
    val list = @Composable { Templates(input.sport, log, day, openExercises, check) }
    val form = @Composable {
        val pace = log.secondsPerMeter(input.sport)
        CustomForm(input, pace) {
            input = it
            incomplete = false
        }
        if (incomplete) {
            Warning(
                when (input.sport) {
                    LoggedSport.INDOOR_BIKE -> "Enter minutes and % of FTP, up to ${CustomStep.MAX_PERCENT}."
                    LoggedSport.STRENGTH -> if (input.open == null) "Add at least one exercise." else "Add or cancel the open exercise first."
                    else -> "Enter ${if (!input.asksDistance) "a duration" else if (pace == null) "a distance, a duration" else "a distance"} and how hard it should be."
                },
            )
        }
        val whenText = if (day == log.today) "today" else day.format(BUTTON_DAY)
        WideButton(if (weekly) (if (instead == null) "Add every week" else "Do this every week") else if (all) "Change all" else if (current == null) "Add to $whenText" else if (day == log.today) "Use this today" else "Use this on $whenText") {
            val made = input.toCustom(day, pace)
            if (made == null) incomplete = true else check(made)
        }
    }
    when {
        LocalIsTablet.current -> TwoColumns(
            {
                SectionTitle("Choose a template")
                list()
            },
            {
                SectionTitle("Or make a custom one")
                form()
            },
        )
        else -> {
            Choice(listOf("template" to "Template", "custom" to "Custom"), if (custom) "custom" else "template") {
                custom = if (it == null) custom else it == "custom"
            }
            if (custom) form() else list()
        }
    }
    }
    }
}

/** A year (SYS-2). */
private const val DAYS_AHEAD = 365L
val BUTTON_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM d")

/** The workouts of the library, and the user's strength workouts (CUST-2, CUST-3). One tap chooses one. */
@Composable
private fun Templates(sport: LoggedSport, log: LogUi, day: LocalDate, openExercises: () -> Unit, use: (CustomWorkout) -> Unit) {
    if (sport == LoggedSport.STRENGTH) {
        val filled = StrengthWorkout.entries.map { it to log.exercisesOf(it) }.filter { (_, exercises) -> exercises.isNotEmpty() }
        if (filled.isEmpty()) {
            Text("Add your exercises first.")
            OutlinedButton(openExercises) { Text("Strength exercises") }
        }
        filled.forEach { (which, exercises) ->
            val made = customOf(which.text, exercises.map { it.record.toDo(it.id, lower = which == StrengthWorkout.LOWER) }, day) ?: return@forEach
            TemplateCard(which.text, "${summaryOf(exercises)}, ${durationText(made.durationS)}", customDay("", made).blocks) { use(made) }
        }
        return
    }
    val templates = remember(log.plan, sport, day) {
        log.plan?.templates.orEmpty().filter { it.sport == sport }.mapNotNull { one -> customOf(one, day)?.let { one to it } }
    }
    // Offers the first test while there is no FTP (TEST-8).
    if (sport == LoggedSport.INDOOR_BIKE && log.history(Stat.FTP).isEmpty()) {
        if (log.firstTestIsDue) {
            FirstTest.entries.forEach { test ->
                val made = remember(test, day) { customOf(test.workout(uuidV7().toString()), day) }
                TemplateCard(test.title, test.shownText(), remember(made) { customDay("", made).blocks }) { use(made) }
            }
        } else {
            Dim(TOO_EARLY)
        }
    }
    if (templates.isEmpty()) Text("The templates come with your plan." + if (log.plansItself) "" else " Sync with the server to get them.")
    templates.forEach { (template, made) ->
        val shown = remember(made) { customDay("", made) }
        val summary = listOfNotNull(durationText(made.durationS), shown.difficulty?.text(), template.purpose).joinToString(" · ")
        TemplateCard(template.name, summary, shown.blocks) { use(made) }
    }
}

@Composable
private fun SportPicker(chosen: SportKind, choose: (SportKind) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    SportKind.entries.forEach { kind ->
        OutlinedButton(
            onClick = { choose(kind) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { selected = kind == chosen },
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = if (kind == chosen) Brick.of(kind.sport) else Brick.panel,
                contentColor = Brick.text,
            ),
        ) { BrickIcon(BrickIcons.of(kind.sport), kind.text) }
    }
}

@Composable
private fun CustomForm(input: CustomInput, pace: Double?, change: (CustomInput) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    OutlinedTextField(
        input.name,
        { change(input.copy(name = it.take(MAX_NAME))) },
        Modifier.fillMaxWidth(),
        label = { Text("Name (optional)") },
        singleLine = true,
    )
    when (input.sport) {
        LoggedSport.INDOOR_BIKE -> Steps(input.steps) { change(input.copy(steps = it)) }
        LoggedSport.STRENGTH -> {
            SectionTitle("Exercises")
            ExerciseBuilder(input.exercises, input.open) { exercises, open -> change(input.copy(exercises = exercises, open = open)) }
            input.strength?.let { Dim("About ${durationText(it.seconds)}") }
        }
        else -> {
            if (input.sport == LoggedSport.RUN) {
                Choice(listOf("distance" to "Distance", "time" to "Time"), if (input.byTime) "time" else "distance") {
                    if (it != null) change(input.copy(byTime = it == "time"))
                }
            }
            if (input.asksDistance) {
                NumberField("Distance (${distanceUnit(input.sport).label})", input.distance, 5, input.sport == LoggedSport.RUN) { change(input.copy(distance = it)) }
                val seconds = input.paceSeconds(pace)
                if (pace == null) Dim("You have no easy run pace yet, so enter about how long it takes too.")
                if (seconds != null) Dim("About ${durationText(seconds)} at your ${if (input.sport == LoggedSport.SWIM) "pool" else "easy run"} pace")
            }
            if (!input.asksDistance || pace == null) {
                SideBySide({ NumberField("Hours", input.hours, 2) { change(input.copy(hours = it)) } }) {
                    NumberField("Minutes", input.minutes, 3) { change(input.copy(minutes = it)) }
                }
            }
            RatingSlider(
                "How hard should it be?", input.effort, RideAnswers.RPE_RANGE, { change(input.copy(effort = it)) }, unset = "Not chosen", color = ::effortColor,
            )
        }
    }
}

@Composable
private fun Steps(steps: List<Pair<String, String>>, change: (List<Pair<String, String>>) -> Unit) {
    steps.forEachIndexed { index, (minutes, percent) ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                NumberField("Minutes", minutes, 3) { change(steps.replaced(index, it to percent)) }
            }
            Column(Modifier.weight(1f)) {
                NumberField("% of FTP", percent, 3) { change(steps.replaced(index, minutes to it)) }
            }
            IconButton({ change(steps.filterIndexed { other, _ -> other != index }) }) {
                BrickIcon(BrickIcons.close, "Remove step ${index + 1}")
            }
        }
    }
    OutlinedButton({ change(steps + ("" to "")) }) { Text("Add a step") }
}

private fun <T> List<T>.replaced(index: Int, value: T) = mapIndexed { other, old -> if (other == index) value else old }

/** The server's limit. */
private const val MAX_NAME = 100
