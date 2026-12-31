package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.opeka.core.load.Difficulty
import app.opeka.core.load.RpeCheck
import app.opeka.core.ride.EndReason
import app.opeka.mobile.data.BikeLthr
import app.opeka.mobile.data.Equipment
import app.opeka.mobile.data.Exercise
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.MaxHr
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.RideRow
import app.opeka.mobile.data.needsFuel

const val LOG_INJURY = "Log Injury, Illness or Travel"

private val InputSaver = mapSaver<LogInput>(
    save = { input -> input.mapKeys { it.key.name } },
    restore = { saved -> saved.entries.associate { (name, value) -> Field.valueOf(name) to value as String } },
)

/** The workout that a form is for. */
class LogForm(
    /** Changes when the form is for something else, and then it starts over. */
    val key: String,
    val sport: LoggedSport,
    /** Recorded by the trainer, so its duration is known, and whether it was finished. */
    val recorded: Boolean,
    val initial: LogInput,
    /** For a recorded ride. A form for the others goes by what is entered. */
    val seconds: Long = 0,
    val cutShort: Boolean = false,
    /** The exercises that can be a substitute. Only set for strength. */
    val exercises: List<Saved<Exercise>> = emptyList(),
    /** Null if there is nothing to compare a rating with. */
    val check: (Int) -> RpeCheck? = { null },
    /** Asks about fuel however short this part is (FUEL-1). */
    val isLong: Boolean = false,
    /** Above its fields, if there is more than one form. */
    val title: String? = null,
    /** Whether to ask for the highest heart rate (LOG-10). */
    val asksMaxHr: Boolean = false,
    val isRampTest: Boolean = false,
    /** The swim is always in open water, so the form doesn't ask where. */
    val openWater: Boolean = false,
    /** The rating was entered on the ride-only tablet, so the questions about it still have to be asked (SYS-21). */
    val asksAnyway: Boolean = false,
    /** Shoes and other equipment (GEAR-2, GEAR-3). */
    val equipment: List<Saved<Equipment>> = emptyList(),
    /** The plan for the workout (LOG-6). Null if there is none. Then nothing asks whether it was finished. */
    val planned: Planned? = null,
) {
    /** Compared by distance if it was planned by one, or else by time. */
    class Planned(val seconds: Long, val meters: Double? = null)

    /** Whether it was more than 10% less than planned (LOG-6). Null if there is nothing to compare. */
    fun isCutShort(input: LogInput): Boolean? {
        if (recorded || planned == null) return null
        val meters = input[Field.DISTANCE]?.toDoubleOrNull()?.let { distanceUnit(sport).toStored(it) }
        if (planned.meters != null && meters != null) return meters < planned.meters * FINISHED_FROM
        return input.enteredSeconds()?.let { it < planned.seconds * FINISHED_FROM }
    }

    private companion object {
        const val FINISHED_FROM = 0.9
    }
}

/** Offers a higher max HR when a log is saved (TEST-6). */
class MaxHrOffer(val now: MaxHr, val use: (Int) -> Unit)

/** Every page with a log form needs it, so it isn't passed through all of them. */
val LocalMaxHrOffer = staticCompositionLocalOf<MaxHrOffer?> { null }

@Composable
fun ColumnScope.LogFields(form: LogForm, openInjury: (() -> Unit)?, ready: Boolean = true, save: (LogInput) -> Unit) =
    LogFields(listOf(form), openInjury, ready) { save(it.single()) }

