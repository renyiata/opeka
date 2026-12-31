package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.opeka.core.strength.WeightUnit
import app.opeka.mobile.data.BodyWeight
import app.opeka.mobile.data.LogRecord
import app.opeka.mobile.data.SleepScore
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.TrainingReadiness
import app.opeka.mobile.data.UserStat
import java.time.DayOfWeek
import java.time.LocalDate

/** The values the user reads off on waking, before breakfast or any workout: once a day, and the waist once a week. */
enum class Reading(val title: String, val digits: Int, val decimals: Boolean) {
    WEIGHT("Weight", 3, true),
    SLEEP("Sleep score", 3, false),
    READINESS("Training Readiness", 3, false),
    WAIST("Waist", 3, true),
    ;

    fun of(log: LogUi): List<Saved<LogRecord>> = when (this) {
        WEIGHT -> log.weights
        SLEEP -> log.sleep
        READINESS -> log.readiness
        WAIST -> log.history(Stat.WAIST)
    }

    /** The waist is due only on Mondays (WT-9). */
    fun isDue(day: LocalDate) = this != WAIST || day.dayOfWeek == DayOfWeek.MONDAY

    fun label(unit: WeightUnit = Shown.units.weight) = when (this) {
        WEIGHT -> "Weight (${unit.label})"
        WAIST -> "Waist (${if (Shown.units.metric) "cm" else "in"}), optional"
        else -> "$title (0-100)"
    }

    /** Null if it can't be right. */
    fun parse(typed: String, day: LocalDate): LogRecord? = when (this) {
        WEIGHT -> typed.toDoubleOrNull()?.takeIf { it > 0 }?.let { BodyWeight(day.toString(), it, Shown.units.weight) }
        SLEEP -> typed.toIntOrNull()?.takeIf { it in SleepScore.RANGE }?.let { SleepScore(day.toString(), it) }
        READINESS -> typed.toIntOrNull()?.takeIf { it in TrainingReadiness.RANGE }?.let { TrainingReadiness(day.toString(), it) }
        WAIST -> Stat.WAIST.type.parse(listOf(typed))?.let { UserStat(Stat.WAIST.wire, day.toString(), it) }
    }
}

private fun LogRecord.readingText() = when (this) {
    is BodyWeight -> weightText(weight, unit)
    is SleepScore -> "$score"
    is TrainingReadiness -> "$score"
    is UserStat -> shownText()
    else -> error("Not a reading")
}

private const val MORNING_ASKS = "Each morning, Opeka can ask for your weight, sleep score and Training Readiness, and on Mondays your waist."

const val MORNING_WHY = "Your weight improves the estimate of your race times, and all of them help the weekly review. None of them is required."

/**
 * Asks which values to enter in the morning (WT-1). Only for a new user, so nobody finds empty boxes without knowing
 * what they are for.
 */
@Composable
fun MorningChoiceCard(choose: (off: Set<Reading>) -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        SectionTitle("Morning Stats")
        Text("$MORNING_ASKS $MORNING_WHY")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ choose(emptySet()) }) { Text("Yes, track these") }
            OutlinedButton({ choose(Reading.entries.toSet()) }) { Text("Not now") }
        }
        Dim("You can turn each one on or off in Settings.")
    }
}

/** The same choice in Settings (WT-1). */
@Composable
fun MorningSection(off: Set<Reading>, choose: (off: Set<Reading>) -> Unit) {
    SectionTitle("Morning Stats")
    Dim("What Opeka asks for in the morning, on Home. $MORNING_WHY")
    Reading.entries.forEach { reading -> SwitchRow(reading.title, reading !in off) { choose(if (it) off - reading else off + reading) } }
}

/**
 * The morning values on Home (WT-1, SLEEP-1, SLEEP-3). Each field disappears once it is saved for today, and the card
 * with the last one.
 */
@Composable
fun BodyCard(log: LogUi, save: (LogRecord) -> Unit) {
    val open = Reading.entries.filter { reading -> reading !in log.morningOff && reading.isDue(log.today) && reading.of(log).none { it.record.day == log.today.toString() } }
    if (open.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
            Dim("Morning Stats")
            open.forEach { reading ->
                // Each field has its own key, or its text is lost when the one above it disappears.
                key(reading) { ReadingRow(reading, log.today, save) }
            }
        }
    }
}

@Composable
private fun ReadingRow(reading: Reading, today: LocalDate, save: (LogRecord) -> Unit) {
    // The key has the day, so that nothing typed yesterday is left.
    var typed by rememberSaveable(reading.name, today.toString()) { mutableStateOf("") }
    val record = reading.parse(typed, today)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { NumberField(reading.label(), typed, reading.digits, reading.decimals) { typed = it } }
        // A screen reader still says which one.
        val name = "Save ${reading.title.lowercase()}"
        Button({ save(checkNotNull(record)) }, Modifier.semantics { contentDescription = name }, enabled = record != null) { Text("Save") }
    }
    if (reading == Reading.WAIST) Dim("Relaxed, at the navel.")
}

/** Every reading, newest first, to correct or delete. */
@Composable
fun ReadingsScreen(reading: Reading, log: LogUi, actions: LogActions, back: () -> Unit) = Page(reading.title, back) {
    val readings = reading.of(log).asReversed()
    if (readings.isEmpty()) Text("Nothing saved yet.")
    if (readings.groupBy { it.record.day }.any { it.value.size > 1 }) Dim("If a day has two entries, the upper one counts.")
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    readings.forEach { (id, record) ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
                Text("${LocalDate.parse(record.day).asLongText()}: ${record.readingText()}")
                if (editing == id) {
                    var typed by rememberSaveable(id) { mutableStateOf("") }
                    val unit = (record as? BodyWeight)?.unit ?: Shown.units.weight
                    val new = reading.parse(typed, LocalDate.parse(record.day)).let { if (it is BodyWeight) it.copy(unit = unit) else it }
                    NumberField(reading.label(unit), typed, reading.digits, reading.decimals) { typed = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ editing = null; actions.correct(id, checkNotNull(new), record) }, enabled = new != null) { Text("Save") }
                        OutlinedButton({ editing = null }) { Text("Cancel") }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ editing = id }) { Text("Edit") }
                        OutlinedButton({ deleting = id }) { Text("Delete") }
                    }
                }
            }
        }
    }
    deleting?.let { id ->
        DeleteDialog("Delete this entry?", "It is removed from both devices and all charts.", { deleting = null }) {
            deleting = null
            actions.delete(id)
        }
    }
}
