package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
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
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UserStat
import java.time.LocalDate

/** For example "2 entries, 1 incomplete". Null if there is nothing. */
fun LogUi.logText(stat: Stat): String? {
    val complete = if (stat == Stat.INJURIES) injuries.size else openWaterSwims.size
    val notes = history(stat).size
    if (complete + notes == 0) return null
    val all = "${complete + notes} ${if (complete + notes == 1) "entry" else "entries"}"
    return if (notes > 0) "$all, $notes incomplete" else all
}

/** UI-9: every injury I logged, and the notes from before there was a log. */
@Composable
fun InjuryLogScreen(log: LogUi, edit: (Mark) -> Unit, add: (noteId: String) -> Unit, delete: (String) -> Unit, back: () -> Unit) =
    LogList(Stat.INJURIES, log, "Add an injury", log.injuries.isEmpty(), add, delete, back) { ask ->
        log.injuries.forEach { MarkCard(it, it.first.asShortText(), { edit(it) }) { ask(it.id) } }
    }

/** UI-9: every swim in open water I logged. Each has its own page, where it is corrected or deleted. */
@Composable
fun SwimLogScreen(log: LogUi, open: (String) -> Unit, add: (noteId: String) -> Unit, delete: (String) -> Unit, back: () -> Unit) =
    LogList(Stat.OPEN_WATER, log, "Add a swim", log.openWaterSwims.isEmpty(), add, delete, back) {
        log.openWaterSwims.forEach { swim ->
            Card({ open(swim.id) }, Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                    SectionTitle(swim.day.asShortText())
                    val distance = swim.log?.distanceM?.let { "${distanceText(it, swim.sport)} ${distanceUnit(swim.sport).label}" }
                    Text(listOfNotNull(durationText(swim.seconds), distance, swim.log?.rpe?.let { "RPE $it" }).joinToString(", "))
                }
            }
        }
    }

/** The notes come first, because they wait for me. [add] gets the ID of a note, or a blank for a new entry. */
@Composable
private fun LogList(
    stat: Stat,
    log: LogUi,
    addText: String,
    isEmpty: Boolean,
    add: (String) -> Unit,
    delete: (String) -> Unit,
    back: () -> Unit,
    entries: @Composable (ask: (String) -> Unit) -> Unit,
) = Page(stat.title, back) {
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val notes = log.history(stat).asReversed()
    OutlinedButton({ add("") }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(addText) }
    if (isEmpty && notes.isEmpty()) Text("Nothing logged.")
    notes.forEach { (id, note) ->
        EntryCard("Incomplete", { add(id) }, { deleting = id }) { note.text?.let { Text(it) } }
    }
    entries { deleting = it }
    deleting?.let { id ->
        DeleteDialog("Delete this entry?", "It is removed from both devices. The app can't bring it back.", { deleting = null }) {
            deleting = null
            delete(id)
        }
    }
}

/** A swim of an earlier day, or one from a [note]. It is a workout like any other (LOG-3). */
@Composable
fun AddSwimScreen(note: UserStat?, today: LocalDate, save: (LoggedWorkout) -> Unit, back: () -> Unit) = Page("Open-water swim", back) {
    var day by rememberSaveable { mutableStateOf(today.toString().takeIf { note == null }) }
    val blank = LoggedWorkout(LoggedSport.SWIM, day ?: today.toString(), 0, water = "open_water")
    DateField("Date", day, today) { day = it }
    val inFuture = day.orEmpty() > today.toString()
    if (inFuture) Warning("The date is in the future.")
    val initial = (blank.toInput() - Field.MINUTES).with(Field.NOTES, note?.text)
    val form = LogForm("open-water", LoggedSport.SWIM, recorded = false, initial, openWater = true)
    LogFields(form, openInjury = null, ready = day != null && !inFuture) { input -> input.toLog(blank)?.let(save) }
}
