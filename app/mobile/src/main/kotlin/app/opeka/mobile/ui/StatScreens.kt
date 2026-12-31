package app.opeka.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.opeka.core.load.durationText
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.Longest
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.Stat.Type
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.WeightPhase
import java.time.LocalDate

internal val TypedSaver = listSaver<List<String>, String>({ it }, { it })

/** Every current value (UI-9). Tapping one changes it or shows its history. */
@Composable
fun StatsScreen(log: LogUi, open: (Stat) -> Unit, openWeight: () -> Unit, openPhase: (String) -> Unit, setup: SetupActions, back: () -> Unit) =
    Page("User stats", back) {
        Dim("Everything is optional. Tap a value to change it or see older ones.")
        // The last race moved to the past races below.
        Stat.Group.entries.filter { it != Stat.Group.LAST_RACE }.forEach { group ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 14.dp)) {
                    Box(Modifier.padding(horizontal = 14.dp)) { SectionTitle(group.title) }
                    if (group == Stat.Group.ABOUT) {
                        ValueRow("Weight", log.weights.lastOrNull()?.record?.let { weightText(it.weight, it.unit) }, openWeight)
                    }
                    Stat.entries.filter { it.group == group }.forEach { stat ->
                        val longest = when (stat) {
                            Stat.LONGEST_SWIM -> Longest.of(log.workouts, log.today, LoggedSport.SWIM)
                            Stat.LONGEST_RUN -> Longest.of(log.workouts, log.today, LoggedSport.RUN)
                            else -> null
                        }
                        // An entered value counts only until a workout is logged.
                        if (longest != null) LongestRow(stat.title, longest, stat.type, log.today) else ValueRow(stat.title, log.valueText(stat)) { open(stat) }
                    }
                    if (group == Stat.Group.FITNESS) {
                        if (log.thresholdHrIsTooHigh) Box(Modifier.padding(horizontal = 14.dp)) { Warning("An LTHR is as high as your max HR. Check both values.") }
                        val ride = Longest.of(log.workouts, log.today, LoggedSport.INDOOR_BIKE, LoggedSport.OUTDOOR_BIKE)
                        if (ride != null) LongestRow("Longest recent ride", ride, Type.ROAD_DISTANCE, log.today, isRide = true) else ValueRow("Longest recent ride", null, null)
                    }
                }
            }
        }
        EquipmentSection(log, setup.openEquipment)
        RaceList(log, setup)
        SectionTitle("Weight phases")
        log.phases.asReversed().forEach { (id, phase) ->
            Card({ openPhase(id) }, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(phase.shownText())
                    Dim(phase.datesText() + if (log.today in phase.first..phase.last) ", now" else "")
                }
            }
        }
        OutlinedButton({ openPhase("") }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Add a phase") }
    }

private fun LogUi.valueText(stat: Stat): String? = when (stat) {
    Stat.MAX_HR -> maxHr.shownText()
    Stat.BIKE_HR -> bikeLthr.shownText()
    Stat.INJURIES, Stat.OPEN_WATER -> logText(stat)
    // What applies without a choice.
    Stat.UNITS -> stat.choices.toMap()[if (Shown.units.metric) Stat.METRIC else Stat.US]
    Stat.POOL -> stat.choices.toMap()[Shown.units.pool]
    else -> history(stat).lastOrNull()?.record?.shownText()
}

/**
 * Whether a threshold heart rate is above the max HR (TEST-7). Not compared with the estimate, which can be too low.
 */
private val LogUi.thresholdHrIsTooHigh: Boolean get() {
    val max = maxHr.measured ?: return false
    return listOf(Stat.BIKE_HR, Stat.RUN_HR).any { stat -> history(stat).lastOrNull()?.record?.value?.let { it >= max } == true }
}

/** The value comes from the logs, so it can't be edited. */
@Composable
private fun LongestRow(title: String, longest: Longest, unit: Type, today: LocalDate, isRide: Boolean = false) {
    val distance = longest.distanceM?.let { "${unit.typed(it).single()} ${(if (unit == Type.SWIM_DISTANCE) Shown.units.swim else Shown.units.road).label}" }
    // Rides go by time, the others by distance.
    val value = if (isRide) listOfNotNull(durationText(longest.seconds), distance).joinToString(", ") else distance ?: durationText(longest.seconds)
    ValueRow(title, value, null)
    longest.daysAgo(today)?.let { Box(Modifier.padding(horizontal = 14.dp)) { Dim("The last one was $it days ago.") } }
}

