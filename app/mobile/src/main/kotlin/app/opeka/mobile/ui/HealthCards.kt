package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.core.load.durationText
import app.opeka.mobile.data.InjuryCheck
import app.opeka.mobile.data.InjuryIllness
import app.opeka.mobile.data.InjuryState
import app.opeka.mobile.data.LogRecord
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.easyRide
import app.opeka.mobile.data.easySwim
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val ADVICE = "Consider having it looked at by a professional."

/** What Home asks and says about injuries, illnesses and breaks (PAIN-1 to PAIN-5, P42). */
@Composable
fun HealthCards(log: LogUi, actions: LogActions, openInjury: () -> Unit) {
    val health = log.health
    health.unlogged?.let { kind ->
        HealthCard("You stopped because of an $kind") {
            Text("Hard workouts in that sport stay easy. Log the $kind, so the plan knows when it is over.")
            Button(openInjury) { Text("Log it") }
        }
    }
    health.toCheck.forEach { CheckCard(it, log.today, actions.add) }
    health.illnesses.forEach { (id, illness) ->
        HealthCard("You are ill since ${LocalDate.parse(illness.day).format(MONTH_AND_DAY)}") {
            Text("Hard workouts are easy until you are well.")
            if (illness.fever == true) Warning(FEVER)
            WideButton("I'm well again") { actions.correct(id, illness.copy(endDay = log.today.toString()), illness) }
        }
    }
    health.toClear.forEach { (id, record) ->
        fun answer(changed: InjuryIllness) = actions.correct(id, changed, record)
        HealthCard("Are you cleared to train hard?") {
            Text(
                if (record.kind == "illness") "You were ill with a fever or chest symptoms." else "Your ${record.place()} was at 2/10 or less for a week.",
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ answer(record.copy(clearedOn = log.today.toString())) }) { Text("Yes") }
                OutlinedButton({ answer(record.copy(notClearedOn = log.today.toString())) }) { Text("Not yet") }
            }
        }
    }
    log.breaks.forEach { BreakCard(it) { actions.dismiss(it.key) } }
    log.runOffer?.let { (injury, run) ->
        HealthCard("${injury.record.place().replaceFirstChar { it.uppercase() }} ${injury.latest}/10") {
            Text("${run.name}, ${durationText(run.seconds)}")
            Text("Your injury is too high for a run, or rises with each one. Do another sport instead?")
            val time = durationText(run.seconds)
            log.plan?.easyRide(run)?.let { ride -> WideButton("Easy ride, $time") { actions.add(ride) } }
            log.plan?.easySwim(run)?.let { swim -> WideButton("Easy swim, $time") { actions.add(swim) } }
            OutlinedButton({ actions.dismiss(keepKey(run.id)) }, Modifier.fillMaxWidth()) { Text("Keep the run") }
        }
    }
}

const val FEVER = "Don't train with a fever or chest symptoms."

/** What is remembered when I keep a run that an injury offers to replace. */
fun keepKey(runId: String) = "keep:$runId"

/** For example "left knee". */
fun InjuryIllness.place(): String {
    val where = location?.takeIf { it != "other" } ?: return "injury"
    return listOfNotNull(side?.takeIf { it != "both" }, where).joinToString(" ")
}

@Composable
private fun HealthCard(title: String, content: @Composable ColumnScope.() -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        SectionTitle(title)
        content()
    }
}

/** PAIN-4, PAIN-5 */
@Composable
private fun CheckCard(injury: InjuryState, today: LocalDate, save: (LogRecord) -> Unit) = HealthCard("How is your ${injury.record.place()} today?") {
    var rating by rememberSaveable(injury.id, today) { mutableStateOf(injury.latest) }
    var walking by rememberSaveable(injury.id, today) { mutableStateOf<String?>(null) }
    val since = "Since ${LocalDate.parse(injury.record.day).format(MONTH_AND_DAY)}."
    Dim(listOfNotNull(since, injury.latest?.let { "Last time: $it/10." }).joinToString(" "))
    RatingSlider("Right now", rating, 0..10, { rating = it })
    Text("Does it affect walking?")
    Choice(listOf("no" to "No", "yes" to "Yes"), walking) { walking = it }
    if (walking == "yes" || injury.needsAdvice(today)) Warning(ADVICE)
    WideButton("Save", enabled = rating != null) {
        rating?.let { save(InjuryCheck(injury.id, today.toString(), it, walking?.let { answer -> answer == "yes" })) }
    }
}

/** The way back after a break (P42, STR-9). */
@Composable
private fun BreakCard(one: SeasonPlan.Break, dismiss: () -> Unit) = HealthCard("Back to ${DOING[one.sport] ?: one.sport} after ${one.days} days") {
    Text("Your other sports go on as planned.")
    one.stages.forEach {
        val (first, last) = listOf(it.first, it.last).map { day -> LocalDate.parse(day).format(MONTH_AND_DAY) }
        StageLine("$first to $last", "${it.percent.toInt()}%" + if (it.easy) ", easy" else "")
    }
    one.stages.lastOrNull()?.let { StageLine("From ${LocalDate.parse(it.last).plusDays(1).format(MONTH_AND_DAY)}", "Full") }
    one.lighterPercent?.let { Text("Fewer sets for a week, with ${it.toInt()}% lighter weights. They grow from there.") }
    if (one.slowerPercent > 0) {
        Text(if (one.sport == "bike") "Targets are ${one.slowerPercent.toInt()}% lower. Your FTP stays." else "Paces are ${one.slowerPercent.toInt()}% slower.")
    }
    val (expected, slower) = one.expectedS to one.slowerS
    if (expected != null && slower != null && slower >= 60) Text("Expected race time: ${shortClock(expected)}, ${durationText(slower)} slower than before.")
    OutlinedButton(dismiss) { Text("OK") }
}

@Composable
private fun StageLine(time: String, share: String) = Row(Modifier.fillMaxWidth()) {
    Text(time, Modifier.weight(1f))
    Text(share, style = MaterialTheme.typography.titleMedium)
}

private val DOING = mapOf("swim" to "swimming", "bike" to "cycling", "run" to "running", "strength" to "strength training")

/** As the server names a sport. */
fun LoggedSport.plain() = when (this) {
    LoggedSport.INDOOR_BIKE, LoggedSport.OUTDOOR_BIKE -> "bike"
    else -> name.lowercase()
}

private val MONTH_AND_DAY = DateTimeFormatter.ofPattern("MMMM d")
