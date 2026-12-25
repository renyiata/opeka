package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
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
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.Stat
import java.time.LocalDate
import kotlin.math.roundToLong

/** What the plan starts from. */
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
    if (log.loaded && coming.isEmpty()) {
        Warning("Enter the A race of your ${if (over.any { it.record.priority == Race.A }) "next " else ""}season.")
    }
    if (coming.size > 1) Warning("A season has only one A race. Change or delete the others.")
    Dim("One A race, and as many B and C races as you like. The season ends on the day of the A race.")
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

@Composable
private fun RaceCards(races: List<Saved<Race>>, actions: SetupActions) =
    races.forEach { (id, race) ->
        Card({ actions.openRace(id) }, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text(race.name)
                Dim("${race.priority.uppercase()} race, ${LocalDate.parse(race.day).asShortText()}")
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
    // What the boxes said first. An old "last race" is filled in for a new one.
    val splitsBefore = (shown?.splits ?: log.lastSplits() ?: SPLITS.map { null }).flatMap { it.typed() }
    var splits by rememberSaveable(stateSaver = TypedSaver) { mutableStateOf(splitsBefore) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
    DateField("Date", day) { day = it }
    Choice(PRIORITIES, priority) { priority = it ?: priority }
    SideBySide({ NumberField("Swim (yd)", swim, 5) { swim = it } }) { NumberField("Bike (mi)", bike, 3, true) { bike = it } }
    SideBySide({ NumberField("Run (mi)", run, 3, true) { run = it } }) { NumberField("Bike climb (ft)", climb, 5) { climb = it } }
    Dim("Leave blank what you don't know yet. For a flat bike course, enter a climb of 0.")
    val isOver = day?.let { LocalDate.parse(it) <= log.today } == true
    if (isOver) {
        SectionTitle("Your times")
        SPLITS.forEachIndexed { index, name ->
            SplitFields(name, splits.subList(index * BOXES, (index + 1) * BOXES)) { box, new ->
                splits = splits.toMutableList().also { it[index * BOXES + box] = new }
            }
        }
    }
    val times = splits.chunked(BOXES).map { Stat.Type.DURATION.parse(it)?.roundToLong() }
    val wrongTime = isOver && splits.chunked(BOXES).zip(times).any { (typed, time) -> time == null && typed.any { it.isNotEmpty() } }
    if (wrongTime) Warning("Minutes and seconds go up to 59, and a time can't be 0.")

    val race = day?.let { date ->
        priority?.let {
            Race(
                name.trim(), date, it,
                meters(swim, swimBefore, shown?.swimM, DisplayUnit.YARDS),
                meters(bike, bikeBefore, shown?.bikeM, DisplayUnit.MILES),
                meters(run, runBefore, shown?.runM, DisplayUnit.MILES),
                meters(climb, climbBefore, shown?.climbM, DisplayUnit.FEET),
            ).let { race -> if (isOver) race.copy(swimS = times[0], t1S = times[1], bikeS = times[2], t2S = times[3], runS = times[4]) else race }
        }
    }?.takeIf { it.name.isNotEmpty() }
    val zero = race != null && listOf(race.swimM, race.bikeM, race.runM).any { it == 0.0 }
    if (zero) Warning("A distance can't be 0.")
    val others = log.races.filter { it.id != current?.id }.map { it.record }
    // An A race in the past ended its own season.
    val second = race != null && Race.comingARaces(listOf(race), log.today).isNotEmpty() && Race.comingARaces(others, log.today).isNotEmpty()
    if (second) Warning("This season already has an A race. Enter the next one once it is over.")
    WideButton("Save", enabled = race != null && !zero && !second && !wrongTime) {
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

/** Hours, minutes and seconds. */
private const val BOXES = 3

private fun Long?.typed() = this?.let { Stat.Type.DURATION.typed(it.toDouble()) } ?: List(BOXES) { "" }

@Composable
private fun SplitFields(name: String, typed: List<String>, change: (box: Int, String) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    listOf("hr", "min", "sec").forEachIndexed { box, unit ->
        Box(Modifier.weight(1f)) { NumberField("$name $unit", typed[box], 2) { change(box, it) } }
    }
}

/** RACE-1: on Home while the splits of a race are still fresh. */
@Composable
fun RaceResultCard(race: Race, open: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Text(race.name)
        WideButton("Enter your times", onClick = open)
    }
}