/** Every answer can be left out, except the duration, and what the page itself asks for until it is [ready]. One Save for all [forms], at the end of the page (UI-7). */
@Composable
fun ColumnScope.LogFields(forms: List<LogForm>, openInjury: (() -> Unit)?, ready: Boolean = true, save: (List<LogInput>) -> Unit) {
    val inputs = forms.map { form ->
        key(form.key) { rememberSaveable(form.key, stateSaver = InputSaver) { mutableStateOf(form.initial) } }
    }
    val keys = forms.joinToString { it.key }
    // Which form has an unusual rating to ask about.
    var asking by rememberSaveable(keys) { mutableStateOf<Int?>(null) }
    var newMax by rememberSaveable(keys) { mutableStateOf<Int?>(null) }
    // The form of a workout that wasn't finished, to ask for the reason (LOG-6).
    var stopped by rememberSaveable(keys) { mutableStateOf<Int?>(null) }
    val maxHr = LocalMaxHrOffer.current

    /** The highest heart rate just entered, if it is above the current max HR. */
    fun offered(): Int? = maxHr?.let { offer ->
        forms.indices.mapNotNull { index ->
            val input = inputs[index].value
            val isNew = input[Field.MAX_HR] != forms[index].initial[Field.MAX_HR]
            input.positive(Field.MAX_HR)?.takeIf { isNew && offer.now.isBeatenBy(it, forms[index].isRampTest) }
        }.maxOrNull()
    }

    /** Finds out from the entries whether it was finished. A new reason is asked for once. */
    fun settle(first: Int) {
        (first..forms.lastIndex).forEach { index ->
            val input = inputs[index].value
            val short = forms[index].isCutShort(input) ?: return@forEach
            if (!short) {
                inputs[index].value = input.with(Field.STATUS, RideRow.COMPLETED).with(Field.END_REASON, null)
            } else {
                inputs[index].value = input.with(Field.STATUS, RideRow.PARTIAL)
                if (Field.END_REASON !in input) {
                    stopped = index
                    return
                }
            }
        }
        stopped = null
    }

    fun saveFrom(first: Int) {
        asking = (first..forms.lastIndex).firstOrNull { forms[it].unusual(inputs[it].value) != null }
        if (asking != null) return
        newMax = offered()
        if (newMax == null) save(inputs.map { it.value })
    }

    forms.forEachIndexed { index, form ->
        key(form.key) {
            form.title?.let { SectionTitle(it) }
            OneForm(form, inputs[index].value, openInjury.takeIf { index == forms.lastIndex }) { inputs[index].value = it }
        }
    }
    WideButton("Save", enabled = ready && forms.indices.all { forms[it].recorded || inputs[it].value.enteredSeconds() != null }) {
        settle(0)
        if (stopped == null) saveFrom(0)
    }
    stopped?.let { index ->
        StoppedDialog(forms[index].title, { stopped = null }) { reason ->
            inputs[index].value = inputs[index].value.with(Field.END_REASON, reason)
            stopped = null
            settle(index + 1)
            if (stopped == null) saveFrom(0)
        }
    }
    asking?.let { index ->
        val input = inputs[index].value
        Question(forms[index].unusual(input), input[Field.RPE], { asking = null }) { field, value ->
            inputs[index].value = input.with(field, value)
            saveFrom(index + 1)
        }
    }
    newMax?.let { hr ->
        fun answer(use: Boolean) {
            newMax = null
            if (use) maxHr?.use?.invoke(hr)
            save(inputs.map { it.value })
        }
        val old = maxHr?.now?.shownText()
        AlertDialog(
            onDismissRequest = { newMax = null },
            title = { Text("Use the new max HR?") },
            text = { Text("${old?.let { "$it → " }.orEmpty()}$hr bpm") },
            confirmButton = { Button({ answer(true) }) { Text("Use it") } },
            dismissButton = { TextButton({ answer(false) }) { Text(if (old != null) "Keep the old one" else "Don't use it") } },
        )
    }
}

/** For example "185 bpm" or "180 bpm (estimated)". */
fun MaxHr.shownText(): String? = bpmText(measured, estimate)

fun BikeLthr.shownText(): String? = bpmText(entered, estimate)

private fun bpmText(value: Int?, estimate: Int?) = value?.let { "$it bpm" } ?: estimate?.let { "$it bpm (estimated)" }

/** Also after a workout that turned out hard, and never without what was entered. */
private fun LogForm.showsMaxHr(input: LogInput): Boolean {
    val feltHard = input.positive(Field.RPE)?.let { Difficulty.of(it.toDouble()) } == Difficulty.HARD
    return sport != LoggedSport.STRENGTH && (asksMaxHr || feltHard || Field.MAX_HR in input)
}

