package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.opeka.core.load.durationText
import app.opeka.mobile.data.RaceEstimate
import app.opeka.mobile.data.Stat
import kotlin.math.roundToLong

private val SPORTS = listOf("swim" to "Swim", "bike" to "Bike", "run" to "Run")

/** The race estimate in Analytics (TIME-1, TIME-2, GOAL-4, GOAL-9, PROG-3). */
@Composable
fun EstimateCard(estimate: RaceEstimate, log: LogUi) = ChartCard("Race estimate", listOfNotNull(estimate.race, "with today's fitness").joinToString(", ")) {
    val goal = log.history(Stat.GOAL_TIME).lastOrNull()?.record?.value?.roundToLong()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (estimate.parts.isNotEmpty()) Line("", "Expected", "Poor day")
        SPORTS.forEach { (sport, name) -> estimate.parts[sport]?.let { Line(name, shortClock(it.expectedS), shortClock(it.poorS)) } }
        estimate.transitionsS?.takeIf { estimate.parts.isNotEmpty() }?.let { Line("Transitions", shortClock(it), shortClock(it)) }
        estimate.total?.let { Line("Total", shortClock(it.expectedS), shortClock(it.poorS), FontWeight.Bold) }
        goal?.let { Line("Goal", shortClock(it), "") }
    }
    if (estimate.missing.isNotEmpty()) Text("Still to enter: ${estimate.missing.joinToString(", ")}.")
    // The sport in which training helps most (TIME-3).
    val best = estimate.ranking.firstOrNull()?.sport?.let { mapOf("swim" to "Swimming", "bike" to "Cycling", "run" to "Running")[it] }
    val total = estimate.total
    if (goal != null && total != null && total.expectedS > goal) Text("The expected time is ${durationText(total.expectedS - goal)} slower than your goal.")
    if (best != null) Text("$best saves the most race time per training hour.")
    if (estimate.parts.values.any { it.races > 0 }) Dim("Corrected by your past races.")
    estimate.check.forEach { Warning("Check your ${it.sport} time in ${it.race}: it differs greatly from the expected time.") }
}

@Composable
private fun Line(name: String, expected: String, poor: String, weight: FontWeight? = null) = Row(Modifier.fillMaxWidth()) {
    listOf(name, expected, poor).forEach { Text(it, Modifier.weight(1f), fontWeight = weight) }
}

/** Rounded to the minute, for example "3:36". */
fun shortClock(seconds: Long): String {
    val minutes = (seconds / 60.0).roundToLong()
    return "%d:%02d".format(minutes / 60, minutes % 60)
}
