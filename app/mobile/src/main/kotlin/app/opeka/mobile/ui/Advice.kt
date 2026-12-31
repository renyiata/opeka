package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.core.planning.Goal
import app.opeka.core.planning.LevelPath
import app.opeka.core.planning.Library
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.Stat
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** What is likely if the race, the level and the time to train don't fit together (CAL-29). This is only advice. */
object PlanAdvice {
    private val rules by lazy { Library.bundled().rules.rules }

    private val TIMES = mapOf(
        Stat.WEEKDAY_MORNING to (false to "morning"), Stat.WEEKDAY_EVENING to (false to "evening"),
        Stat.WEEKEND_MORNING to (true to "morning"), Stat.WEEKEND_EVENING to (true to "evening"),
    )

    /** Reading the rules takes a moment the first time. */
    fun prepare() {
        rules
    }

    /** [kind] as in [Goal]. [day] is null without a date, and [seconds] while the time to train isn't entered. */
    fun of(level: String?, kind: String, distance: String, today: LocalDate, day: LocalDate? = null, seconds: Map<Stat, Double>? = null): List<String> {
        val goal = Goal(kind, distance, level ?: "intermediate")
        val weeks = day?.let { ChronoUnit.WEEKS.between(today, it).toInt() }
        return LevelPath.advice(rules, goal, weeks, seconds?.takeIf { it.size == TIMES.size }?.entries?.associate { (stat, value) -> TIMES.getValue(stat) to value / 60 })
    }

    /** The distance of a race by its bike course, as in the plan. */
    fun distanceOf(bikeM: Double?): String = LevelPath.distanceOf(rules, bikeM)

    /** The advice for the values entered so far, with [race] if one is being entered. */
    fun of(log: LogUi, race: Race? = Race.comingARaces(log.races.map { it.record }, log.today).minByOrNull { it.day }): List<String> {
        val level = log.history(Stat.LEVEL).lastOrNull()?.record?.text
        val times = TIMES.keys.mapNotNull { stat -> log.history(stat).lastOrNull()?.record?.value?.let { stat to it } }.toMap()
        if (race != null) return of(level, "race", distanceOf(race.bikeM), log.today, LocalDate.parse(race.day), times)
        val wanted = log.history(Stat.TRAINING_FOR).lastOrNull()?.record?.text ?: return emptyList()
        return if (wanted == "none") of(level, "none", "half", log.today, seconds = times) else of(level, "distance", wanted, log.today, seconds = times)
    }
}

/** Shows nothing if there is no advice. */
@Composable
fun AdviceCard(advice: List<String>) {
    if (advice.isEmpty()) return
    Card(Modifier.widthIn(max = 620.dp).fillMaxWidth(), RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(18.dp), Arrangement.spacedBy(10.dp)) {
            SectionTitle("Good to know")
            advice.forEach { Text(it) }
            Dim("You can continue anyway. The plan stays careful and never takes more than your available time.")
        }
    }
}