/**
 * The question about an unusual rating (LOG-7, LOG-8). Null if the rating is usual, was asked about already, or hasn't
 * changed.
 */
private fun LogForm.unusual(input: LogInput): RpeCheck? {
    val asked = Field.RPE_REASON in input || Field.RPE_CONFIRMED in input
    val rpe = input[Field.RPE]?.toIntOrNull()?.takeIf { !asked && (asksAnyway || input[Field.RPE] != initial[Field.RPE]) }
    return rpe?.let(check)?.takeIf { it != RpeCheck.USUAL }
}

@Composable
private fun OneForm(form: LogForm, input: LogInput, openInjury: (() -> Unit)?, update: (LogInput) -> Unit) {
    val change = { field: Field, value: String? -> update(input.with(field, value)) }
    val sport = form.sport

    TwoColumns(
        {
            if (sport == LoggedSport.STRENGTH) {
                StrengthFields(input.exerciseInputs(), form.exercises) { changed ->
                    change(Field.SETS, changed.takeIf { it.isNotEmpty() }?.asText())
                }
            }
            if (!form.recorded) {
                SideBySide({ NumberField("Hours", input[Field.HOURS], 2) { update(input.withTime(Field.HOURS, it)) } }) {
                    NumberField("Minutes", input[Field.MINUTES], 3) { update(input.withTime(Field.MINUTES, it)) }
                }
            }
            if (sport != LoggedSport.STRENGTH) {
                SideBySide({ NumberField("Average HR (bpm)", input[Field.HR], 3) { change(Field.HR, it) } }) {
                    if (!form.recorded) {
                        NumberField("Distance (${distanceUnit(sport).label})", input[Field.DISTANCE], 5, true) { change(Field.DISTANCE, it) }
                    }
                }
            }
            Worn(form, input, change)
            if (form.showsMaxHr(input)) SideBySide({ NumberField("Highest HR (bpm)", input[Field.MAX_HR], 3) { change(Field.MAX_HR, it) } }) {}
            if (sport == LoggedSport.RUN || sport == LoggedSport.OUTDOOR_BIKE) {
                SideBySide({ NumberField("Elevation (${Shown.units.climb.label})", input[Field.ELEVATION], 5) { change(Field.ELEVATION, it) } }) {}
                SectionTitle("Heat")
                Choice(listOf("cool" to "Cool", "warm" to "Warm", "hot" to "Hot"), input[Field.HEAT]) { change(Field.HEAT, it) }
            }
            if (sport == LoggedSport.SWIM && !form.openWater) {
                Choice(listOf("pool" to "Pool", "open_water" to "Open water"), input[Field.WATER]) { change(Field.WATER, it) }
            }
            if (form.isLong || needsFuel(sport, if (form.recorded) form.seconds else input.enteredSeconds() ?: 0)) Fuel(input, change)
        },
        {
            RatingSlider(
                "How hard was the session?",
                input[Field.RPE]?.toIntOrNull(),
                RideAnswers.RPE_RANGE,
                onChange = { update(input.withRpe(it)) },
                color = ::effortColor,
            )
            if (form.cutShort) {
                SectionTitle("Why did you stop early?")
                Choice(EndReason.entries.map { it.name.lowercase() to it.text() }, input[Field.END_REASON]) { change(Field.END_REASON, it) }
            }
            if (openInjury != null) OutlinedButton(openInjury, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(LOG_INJURY) }
        },
    )
}

/** The shoes of a run (GEAR-2). */
@Composable
private fun Worn(form: LogForm, input: LogInput, change: (Field, String?) -> Unit) {
    val shoes = form.equipment.filter { it.record.kind == Equipment.SHOE }
    if (form.sport == LoggedSport.RUN && shoes.isNotEmpty()) {
        SectionTitle("Shoes")
        Choice(shoes.map { it.id to it.record.name }, input[Field.SHOE]) { change(Field.SHOE, it) }
    }
}

