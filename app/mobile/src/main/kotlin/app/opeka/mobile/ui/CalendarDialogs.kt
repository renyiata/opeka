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

/** Opens after a tap on the free part of a day (CAL-4). */
@Composable
fun DayDialog(day: LocalDate, log: LogUi, add: () -> Unit, logInjury: () -> Unit, openMarks: () -> Unit, close: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text(day.asLongText()) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Workouts can be added from today on (CAL-5).
            if (day >= log.today) PopupButton(BrickIcons.plus, "Add workout") { close(); add() }
            PopupButton(BrickIcons.heart, "Log injury, illness or travel") { close(); logInjury() }
            val marks = log.marks.filter { it.covers(day) }.map { it.record.kind }.distinct()
            if (marks.isNotEmpty()) PopupButton(BrickIcons.report, "See ${marks.joinToString(" and ")}") { close(); openMarks() }
        }
    },
    confirmButton = { TextButton(close) { Text("Cancel") } },
)

/** Whether there are more of its kind to change with it. A brick is always changed alone (CAL-31). */
fun LogUi.hasMoreLike(session: List<DayWorkout>): Boolean = session.singleOrNull()?.let { series.sameKind(it).size > 1 } == true

/** Asks which ones to change if there are more of the same kind (CAL-31). */
@Composable
fun EditWhichDialog(one: DayWorkout, log: LogUi, close: () -> Unit, edit: (all: Boolean) -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text("Edit which workouts?") },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PopupButton(BrickIcons.of(one.sport), "Only this one") { close(); edit(false) }
            PopupButton(BrickIcons.calendar, "All ${one.kindText}") { close(); edit(true) }
            Dim("All of them from this day on. Races and bricks stay as they are.")
            TestsOf(one, log)
        }
    },
    confirmButton = { TextButton(close) { Text("Cancel") } },
)

/** Opens when a workout was held without moving it (CAL-4, CAL-31). */
@Composable
fun SessionDialog(session: List<DayWorkout>, log: LogUi, actions: LogActions, edit: (id: String, all: Boolean) -> Unit, close: () -> Unit) {
    var step by rememberSaveable { mutableStateOf("choose") }
    val one = session.singleOrNull()
    val hasMore = log.hasMoreLike(session)
    when (step) {
        "delete" -> RemoveDialog(session, log, actions, close, {}, offersAll = hasMore)
        "edit" -> if (one == null) EditPartDialog(session, close) { close(); edit(it, false) } else EditWhichDialog(one, log, close) { edit(one.id, it) }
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

/** Says that tests are among the workouts to change (CAL-31). */
@Composable
fun TestsOf(one: DayWorkout, log: LogUi) {
    val tests = log.series.sameKind(one).filter { it.content?.test == true }
    if (tests.isNotEmpty()) Warning("This includes ${if (tests.size == 1) "a test" else "${tests.size} tests"}: ${tests.take(3).joinToString(", ") { "${it.name}, ${it.day.asShortText()}" }}.")
}

/**
 * The remove button on the page of a workout or in the calendar. A brick is removed as a whole. [offersAll]: also
 * offers its whole kind.
 */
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
            // The other part of the brick stays, so its planned part can only come back.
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

/** Asks once for all days if a weekly workout meets others (CAL-31). */
@Composable
fun ConflictDialog(custom: CustomWorkout, without: DayWorkout?, log: LogUi, close: () -> Unit, save: (WeeklySeries.Conflicts) -> Unit) {
    val found = log.series.conflictsOf(custom, without)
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

/** What to save after a workout was dropped at another place of its own day (CAL-4). Null if the order stays. */
fun LogUi.reordered(id: String, before: String?): List<RecordWork>? {
    val day = workouts.find { it.sessionId == id }?.day ?: return null
    val order = movableOn(day).map { it.first().sessionId }
    if (id !in order) return null
    val rest = order - id
    val at = rest.indexOf(before).takeIf { it >= 0 } ?: rest.size
    return if (rest.take(at) + id + rest.drop(at) == order) null else placedAt(id, day, before, partAt(id, day, before))
}

private fun LogUi.movableOn(day: LocalDate) = workouts.filter { it.day == day }.sessions().filter { it.canChange(today) }

/**
 * A place below an evening workout means evening, and one above a morning workout means morning. Null: the place
 * doesn't decide it.
 */
fun LogUi.partAt(id: String, day: LocalDate, before: String?): String? {
    val rest = movableOn(day).filter { it.first().sessionId != id }
    val at = rest.indexOfFirst { it.first().sessionId == before }.takeIf { it >= 0 } ?: rest.size
    val above = rest.take(at).lastOrNull()?.first()?.planned?.part
    val below = rest.drop(at).firstOrNull()?.first()?.planned?.part
    return if (above == EVENING) EVENING else if (below == MORNING) MORNING else null
}

/** Puts a workout or a brick on [day], above [before] or at the end, with everything else of that day in order (CAL-4). */
fun LogUi.placedAt(id: String, day: LocalDate, before: String?, part: String?): List<RecordWork> {
    val held = workouts.filter { it.sessionId == id }.ifEmpty { return emptyList() }
    val rest = movableOn(day).filter { it.first().sessionId != id }
    val at = rest.indexOfFirst { it.first().sessionId == before }.takeIf { it >= 0 } ?: rest.size
    val order = rest.take(at) + listOf(held) + rest.drop(at)
    val placed = order.mapIndexedNotNull { place, session ->
        val first = session.first()
        val old = changes[first.changeId]
        val change = (old ?: PlanChange(session.sessionName)).copy(place = place.takeIf { order.size > 1 })
        when {
            session != held -> RecordWork(first.changeId, change)
            first.planned != null -> RecordWork(first.changeId, change.copy(newDay = if (day == first.day) change.newDay else "$day", part = part ?: change.part, removed = false))
            // A single workout of a day that the user added needs no place.
            else -> RecordWork(first.changeId, change).takeIf { order.size > 1 || old != null }
        }
    }
    val mine = held.first().takeIf { it.planned == null && it.day != day }
    return placed + listOfNotNull(mine?.custom?.let { RecordWork(mine.id, it.copy(day = "$day")) })
}

/** The same, at the place that the plan would give it on that day. */
fun LogUi.movedTo(id: String, day: LocalDate, part: String): List<RecordWork> {
    val first = workouts.find { it.sessionId == id } ?: return emptyList()
    val old = changes[first.changeId]
    if (first.planned == null) {
        return listOfNotNull(first.custom?.let { RecordWork(first.id, it.copy(day = "$day")) }, old?.let { RecordWork(first.changeId, it.copy(place = null)) })
    }
    val name = first.brick?.name ?: first.name
    return listOf(RecordWork(first.changeId, (old ?: PlanChange(name)).copy(newDay = "$day", part = part, removed = false, place = null)))
}

/** The ID of what moves together: the whole brick, or the workout. */
val DayWorkout.sessionId get() = brick?.id ?: id
