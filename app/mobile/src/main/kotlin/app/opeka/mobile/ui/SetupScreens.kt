package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.core.DisplayUnit
import app.opeka.core.load.durationText
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.RaceDistance
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Stat
import java.time.LocalDate
import kotlin.math.roundToLong

/** Actions for the values the plan starts from. */
class SetupActions(
    /** The ID, or blank for a new one. */
    val openRace: (String) -> Unit,
    /** The ID, or the kind of a new one. */
    val openEquipment: (String) -> Unit = {},
    /** The Monday. */
)

private val PRIORITIES = listOf(Race.A to "A race", Race.B to "B race", Race.C to "C race")

@Composable
fun RaceList(log: LogUi, actions: SetupActions) {
    val coming = Race.comingARaces(log.races.map { it.record }, log.today)
    val (over, next) = log.races.sortedBy { it.record.day }.partition { LocalDate.parse(it.record.day) < log.today }
    SectionTitle("Coming races")
    if (coming.isEmpty() && log.racesNeedMe) {
        Warning("Enter the A race of your ${if (over.any { it.record.priority == Race.A }) "next " else ""}season, or what you train for under Training above.")
    }
    if (coming.size > 1) Warning("A season has only one A race. Change or delete the others.")
    Dim("One A race, or none, and as many B and C races as you like. A season with an A race ends on its day.")
    if (coming.size == 1) log.plan?.reach?.let { Dim(it.shownText()) }
    RaceCards(next, actions)
    OutlinedButton({ actions.openRace("") }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Add a race") }
    SectionTitle("Past races")
    Dim("Races with splits make the race estimate more accurate.")
    if (log.lastSplits() != null) Warning("Add your last race with its date.")
    RaceCards(over.asReversed(), actions)
    OutlinedButton({ actions.openRace("") }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Add a past race") }
}

/** The "last race" of User stats, from before races had results. Null once a race has one. */
private fun LogUi.lastSplits(): List<Long?>? = LAST_RACE.map { history(it).lastOrNull()?.record?.value?.roundToLong() }
    .takeIf { last -> last.any { it != null } && races.none { it.record.hasResult } }

private val LAST_RACE = listOf(Stat.LAST_SWIM, Stat.LAST_T1, Stat.LAST_BIKE, Stat.LAST_T2, Stat.LAST_RUN)
private val SPLITS = listOf("Swim", "T1", "Bike", "T2", "Run")

/** How far the plan gets by race day (CAL-23). */
internal fun SeasonPlan.Reach.shownText(): String {
    val name = RaceDistance.of(distance)?.title ?: distance
    val ride = "${durationText(rideMin * MINUTE)} (goal ${durationText(fullRideMin * MINUTE)})"
    val run = "${durationText(runMin * MINUTE)} (goal ${durationText(fullRunMin * MINUTE)})"
    val far = "Longest ride before the race: $ride. Longest run: $run."
    if (!isTooClose) return "Your plan for $name has $weeks weeks. $far"
    return "Race day is close: you have $weeks weeks, and $name needs at least $leastWeeks. The plan doesn't speed up, because that risks an injury. $far"
}

private const val MINUTE = 60L

@Composable
private fun RaceCards(races: List<Saved<Race>>, actions: SetupActions) =
    races.forEach { (id, race) ->
        Card({ actions.openRace(id) }, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text(race.name)
                Dim("${race.priority.uppercase()} race, ${LocalDate.parse(race.day).asShortText()}")
                if (race.notStarted == true) Dim("Did not start")
                if (race.hasResult) Dim(SPLITS.zip(race.splits).mapNotNull { (name, time) -> time?.let { "$name ${clockText(it)}" } }.joinToString(", "))
                if (!race.isWhole) Dim("Distances or climb missing")
            }
        }
    }

/** Blank is unknown. A text that still says what was shown keeps its exact value, because the display is rounded. */
private fun meters(typed: String, before: String, stored: Double?, unit: DisplayUnit): Double? =
    if (typed == before) stored else typed.toDoubleOrNull()?.let(unit::toStored)

@Composable
fun RaceScreen(current: Saved<Race>?, log: LogUi, actions: LogActions, back: () -> Unit) = Page("Race", back) {
    val shown = current?.record
    val swimBefore = shown?.swimM?.let { distanceText(it, LoggedSport.SWIM) }.orEmpty()
    val bikeBefore = shown?.bikeM?.let { distanceText(it, LoggedSport.OUTDOOR_BIKE) }.orEmpty()
    val runBefore = shown?.runM?.let { distanceText(it, LoggedSport.RUN) }.orEmpty()
    val climbBefore = shown?.climbM?.let(::elevationText).orEmpty()
    var name by rememberSaveable { mutableStateOf(shown?.name.orEmpty()) }
    var day by rememberSaveable { mutableStateOf(shown?.day) }
    var priority by rememberSaveable { mutableStateOf(shown?.priority) }
    var swim by rememberSaveable { mutableStateOf(swimBefore) }
    var bike by rememberSaveable { mutableStateOf(bikeBefore) }
    var run by rememberSaveable { mutableStateOf(runBefore) }
    var climb by rememberSaveable { mutableStateOf(climbBefore) }
    // The text the boxes had at first. An old "last race" is filled in for a new one.
    val splitsBefore = (shown?.splits ?: log.lastSplits() ?: SPLITS.map { null }).flatMap { it.typed() }
    var splits by rememberSaveable(stateSaver = TypedSaver) { mutableStateOf(splitsBefore) }
    var skipped by rememberSaveable { mutableStateOf(shown?.notStarted == true) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
    DateField("Date", day) { day = it }
    Choice(PRIORITIES, priority) { priority = it ?: priority }
    CourseFields(swim, bike, run) { newSwim, newBike, newRun ->
        swim = newSwim
        bike = newBike
        run = newRun
    }
    NumberField("Bike climb (${Shown.units.climb.label})", climb, 5) { climb = it }
    Dim("Leave blank what you don't know yet. For a flat bike course, enter a climb of 0.")
    val isOver = day?.let { LocalDate.parse(it) <= log.today } == true
    if (isOver) {
        SectionTitle("Your times")
        Choice(listOf(SKIPPED to "I didn't start"), SKIPPED.takeIf { skipped }) { skipped = it != null }
    }
    if (isOver && !skipped) {
        SPLITS.forEachIndexed { index, name ->
            SplitFields(name, splits.subList(index * BOXES, (index + 1) * BOXES)) { box, new ->
                splits = splits.toMutableList().also { it[index * BOXES + box] = new }
            }
        }
    }
    val times = splits.chunked(BOXES).map { Stat.Type.DURATION.parse(it)?.roundToLong() }
    val wrongTime = isOver && !skipped && splits.chunked(BOXES).zip(times).any { (typed, time) -> time == null && typed.any { it.isNotEmpty() } }
    if (wrongTime) Warning("Minutes and seconds go up to 59, and a time can't be 0.")

    val race = day?.let { date ->
        priority?.let {
            Race(
                name.trim(), date, it,
                meters(swim, swimBefore, shown?.swimM, Shown.units.swim),
                meters(bike, bikeBefore, shown?.bikeM, Shown.units.road),
                meters(run, runBefore, shown?.runM, Shown.units.road),
                meters(climb, climbBefore, shown?.climbM, Shown.units.climb),
            ).let { race ->
                when {
                    !isOver -> race
                    skipped -> race.copy(notStarted = true)
                    else -> race.copy(swimS = times[0], t1S = times[1], bikeS = times[2], t2S = times[3], runS = times[4])
                }
            }
        }
    }?.takeIf { it.name.isNotEmpty() }
    val zero = race != null && listOf(race.swimM, race.bikeM, race.runM).any { it == 0.0 }
    if (zero) Warning("A distance can't be 0.")
    val others = log.races.filter { it.id != current?.id }.map { it.record }
    // An A race in the past ended its own season.
    val second = race != null && Race.comingARaces(listOf(race), log.today).isNotEmpty() && Race.comingARaces(others, log.today).isNotEmpty()
    if (second) Warning("This season already has an A race. Enter the next one once it is over.")
    val advice = race?.takeIf { it.priority == Race.A && !isOver && !zero }?.let { PlanAdvice.of(log, it) }.orEmpty()
    AdviceCard(advice)
    WideButton(if (advice.isEmpty()) "Save" else "Save anyway", enabled = race != null && !zero && !second && !wrongTime) {
        if (current == null) actions.add(checkNotNull(race)) else actions.correct(current.id, checkNotNull(race), current.record)
        back()
    }
    if (current != null) OutlinedButton({ deleting = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Delete") }
    if (deleting && current != null) {
        DeleteDialog("Delete this race?", "It is removed from both devices.", { deleting = false }) {
            deleting = false
            actions.delete(current.id)
            back()
        }
    }
}

/** The course of a race (CAL-19): a distance fills in the boxes, and each can be changed. */
@Composable
internal fun CourseFields(swim: String, bike: String, run: String, change: (swim: String, bike: String, run: String) -> Unit) {
    Dim("Distance. It fills in the usual course, which you can change.")
    val filled = RaceDistance.entries.find { it.texts() == listOf(swim, bike, run) }
    Choice(RaceDistance.entries.map { it.wire to it.title }, filled?.wire) { chosen ->
        chosen?.let(RaceDistance::of)?.texts()?.let { (newSwim, newBike, newRun) -> change(newSwim, newBike, newRun) }
    }
    CourseBoxes(swim, bike, run, change)
}

@Composable
internal fun CourseBoxes(swim: String, bike: String, run: String, change: (swim: String, bike: String, run: String) -> Unit) {
    SideBySide({ NumberField("Swim (${Shown.units.swim.label})", swim, 5) { change(it, bike, run) } }) { NumberField("Bike (${Shown.units.road.label})", bike, 3, true) { change(swim, it, run) } }
    NumberField("Run (${Shown.units.road.label})", run, 3, true) { change(swim, bike, it) }
}

/** In meters. Null unless all three are more than 0. */
internal fun course(swim: String, bike: String, run: String): Triple<Double, Double, Double>? {
    val (inWater, onBike, onFoot) = listOf(
        meters(swim, "", null, Shown.units.swim), meters(bike, "", null, Shown.units.road), meters(run, "", null, Shown.units.road),
    )
    if (inWater == null || onBike == null || onFoot == null || minOf(inWater, onBike, onFoot) <= 0) return null
    return Triple(inWater, onBike, onFoot)
}

/** The texts for the boxes of the swim, ride and run. */
internal fun RaceDistance.texts() =
    listOf(distanceText(swimM, LoggedSport.SWIM), distanceText(bikeM, LoggedSport.OUTDOOR_BIKE), distanceText(runM, LoggedSport.RUN))

private const val SKIPPED = "skipped"

/** Hours, minutes and seconds. */
private const val BOXES = 3

private fun Long?.typed() = this?.let { Stat.Type.DURATION.typed(it.toDouble()) } ?: List(BOXES) { "" }

@Composable
private fun SplitFields(name: String, typed: List<String>, change: (box: Int, String) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    listOf("hr", "min", "sec").forEachIndexed { box, unit ->
        Box(Modifier.weight(1f)) { NumberField("$name $unit", typed[box], 2) { change(box, it) } }
    }
}

/** Asks for the splits of a race, on Home while it is recent (RACE-1). */
@Composable
fun RaceResultCard(race: Race, notStarted: () -> Unit, open: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Text(race.name)
        WideButton("Enter your times", onClick = open)
        OutlinedButton(notStarted, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("I didn't start") }
        if (race.priority == Race.A) Dim("Your plan then continues without the recovery weeks after a race.")
    }
}

/** Asks for the next goal after an A race (P56). */
@Composable
fun NextRaceCard(log: LogUi, openStats: () -> Unit) {
    val isOver = log.races.any { it.record.priority == Race.A && LocalDate.parse(it.record.day) < log.today }
    val nothingComes = Race.comingARaces(log.races.map { it.record }, log.today).isEmpty()
    if (!log.racesNeedMe || !isOver || !nothingComes) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
            SectionTitle("What comes next?")
            Text("Your A race is over. After the recovery, your plan keeps your fitness until you enter the next one, or what you train for.")
            OutlinedButton(openStats, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("User stats") }
        }
    }
}
