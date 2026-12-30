package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.opeka.core.uuidV7
import app.opeka.mobile.data.CustomWorkout
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.EVENING
import app.opeka.mobile.data.MORNING
import app.opeka.mobile.data.PlanChange
import app.opeka.mobile.data.RecordWork
import app.opeka.mobile.data.WeeklySeries
import app.opeka.mobile.data.changeId
import app.opeka.mobile.data.plain
import app.opeka.mobile.data.sessions
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** For example "Wednesday bikes" (CAL-31). */
val DayWorkout.kindText: String get() = day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + when (sport.plain()) {
    "swim" -> "swims"
    "bike" -> "bikes"
    "run" -> "runs"
    else -> "strength workouts"
}

@Composable
private fun PopupButton(icon: ImageVector, text: String, onClick: () -> Unit) = OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        BrickIcon(icon, null)
        Text(text)
    }
}

/** After I tapped the free part of a day (CAL-4). */
@Composable
fun DayDialog(day: LocalDate, log: LogUi, add: () -> Unit, logInjury: () -> Unit, openMarks: () -> Unit, close: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text(day.asLongText()) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // CAL-5
            if (day >= log.today) PopupButton(BrickIcons.plus, "Add workout") { close(); add() }
            PopupButton(BrickIcons.heart, "Log injury, illness or travel") { close(); logInjury() }
            val marks = log.marks.filter { it.covers(day) }.map { it.record.kind }.distinct()
            if (marks.isNotEmpty()) PopupButton(BrickIcons.report, "See ${marks.joinToString(" and ")}") { close(); openMarks() }
        }
    },
    confirmButton = { TextButton(close) { Text("Cancel") } },
)

/** After I held a workout without moving it (CAL-4, CAL-31). */
@Composable
fun SessionDialog(session: List<DayWorkout>, log: LogUi, actions: LogActions, edit: (id: String, all: Boolean) -> Unit, close: () -> Unit) {
    var step by rememberSaveable { mutableStateOf("choose") }
    val one = session.singleOrNull()
    val hasMore = one != null && log.series.sameKind(one).size > 1
    when (step) {
        "delete" -> RemoveDialog(session, log, actions, close, {}, offersAll = hasMore)
        "edit" -> if (one == null) EditPartDialog(session, close) { close(); edit(it, false) } else AlertDialog(
            onDismissRequest = close,
            title = { Text("Edit which workouts?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PopupButton(BrickIcons.of(one.sport), "Only this one") { close(); edit(one.id, false) }
                    PopupButton(BrickIcons.calendar, "All ${one.kindText}") { close(); edit(one.id, true) }
                    Dim("All of them from this day on. Races and bricks stay as they are.")
                    TestsOf(one, log)
                }
            },
            confirmButton = { TextButton(close) { Text("Cancel") } },
        )
        else -> AlertDialog(
            onDismissRequest = close,
            title = { Text(session.sessionName) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PopupButton(BrickIcons.pencil, "Edit") {
                        if (one != null && !hasMore) {
                            close()
                            edit(one.id, false)
                        } else {
                            step = "edit"
                        }
                    }
                    PopupButton(BrickIcons.trash, "Delete") { step = "delete" }
                }
            },
            confirmButton = { TextButton(close) { Text("Cancel") } },
        )
    }
}

/** A brick is changed one part at a time (CUST-1). */
@Composable
fun EditPartDialog(parts: List<DayWorkout>, close: () -> Unit, edit: (String) -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text("Edit which part?") },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            parts.filter { !it.isDone }.forEach { part -> PopupButton(BrickIcons.of(part.sport), if (part.sport.kind == SportKind.RUN) "The run" else "The ride") { edit(part.id) } }
        }
    },
    confirmButton = { TextButton(close) { Text("Cancel") } },
)

/** Tests are among all of a kind, but never without a word (CAL-31). */
@Composable
private fun TestsOf(one: DayWorkout, log: LogUi) {
    val tests = log.series.sameKind(one).filter { it.content?.test == true }
    if (tests.isNotEmpty()) Warning("This includes ${if (tests.size == 1) "a test" else "${tests.size} tests"}: ${tests.take(3).joinToString(", ") { "${it.name}, ${it.day.asShortText()}" }}.")
}