@Composable
private fun Question(check: RpeCheck?, rpe: String?, back: () -> Unit, answer: (Field, String?) -> Unit) = when (check) {
    RpeCheck.FAR_HARDER -> ReasonDialog(back) { answer(Field.RPE_REASON, it) }
    RpeCheck.FAR_EASIER -> AlertDialog(
        onDismissRequest = back,
        title = { Text("Did this really feel like $rpe/10?") },
        confirmButton = { Button({ answer(Field.RPE_CONFIRMED, "true") }) { Text("Yes") } },
        dismissButton = { TextButton(back) { Text("Change the rating") } },
    )
    else -> Unit
}

/** Asks why the workout was cut short (LOG-6). [answer] gets null if the question is skipped. */
@Composable
private fun StoppedDialog(part: String?, back: () -> Unit, answer: (String?) -> Unit) {
    var reason by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = back,
        title = { Text("${part?.let { "$it: that" } ?: "That"} is less than planned. Why did you stop early?") },
        text = { Choice(EndReason.entries.map { it.name.lowercase() to it.text() }, reason) { reason = it } },
        confirmButton = { Button({ answer(reason) }, enabled = reason != null) { Text("Save reason") } },
        dismissButton = {
            TextButton(back) { Text("Change the entry") }
            TextButton({ answer(null) }) { Text("Skip") }
        },
    )
}

/** Asks why it felt much harder (LOG-7). [answer] gets null if the question is skipped. */
@Composable
private fun ReasonDialog(back: () -> Unit, answer: (String?) -> Unit) {
    var reason by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = back,
        title = { Text("This felt much harder than expected. What was the main reason?") },
        text = {
            Choice(
                listOf(
                    "injury" to "Injury", "illness" to "Illness", "weather" to "Weather", "stress" to "Stress",
                    "difficulty" to "Difficulty", "other" to "Other",
                ),
                reason,
            ) { reason = it }
        },
        confirmButton = { Button({ answer(reason) }, enabled = reason != null) { Text("Save reason") } },
        dismissButton = {
            TextButton(back) { Text("Change the rating") }
            TextButton({ answer(null) }) { Text("Skip") }
        },
    )
}

/** Carbs and fluid (FUEL-1). */
@Composable
private fun Fuel(input: LogInput, change: (Field, String?) -> Unit) {
    SectionTitle("Fuel")
    SideBySide({ NumberField("Carbs (g)", input[Field.CARBS], 4) { change(Field.CARBS, it) } }) {
        NumberField("Fluids (${Shown.units.fluids.label})", input[Field.FLUIDS], 4) { change(Field.FLUIDS, it) }
    }
    SideBySide({ NumberField("Sodium (mg)", input[Field.SODIUM], 5) { change(Field.SODIUM, it) } }) {}
    NotesField("Fuel notes", input[Field.FUEL_NOTES]) { change(Field.FUEL_NOTES, it) }
}

/** Two fields of the same width. */
@Composable
fun SideBySide(first: @Composable () -> Unit, second: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Box(Modifier.weight(1f)) { first() }
    Box(Modifier.weight(1f)) { second() }
}

@Composable
fun NumberField(label: String, value: String?, digits: Int, decimals: Boolean = false, change: (String) -> Unit) = OutlinedTextField(
    value = value.orEmpty(),
    onValueChange = { change(numberTyped(it, digits, decimals)) },
    modifier = Modifier.fillMaxWidth(),
    label = { Text(label, maxLines = 1) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number),
)

@Composable
fun NotesField(label: String, value: String?, change: (String) -> Unit) =
    OutlinedTextField(value.orEmpty(), change, Modifier.fillMaxWidth(), label = { Text(label) }, minLines = 2)

/** One of several, or none: tapping the chosen one clears it. */
@Composable
fun Choice(options: List<Pair<String, String>>, chosen: String?, change: (String?) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, text) ->
            FilterChip(chosen == value, { change(value.takeIf { it != chosen }) }, { Text(text) }, Modifier.heightIn(min = 48.dp))
        }
    }

@Composable
fun WideButton(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled) { Text(text) }
