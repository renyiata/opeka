package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.InjuryIllness
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private val KINDS = listOf("injury" to "Injury", "illness" to "Illness", "travel" to "Travel")
private val LOCATIONS =
    listOf("foot" to "Foot", "knee" to "Knee", "hip" to "Hip", "back" to "Back", "shoulder" to "Shoulder", "other" to "Other")
private val SIDES = listOf("left" to "Left", "right" to "Right", "both" to "Both")

/** The form for an injury, an illness or travel (LOG-4). [current] is the entry to correct, or null for a new one. */
@Composable
fun InjuryScreen(current: InjuryIllness?, today: LocalDate, save: (InjuryIllness) -> Unit, back: () -> Unit, first: LocalDate = today) =
    InjuryPage(LOG_INJURY, current, today, save, back, first = first)

/** For the injury log (UI-9). With a [note] from before there was a log, the date is still unknown. */
@Composable
fun AddInjuryScreen(note: String?, today: LocalDate, save: (InjuryIllness) -> Unit, back: () -> Unit) =
    InjuryPage("Injury", null, today, save, back, forLog = true, note)

@Composable
private fun InjuryPage(
    title: String,
    current: InjuryIllness?,
    today: LocalDate,
    save: (InjuryIllness) -> Unit,
    back: () -> Unit,
    forLog: Boolean = false,
    note: String? = null,
    /** The day that was tapped in the calendar. */
    first: LocalDate = today,
) = Page(title, back) {
    var kind by rememberSaveable { mutableStateOf(current?.kind ?: "injury") }
    var location by rememberSaveable { mutableStateOf(current?.location) }
    var side by rememberSaveable { mutableStateOf(current?.side) }
    var severity by rememberSaveable { mutableStateOf(current?.severity) }
    var notes by rememberSaveable { mutableStateOf(current?.notes ?: note.orEmpty()) }
    var start by rememberSaveable { mutableStateOf(current?.day ?: first.toString().takeIf { note == null }) }
    var end by rememberSaveable { mutableStateOf(current?.endDay ?: first.toString()) }

    var fever by rememberSaveable { mutableStateOf(current?.fever?.let { if (it) "yes" else "no" }) }

    // An entry of one kind can't become another. Delete it instead.
    if (current == null && !forLog) Choice(KINDS, kind) { kind = it ?: kind }
    when (kind) {
        "injury" -> TwoColumns(
            {
                DateField("Date", start, today) { start = it }
                SectionTitle("Where?")
                Choice(LOCATIONS, location) { location = it }
                Choice(SIDES, side) { side = it }
            },
            {
                RatingSlider("Severity", severity, 0..10, { severity = it })
                NotesField("Notes", notes) { notes = it }
            },
        )
        "illness" -> {
            SectionTitle("Fever or chest symptoms?")
            Choice(listOf("no" to "No", "yes" to "Yes"), fever) { fever = it }
            if (fever == "yes") Warning(FEVER)
            NotesField("Notes", notes) { notes = it }
        }
        else -> SideBySide({ DateField("Start date", start) { start = it } }) { DateField("End date", end) { end = it } }
    }
    // ISO dates, so they sort as text.
    val problem = when {
        kind == "travel" && start.orEmpty() > end -> "The end date is before the start date."
        kind == "injury" && start.orEmpty() > today.toString() -> "The date is in the future."
        else -> null
    }
    problem?.let { Warning(it) }
    WideButton("Save", enabled = problem == null && start != null && (!forLog || location != null)) {
        val text = notes.trim().ifEmpty { null }
        val from = start ?: return@WideButton
        // Answers that Home got meanwhile stay.
        val before = current ?: InjuryIllness(kind, from)
        save(
            when (kind) {
                "injury" -> before.copy(day = from, location = location, side = side, severity = severity, notes = text)
                "illness" -> before.copy(day = current?.day ?: minOf(first, today).toString(), notes = text, fever = fever?.let { it == "yes" })
                else -> before.copy(day = from, endDay = end)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(
    label: String,
    day: String?,
    suggested: LocalDate = LocalDate.now(),
    minHeight: Dp = 48.dp,
    /** The days that can be chosen. Null allows any day. */
    range: ClosedRange<LocalDate>? = null,
    change: (String) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Dim(label)
        OutlinedButton({ open = true }, Modifier.fillMaxWidth().heightIn(min = minHeight)) { Text(day?.let { LocalDate.parse(it).asShortText() } ?: "Choose") }
    }
    if (!open) return
    // The picker works in UTC.
    val allowed = remember(range) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = range == null || Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate() in range
            override fun isSelectableYear(year: Int) = range == null || year in range.start.year..range.endInclusive.year
        }
    }
    val picker = rememberDatePickerState((day?.let(LocalDate::parse) ?: suggested).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(), selectableDates = allowed)
    DatePickerDialog(
        onDismissRequest = { open = false },
        confirmButton = {
            Button({
                picker.selectedDateMillis?.let { change(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                open = false
            }) { Text("OK") }
        },
    ) { DatePicker(picker) }
}

@Composable
fun MarkCard(mark: Mark, title: String, edit: () -> Unit, delete: () -> Unit) = EntryCard(title, edit, delete) {
    val record = mark.record
    if (mark.isTravel) Text("${mark.first.asShortText()} to ${mark.last.asShortText()}")
    val place = listOfNotNull(LOCATIONS.toMap()[record.location], SIDES.toMap()[record.side]?.lowercase())
    if (place.isNotEmpty()) Text(place.joinToString(", "))
    if (record.kind == "illness") record.endDay?.let { Text("Well again: ${mark.last.asShortText()}") }
    if (record.fever == true) Text("Fever or chest symptoms")
    record.severity?.let { Text("Severity: $it/10") }
    record.notes?.let { Text(it) }
}

@Composable
fun EntryCard(title: String, edit: () -> Unit, delete: () -> Unit, content: @Composable () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        content()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(edit) { Text("Edit") }
            OutlinedButton(delete) { Text("Delete") }
        }
    }
}

/** What was logged for one day, to correct or delete it (LOG-3). */
@Composable
fun MarksScreen(day: LocalDate, marks: List<Mark>, edit: (Mark) -> Unit, delete: (Mark) -> Unit, back: () -> Unit) =
    Page(day.asLongText(), back) {
        var deleting by rememberSaveable { mutableStateOf<String?>(null) }
        val shown = marks.filter { it.covers(day) }
        if (shown.isEmpty()) Text("Nothing logged.")
        shown.forEach { MarkCard(it, KINDS.toMap()[it.record.kind] ?: it.record.kind, { edit(it) }) { deleting = it.id } }
        shown.find { it.id == deleting }?.let { mark ->
            DeleteDialog(
                "Delete this entry?",
                "It is removed from both devices. Opeka can't bring it back.",
                cancel = { deleting = null },
            ) {
                deleting = null
                delete(mark)
            }
        }
    }