/** The trash can, on the page of a workout or from the calendar. A brick goes as a whole. [offersAll]: also its whole kind. */
@Composable
fun RemoveDialog(session: List<DayWorkout>, log: LogUi, actions: LogActions, close: () -> Unit, done: () -> Unit, offersAll: Boolean = false) {
    val one = session.first()
    val planned = one.planned
    val instead = one.custom?.replacesId?.let { id -> log.plan?.workouts?.find { it.id == id } }
    var all by rememberSaveable { mutableStateOf(false) }
    if (all) {
        val count = log.series.sameKind(one).size
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Delete all ${one.kindText}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("$count workouts from ${one.day.asLongText()} on, and those that are planned later. Races and bricks stay.")
                    TestsOf(one, log)
                }
            },
            confirmButton = { Button({ close(); actions.saveAll(log.series.changeAll(one, null, uuidV7().toString())); done() }) { Text("Delete all") } },
            dismissButton = { TextButton(close) { Text("Cancel") } },
        )
        return
    }
    fun takeOut(id: String, name: String) = actions.changePlan(id, (log.changes[id] ?: PlanChange(name)).copy(removed = true))
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Delete ${session.sessionName}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (planned != null) "You can put it back from + in the calendar." else "Opeka can't bring your version back.")
                if (instead != null) PopupButton(BrickIcons.swap, "Back to the planned workout") { close(); actions.delete(one.id); done() }
                if (offersAll) PopupButton(BrickIcons.calendar, "Delete all ${one.kindText}") { all = true }
            }
        },
        confirmButton = {
            // The other part of a brick stays, so its planned part can only come back.
            if (instead?.brick == null) {
                Button({
                    close()
                    if (planned != null) takeOut(planned.changeId, session.sessionName) else actions.delete(one.id)
                    if (instead != null) takeOut(instead.changeId, instead.name)
                    done()
                }) { Text(if (offersAll) "Delete this one" else "Delete") }
            }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

/** A workout of every week meets others: one answer for all days (CAL-31). */
@Composable
fun ConflictDialog(custom: CustomWorkout, log: LogUi, close: () -> Unit, save: (WeeklySeries.Conflicts) -> Unit) {
    val found = log.series.conflictsOf(custom)
    val days = found.map { it.day }.distinct().size
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (days == 1) "One of these days has a workout" else "$days of these days have a workout") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Dim(found.groupingBy { it.name }.eachCount().entries.sortedByDescending { it.value }.take(3).joinToString(", ") { it.key })
                PopupButton(BrickIcons.plus, "Add it as well") { close(); save(WeeklySeries.Conflicts.ADD) }
                PopupButton(BrickIcons.swap, "Replace the planned one") { close(); save(WeeklySeries.Conflicts.REPLACE) }
                PopupButton(BrickIcons.calendar, "Leave out those days") { close(); save(WeeklySeries.Conflicts.SKIP) }
                Dim("Replacing prefers a workout of the same sport. Tests and races stay.")
            }
        },
        confirmButton = { TextButton(close) { Text("Cancel") } },
    )
}

/** What to save after I dropped a workout at another place of its own day (CAL-4). Null if the order stays. */
fun LogUi.reordered(id: String, before: String?): List<RecordWork>? {
    val one = workouts.find { it.sessionId == id } ?: return null
    val order = workouts.filter { it.day == one.day }.sessions().filter { it.canChange(today) }
    val held = order.find { it.first().sessionId == id } ?: return null
    val rest = order - setOf(held)
    val at = rest.indexOfFirst { it.first().sessionId == before }.takeIf { it >= 0 } ?: rest.size
    val new = rest.take(at) + listOf(held) + rest.drop(at)
    if (new == order) return null
    // Below an evening workout it is one too, and above a morning one the other way round.
    val above = rest.take(at).lastOrNull()?.first()?.planned?.part
    val below = rest.drop(at).firstOrNull()?.first()?.planned?.part
    val part = if (above == EVENING) EVENING else if (below == MORNING) MORNING else null
    return new.mapIndexed { place, session ->
        val first = session.first()
        val change = changes[first.changeId] ?: PlanChange(session.sessionName)
        RecordWork(first.changeId, change.copy(place = place, part = if (session == held && first.planned != null) part ?: change.part else change.part))
    }
}

/** What moves together: the whole brick, or the workout. */
val DayWorkout.sessionId get() = brick?.id ?: id