@Composable
internal fun ValueRow(title: String, value: String?, open: (() -> Unit)?) = Row(
    Modifier.fillMaxWidth().then(if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClick = open)).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    Text(title)
    Text(value ?: "Not entered", Modifier.weight(1f), if (value == null) Brick.dim else Brick.brick, textAlign = TextAlign.End, maxLines = 2)
}

/** A form for a new value, and every earlier value, newest first. */
@Composable
fun StatScreen(stat: Stat, log: LogUi, actions: LogActions, back: () -> Unit) = Page(titleOf(stat), back) {
    if (stat.group == Stat.Group.UNITS) {
        Dim(HELP.getValue(stat))
        val now = if (stat == Stat.POOL) Shown.units.pool else if (Shown.units.metric) Stat.METRIC else Stat.US
        Choice(stat.choices, now) { new -> new?.let { actions.add(UserStat(stat.wire, log.today.toString(), text = it)) } }
        return@Page
    }
    val history = log.history(stat).asReversed()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    if (stat == Stat.FTP) Dim("Applies to new rides. Past and unfinished rides keep the one they started with.")
    if (stat.type == Stat.Type.LIMIT) Dim("The most time you can train in this part of the day. Enter 0 for none.")
    HELP[stat]?.let { Dim(it) }
    if (stat == Stat.GOAL_TIME) Dim("Your target finish time for the A race. It does not make workouts harder.")
    if (stat.group == Stat.Group.TARGETS && stat != Stat.GOAL_TIME) {
        Dim("Your realistic estimate for the day of the A race, not for today: the time for ${stat.raceText()}, not a pace.")
    }
    if (stat == Stat.LEVEL || stat == Stat.TRAINING_FOR || stat.type == Stat.Type.LIMIT) AdviceCard(PlanAdvice.of(log))
    // The form starts over after each new entry.
    StatForm("new-${history.size}", stat, null, log.today, "Save") { actions.add(it) }
    if (history.isNotEmpty()) SectionTitle("History")
    if (history.groupBy { it.record.day }.any { it.value.size > 1 }) Dim("If a day has two entries, the upper one counts.")
    history.forEach { (id, record) ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
                Text(record.shownText())
                Dim("From ${LocalDate.parse(record.day).asShortText()}")
                if (editing == id) {
                    StatForm(id, stat, record, log.today, "Save change") {
                        editing = null
                        actions.correct(id, it, record)
                    }
                    OutlinedButton({ editing = null }) { Text("Cancel") }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ editing = id }) { Text("Edit") }
                        // The last FTP can't be deleted, because planned rides would then go by feel.
                        if (stat != Stat.FTP || history.size > 1) OutlinedButton({ deleting = id }) { Text("Delete") }
                    }
                }
            }
        }
    }
    deleting?.let { id ->
        DeleteDialog("Delete this value?", "It is removed from both devices. The one before it applies again.", { deleting = null }) {
            deleting = null
            actions.delete(id)
        }
    }
}

private const val NEW_PLAN = "A change starts a new plan on the next Monday, from what you trained last."

private val HELP = mapOf(
    Stat.FIRST_WEEK to "Whether you trained about as much last week as the first week of your level. If not, the plan starts with a beginner's first week. It counts only for a plan that starts within a week.",
    Stat.FTP to "If you don't know it, leave it out. Indoor rides then go by feel, and a first test finds it.",
    Stat.RUN_PACE to "Optional. Runs go by time and effort. After two easy runs with a distance, the weekly review offers a pace.",
    Stat.POOL_PACE to "Only used to turn distance into time. Until you enter one, the plan uses your first pool swim with a distance, and before that 3:00 per 100 yd (3:17 per 100 m).",
    Stat.UNITS to "For distances, paces, heights and fluids. What you entered stays the same. A weight keeps the unit it was entered in, and new ones use this one.",
    Stat.POOL to "The pool you usually swim in. For a pool in meters, swims take the same time and are rounded to whole lengths. It changes the plan of the weeks to come.",
    Stat.LEVEL to "Sets the first weeks and how fast the plan builds up. Without a choice, it is Intermediate. $NEW_PLAN",
    Stat.TRAINING_FOR to "Only counts while no A race is coming. For a distance, the plan first builds up the longest workouts, then speed. $NEW_PLAN",
    Stat.WINTER to "Indoor rides: from October to March, or from April to September south of the equator. Rides in the week of a race are always outdoors. Without a choice, outdoor rides are from late March to October.",
)

