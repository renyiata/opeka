package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.opeka.core.load.durationText
import app.opeka.mobile.data.MonthReview
import app.opeka.mobile.data.UserStat
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/** A monthly review (REV-6). It only informs, so there is nothing to answer (REV-14). */
@Composable
fun MonthPage(month: MonthReview, log: LogUi) {
    if (month.until == null) {
        OldMonth(month)
        return
    }
    val id = month.id
    if (month.findings.isEmpty()) {
        Dim("Too little history for findings yet. They need normal weeks to compare.")
    } else {
        Plain { month.findings.forEach { Finding(it) } }
    }
    month.timeNote?.let { Dim(it) }
    if (month.metrics.isNotEmpty()) SectionTitle("Performance")
    month.metrics.forEach { MetricCard("$id-${it.name}", it) }
    if (month.training.isNotEmpty()) SectionTitle("Training")
    month.training.forEach { Training(it, log) }
    month.race?.let { race ->
        SectionTitle("Race outlook")
        if (race.text.isNotEmpty()) Plain { race.text.forEach { Text(it) } }
        // The goal is for the whole race, so only the finish time has its line.
        race.metrics.forEach { MetricCard("$id-${it.name}", it, race.goalS.takeIf { _ -> it.points.isNotEmpty() }) }
    }
    if (month.patterns.isNotEmpty()) SectionTitle("Patterns")
    month.patterns.forEach { SectionCard(id, it) }
    if (month.sections.isNotEmpty()) SectionTitle("Body and fueling")
    month.sections.forEach { SectionCard(id, it) }
}

/** A review from before server 0.26, in its old form. */
@Composable
private fun OldMonth(month: MonthReview) {
    month.donePercent?.let { Plain { ReviewFact("Done of the planned time", "$it%") } }
    month.sections.forEach { SectionCard(month.id, it) }
}

@Composable
private fun Plain(content: @Composable () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun Finding(fact: MonthReview.Fact) = Column {
    Dim(fact.name)
    Text(fact.value, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun SectionCard(id: String, section: MonthReview.Section) = Closed("${section.title}-$id", section.title) {
    section.facts.forEach { Finding(it) }
    ReviewNotes(section.notes, REVIEW_DAY)
}

/** One line with the current value. When opened, also the earlier values and the trend. */
@Composable
private fun MetricCard(id: String, metric: MonthReview.Metric, goalS: Long? = null) = Closed(id, metric.name, value = metric.value ?: metric.compared.firstOrNull()?.value) {
    metric.compared.forEach { Finding(it) }
    // One point is no trend (REV-14).
    if (metric.points.size > 1) {
        val first = metric.points.first().day
        val last = metric.points.last().day
        val goal = goalS?.let { Series("Goal", Brick.dim, listOf(first to it.toDouble(), last to it.toDouble()), daily = true) }
        LineChartBody(metric.chart(listOfNotNull(goal)), first, last)
    }
}

private fun MonthReview.Metric.chart(more: List<Series>): LineChart {
    val line = Series("Trend", Brick.brick, points.map { it.day to it.value })
    fun chart(text: (Double) -> String, leastRange: Double, inverted: Boolean = false) = LineChart(name, "", listOf(line) + more, text, leastRange, inverted)
    return when (kind) {
        "watts" -> chart(::whole, 10.0)
        "ratio" -> chart(::twoDecimals, 0.2)
        "pace" -> chart(::paceText, 20.0, inverted = true)
        "percent" -> chart({ "${oneDecimal(it)}%" }, 4.0)
        "time" -> chart(::raceTimeText, 600.0, inverted = true)
        else -> chart(::whole, 4.0)
    }
}

/** For example "5:45". The scale has no room for seconds. */
private fun raceTimeText(seconds: Double) = (seconds / 60).roundToInt().let { "${it / 60}:${"%02d".format(Locale.US, it % 60)}" }

/** The training of one period (REV-11): sessions and time as the server counted them, and the load as in Analytics. */
@Composable
private fun Training(window: MonthReview.Window, log: LogUi) = Closed("training-${window.end}-${window.weeks}", "Last ${window.weeks} weeks") {
    val first = LocalDate.parse(window.first)
    val end = LocalDate.parse(window.end)
    val planned = remember(window, log.plan, log.changes, log.exercises) { log.plannedLoad(first, end) }
    val done = remember(window, log.workouts) {
        log.doneIn(first, end).groupBy { it.sport.kind }.mapValues { (_, same) -> same.mapNotNull { it.stress }.takeIf { it.isNotEmpty() }?.sum() }
    }
    window.text?.let { Text(it) }
    window.sports.forEach { one ->
        val kind = SportKind.entries.find { it.name.equals(one.sport, ignoreCase = true) } ?: return@forEach
        Column {
            Text(kind.text, fontWeight = FontWeight.SemiBold)
            ReviewFact("Sessions", "${one.done} of ${one.planned}")
            ReviewFact("Time", "${durationText(one.doneS)} of ${durationText(one.plannedS)}")
            ReviewFact("Load", "${done[kind]?.roundToInt() ?: "--"} of ${planned[kind]?.roundToInt() ?: "--"}")
        }
    }
    val rest = ChronoUnit.WEEKS.between(first, end)
    if (rest < window.weeks) Dim("Your plan has only $rest weeks so far.")
}

/** The setting for how far back the review compares (REV-10, REV-11). */
@Composable
fun ReviewSection(log: LogUi, save: (UserStat) -> Unit) {
    SectionTitle("Monthly review")
    Text("Compare with")
    for (which in listOf(MonthReview.SHORT, MonthReview.LONG)) {
        val now = log.reviewWeeks(which)
        Choice(which.options.map { it.toString() to "$it weeks" }, now.toString()) { chosen ->
            if (chosen != null) save(UserStat(which.wire, log.today.toString(), chosen.toDouble()))
        }
    }
    Dim("Applies to new reviews. Older ones stay as they are.")
}
