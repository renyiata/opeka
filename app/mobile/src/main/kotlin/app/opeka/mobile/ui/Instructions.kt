package app.opeka.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.core.load.EffortBlock
import app.opeka.core.load.durationText
import app.opeka.core.workout.ByFeel
import app.opeka.core.workout.FirstTest
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.DrillGuide
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.PlannedWorkout
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.isRampTest
import app.opeka.mobile.data.needsCleanBike
import kotlin.math.roundToInt

/** The instructions, step by step (UI-7). An indoor ride is in watts, from the current FTP. */
@Composable
fun Steps(workout: DayWorkout, ftpWatts: Int?, log: LogUi) {
    val lines = when {
        workout.exercises.isNotEmpty() -> workout.exercises.map { "${it.name}, ${it.targetText()}" }
        // The ramp of a test has too many steps to list.
        workout.sport == LoggedSport.INDOOR_BIKE && workout.workout != null && !workout.isRampTest ->
            ftpWatts?.let(workout.workout::instructions) ?: byFeelText(workout.seconds)
        workout.workout?.referenceWatts != null -> FirstTest.entries.filter { it.referenceWatts == workout.workout.referenceWatts }.map { it.shownText() }
        workout.isRampTest && ftpWatts == null -> emptyList()
        else -> workout.content?.lines.orEmpty()
    }
    // After a break, every pace is slower (P42).
    val slower = 1 + (workout.content?.slowerPercent ?: 0.0) / 100
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        workout.planned?.note?.let { Text(it) }
        lines.forEachIndexed { index, line -> Text("${index + 1}. $line") }
        val threshold = log.history(Stat.RUN_THRESHOLD).lastOrNull()?.record?.value
        if (threshold != null) {
            workout.content?.paces.orEmpty().forEach { Dim(it.text(threshold * slower)) }
        } else if (workout.content?.easyPace == true) {
            log.history(Stat.RUN_PACE).lastOrNull()?.let { Dim("Your easy pace is ${it.record.slower(slower).shownText()}.") }
        }
        if (workout.sport == LoggedSport.SWIM && !workout.isOpenWater) {
            log.history(Stat.POOL_PACE).lastOrNull()?.let { Dim("Your easy pace is ${it.record.shownText()}.") }
            log.raceSwimPace?.let { Dim("Race target pace: ${it.shownText()}. Only for reference: swim by RPE.") }
        }
        log.bikeLthr.let { it.entered ?: it.estimate }?.let { hr ->
            workout.content?.heartRates.orEmpty().forEach { Dim(it.text(hr.toDouble())) }
        }
        // Explains why the list is empty.
        if (workout.content?.ride != null && workout.workout == null && !workout.isDone) Warning("Opeka can't read the steps of this ride. Update the app or the server.")
        if (slower > 1) Dim("Paces are ${workout.content?.slowerPercent?.roundToInt()}% slower after your break.")
        workout.content?.fewerSets?.let { Dim(if (it == 1) "One set less of each exercise this week." else "$it sets less of each exercise this week.") }
        if (workout.content?.halfSets == true) Dim("Half the sets this week, at the same weight.")
        if (workout.content?.strength?.isNotEmpty() == true && workout.exercises.isEmpty()) {
            Dim("Add your exercises in Settings to see them here.")
        }
    }
}

/** The instructions for a ride without an FTP (RIDE-12). */
private fun byFeelText(seconds: Long) = listOf(
    "Ride ${durationText(seconds)} by feel, because there is no FTP yet.",
    "The trainer starts at ${ByFeel.START_WATTS} W. Tap + or − to change it by ${ByFeel.STEP_WATTS} W, up to ${ByFeel.MOST_WATTS} W, until it feels like the expected effort above.",
)

private fun UserStat.slower(factor: Double) = if (factor == 1.0) this else copy(value = value?.times(factor))

/** For example "Easy: 11:18-12:54 per mi" (P1). */
fun PlannedWorkout.Pace.text(thresholdPaceS: Double): String {
    fun pace(percent: Double) = Stat.Type.RUN_PACE.typed(thresholdPaceS * percent / 100).joinToString(":")
    val range = slow?.let { "${pace(fast)}-${pace(it)}" } ?: "slower than ${pace(fast)}"
    return "${effort.replaceFirstChar { it.uppercase() }}: $range per ${Shown.units.road.label}"
}

/** For example "Easy: 130-142 bpm" (P29). */
fun PlannedWorkout.HeartRate.text(thresholdHr: Double): String {
    val (from, to) = listOf(low, high).map { (thresholdHr * it / 100).roundToInt() }
    return "${effort.replaceFirstChar { it.uppercase() }}: $from-$to bpm"
}

/** How to do each drill of this workout (CAL-10). */
@Composable
fun Drills(workout: DayWorkout, log: LogUi) {
    val drills = workout.content?.drills.orEmpty().distinct().mapNotNull { log.plan?.drills?.get(it) }
    if (drills.isEmpty()) return
    SectionTitle("Drills")
    drills.forEach { DrillCard(it) }
    val rules = log.plan?.drillRules?.get(workout.sport.name.lowercase()).orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { rules.forEach { Dim("• $it") } }
}

@Composable
private fun DrillCard(drill: DrillGuide) {
    var open by rememberSaveable(drill.name) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide the details" else "Show how") { open = !open }
                .heightIn(min = 48.dp).padding(14.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            Text(drill.name, style = MaterialTheme.typography.titleMedium)
            Dim((listOf(drill.amount) + drill.equipment).joinToString(" · "))
            if (!open) return@Column
            Text(drill.why)
            Points("How", drill.how.mapIndexed { index, it -> "${index + 1}. $it" })
            Points("How it should feel", drill.feel.map { "• $it" })
            Points("Common mistakes", drill.mistakes.map { "• ${it.wrong}: ${it.fix.replaceFirstChar(Char::lowercase)}" })
            drill.readyWhen?.let { Points("Ready to move on when", listOf(it)) }
        }
    }
}

@Composable
private fun Points(title: String, lines: List<String>) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    lines.forEach { Text(it) }
}

/** Shown when the bike has to be cleaned before it goes back on the trainer (BIKE-2). */
@Composable
fun CleanBikeReminder(ride: DayWorkout, log: LogUi) {
    if (log.workouts.needsCleanBike(ride)) Text("Clean the bike before it goes back on the trainer.")
}

@Composable
fun FuelReminder() = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(6.dp)) {
        SectionTitle("Over 90 minutes")
        Text("Bring carbohydrates, fluids and electrolytes, and practice your race nutrition.")
    }
}

@Composable
fun ExpectedEffort(blocks: List<EffortBlock>) {
    if (blocks.isEmpty()) return
    EffortGraph(blocks, Modifier.height(if (LocalIsTablet.current) 170.dp else 150.dp), axes = true)
}
