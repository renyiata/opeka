package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.BikeLthr
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.PlannedWorkout
import app.opeka.mobile.data.RideDetail
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.TestValue
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.reachedLimit
import app.opeka.mobile.data.runResult
import app.opeka.mobile.data.swimResult
import app.opeka.mobile.data.testDistances
import app.opeka.mobile.data.testedFtp
import java.time.LocalDate
import kotlin.math.roundToInt

private fun TestValue.toStat(day: LocalDate) = UserStat(stat.wire, day.toString(), value)

private fun LogUi.current(stat: Stat) = history(stat).lastOrNull()?.record

/** For example "Run threshold pace: 10:20 per mi → 9:55 per mi". */
private fun TestValue.changeText(log: LogUi): String {
    val old = log.current(stat)?.shownText()
    return "${stat.title}: ${old?.let { "$it → " }.orEmpty()}${toStat(log.today).shownText()}"
}

/** The form for a run or swim test: its result first, then the usual log (TEST-2, TEST-3). */
@Composable
fun ColumnScope.LogTest(workout: DayWorkout, planned: PlannedWorkout, log: LogUi, openInjury: () -> Unit, save: (LoggedWorkout, List<UserStat>) -> Unit) {
    var one by rememberSaveable(workout.id) { mutableStateOf("") }
    var two by rememberSaveable(workout.id) { mutableStateOf("") }
    var three by rememberSaveable(workout.id) { mutableStateOf("") }
    var four by rememberSaveable(workout.id) { mutableStateOf("") }
    var asking by remember { mutableStateOf<Pair<LoggedWorkout, List<TestValue>>?>(null) }
    fun whole(name: String) = planned.testValues[name]?.roundToInt()

    SectionTitle("Test result")
    val isRun = workout.sport == LoggedSport.RUN
    if (isRun) {
        SideBySide({ NumberField("${Shown.units.roadName.replaceFirstChar { it.uppercase() }} in ${whole("minutes")} min", one, 2, true) { one = it } }) {
            NumberField("HR, last ${whole("hr_minutes")} min", two, 3) { two = it }
        }
    } else {
        Dim(planned.testDistances.getOrElse(0) { "" })
        SideBySide({ NumberField("Minutes", one, 2) { one = it } }) { NumberField("Seconds", two, 2) { two = it } }
        Dim(planned.testDistances.getOrElse(1) { "" })
        SideBySide({ NumberField("Minutes", three, 2) { three = it } }) { NumberField("Seconds", four, 2) { four = it } }
    }
    val first = minutesParsed(one, two).takeIf { !isRun }
    val second = minutesParsed(three, four).takeIf { !isRun }
    val found = if (isRun) planned.runResult(one.toDoubleOrNull()?.let(Shown.units.road::toStored), two.toIntOrNull()) else planned.swimResult(first, second)
    // The exact entries stay in the log, because User stats keeps only the results.
    val note = if (isRun) {
        listOfNotNull(
            one.toDoubleOrNull()?.let { "$one ${Shown.units.road.label} in ${whole("minutes")} min" },
            two.toIntOrNull()?.let { "average HR $two over the last ${whole("hr_minutes")} min" },
        )
    } else {
        listOfNotNull(
            first?.let { "${planned.testDistances.getOrElse(0) { "" }} in ${clock(it)}" },
            second?.let { "${planned.testDistances.getOrElse(1) { "" }} in ${clock(it)}" },
        )
    }
    LogTogether(listOf(workout), log, openInjury) { logs ->
        val notes = listOfNotNull(note.takeIf { it.isNotEmpty() }?.let { "Test: ${it.joinToString(", ")}." }, logs.single().notes)
        val entry = logs.single().copy(notes = notes.joinToString("\n").ifEmpty { null })
        if (found.isEmpty()) save(entry, emptyList()) else asking = entry to found
    }
    asking?.let { (entry, values) ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text("Use the new values?") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                values.forEach { Text(it.changeText(log)) }
                // It follows from the new value for running, unless the user entered their own (P32).
                values.find { it.stat == Stat.RUN_HR }?.takeIf { log.bikeLthr.entered == null }?.let { run ->
                    BikeLthr.estimateFrom(run.value.roundToInt())?.let { Text("${Stat.BIKE_HR.title}: $it bpm (estimated)") }
                }
            } },
            confirmButton = { Button({ asking = null; save(entry, values.map { it.toStat(workout.day) }) }) { Text("Use them") } },
            dismissButton = { TextButton({ asking = null; save(entry, emptyList()) }) { Text(if (values.any { log.current(it.stat) != null }) "Keep the old ones" else "Don't use them") } },
        )
    }
}

private fun clock(seconds: Double) = minutesTyped(seconds).joinToString(":")

/**
 * The FTP from a ramp test. It applies only after a tap on the button (TEST-1). With [ask], a dialog also asks when the
 * page opens.
 */
@Composable
fun FtpResult(ride: RideDetail, log: LogUi, ask: Boolean = false, use: (Int) -> Unit) {
    var answered by rememberSaveable(ride.summary.id) { mutableStateOf(false) }
    val found = ride.testedFtp() ?: return
    val current = log.current(Stat.FTP)
    // A newer FTP replaced it, or it is in use already.
    val day = ride.summary.localDate
    if (current != null && day != null && LocalDate.parse(current.day) > day) return
    val isNew = current?.value != found.value
    // The test ended at its highest target (TEST-8).
    val limit = "You reached the highest target, so your FTP may be higher. Ride the normal ramp test next.".takeIf { ride.reachedLimit }
    if (ask && isNew && !answered) {
        AlertDialog(
            onDismissRequest = { answered = true },
            title = { Text("Use the new FTP?") },
            text = { Text(listOfNotNull(found.changeText(log), limit).joinToString(" ")) },
            confirmButton = { Button({ answered = true; use(found.value.roundToInt()) }) { Text("Use it") } },
            dismissButton = { TextButton({ answered = true }) { Text(if (current != null) "Keep the old one" else "Don't use it") } },
        )
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(10.dp)) {
            SectionTitle("Test result")
            Text(found.changeText(log).takeIf { isNew } ?: "Your FTP is now ${found.toStat(log.today).shownText()}.")
            limit?.let { Dim(it) }
            if (isNew) {
                val watts = found.value.roundToInt()
                Button({ use(watts) }) { Text("Use $watts W") }
            }
        }
    }
}