private fun Stat.raceText() = when (this) {
    Stat.TARGET_SWIM -> "the whole swim"
    Stat.TARGET_BIKE -> "the whole ride"
    Stat.TARGET_RUN -> "the whole run"
    else -> "both transitions together"
}

private fun titleOf(stat: Stat) = when (stat.group) {
    Stat.Group.LAST_RACE, Stat.Group.TARGETS -> "${stat.group.title}: ${stat.title}"
    else -> stat.title
}

@Composable
private fun StatForm(key: String, stat: Stat, shown: UserStat?, today: LocalDate, button: String, save: (UserStat) -> Unit) {
    val type = stat.type
    val unit = shown?.unit ?: Shown.units.weight
    val parts = type.parts(unit)
    // Starts again when the units change, because the boxes change too.
    var typed by rememberSaveable(key, Shown.units.toString(), stateSaver = TypedSaver) { mutableStateOf(shown?.value?.let(type::typed) ?: parts.map { "" }) }
    var text by rememberSaveable(key) { mutableStateOf(shown?.text) }
    // Null means today, also after midnight.
    var day by rememberSaveable(key) { mutableStateOf(shown?.day) }
    val from = day ?: today.toString()

    when (type) {
        Type.DATE -> DateField(stat.title, text) { text = it }
        Type.CHOICE -> Choice(stat.choices, text) { text = it }
        Type.NOTE -> NotesField(stat.title, text) { text = it }
        else -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            parts.forEachIndexed { index, part ->
                Box(Modifier.weight(1f)) {
                    NumberField(part.label, typed[index], part.digits, part.decimals) { new ->
                        typed = typed.mapIndexed { other, old -> if (other == index) new else old }
                    }
                }
            }
        }
    }
    DateField(if (stat == Stat.FTP) "From (the day of the test)" else "From", from) { day = it }
    val inFuture = from > today.toString() || type == Type.DATE && text.orEmpty() > today.toString()
    if (inFuture) Warning("The date is in the future.")
    val value = type.parse(typed, shown?.value)
    val words = text?.trim()?.ifEmpty { null }
    Button(
        { save(UserStat(stat.wire, from, value, unit.takeIf { type == Type.WEIGHT }, words)) },
        enabled = !inFuture && (value != null || words != null),
    ) { Text(button) }
}

private val PHASES = listOf(WeightPhase.GAIN to "Gain", WeightPhase.HOLD to "Hold", WeightPhase.CUT to "Cut")

/** The form for a weight phase (WT-3). */
@Composable
fun PhaseScreen(current: Saved<WeightPhase>?, log: LogUi, actions: LogActions, back: () -> Unit) = Page("Weight phase", back) {
    val shown = current?.record
    val unit = shown?.unit ?: Shown.units.weight
    var kind by rememberSaveable { mutableStateOf(shown?.kind ?: WeightPhase.HOLD) }
    var start by rememberSaveable { mutableStateOf(shown?.day ?: log.today.toString()) }
    var end by rememberSaveable { mutableStateOf(shown?.endDay) }
    var change by rememberSaveable { mutableStateOf(shown?.weeklyChange?.let(::plain).orEmpty()) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    Choice(PHASES, kind) { kind = it ?: kind }
    SideBySide({ DateField("Start date", start) { start = it } }) { DateField("End date", end) { end = it } }
    if (kind != WeightPhase.HOLD) NumberField("Change per week (${unit.label}), optional", change, 2, true) { change = it }
    val weekly = change.toDoubleOrNull()?.takeIf { it > 0 && kind != WeightPhase.HOLD }
    val phase = end?.let { WeightPhase(kind, start, it, weekly, unit.takeIf { weekly != null }) }
    val problem = phase?.problem(log.phases.filter { it.id != current?.id }.map { it.record }, Race.aRaceDays(log.races.map { it.record }))
    problem?.let { Warning(it) }
    WideButton("Save", enabled = phase != null && problem == null) {
        if (current == null) actions.add(checkNotNull(phase)) else actions.correct(current.id, checkNotNull(phase), current.record)
        back()
    }
    if (current != null) OutlinedButton({ deleting = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Delete") }
    if (deleting && current != null) {
        DeleteDialog("Delete this phase?", "It is removed from both devices.", { deleting = false }) {
            deleting = false
            actions.delete(current.id)
            back()
        }
    }
}
