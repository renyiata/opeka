package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.core.planning.NewRules
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.EVENING
import app.opeka.mobile.data.MORNING
import app.opeka.mobile.data.PlanChange
import app.opeka.mobile.data.PlannedWorkout
import app.opeka.mobile.data.changeId
import app.opeka.mobile.data.sessions
import java.time.LocalDate

/** What a workout is called on its card: a brick by its own name. */
val List<DayWorkout>.sessionName get() = first().brick?.name ?: first().name

/** CAL-4, CAL-5: from today on. Once anything is done, or its day is over, it stays where it is. */
fun List<DayWorkout>.canChange(today: LocalDate) = none { it.isDone } && first().day >= today

/** The change that puts a planned workout, or a whole brick, on another day. */
private fun List<DayWorkout>.movedTo(day: LocalDate, part: String, log: LogUi): Pair<String, PlanChange> {
    val id = checkNotNull(first().planned).changeId
    return id to (log.changes[id] ?: PlanChange(sessionName)).copy(newDay = day.toString(), part = part, removed = false)
}

private fun List<DayWorkout>.on(day: LocalDate, part: String?) = map { one ->
    one.copy(day = day, planned = one.planned?.let { it.copy(day = day.toString(), part = part ?: it.part) })
}

/** The trash can at the top right (CAL-4). A brick goes as a whole, from its own page. */
@Composable
fun RemoveButton(session: List<DayWorkout>, log: LogUi, actions: LogActions, done: () -> Unit) {
    if (!session.canChange(log.today)) return
    var asking by rememberSaveable { mutableStateOf(false) }
    IconButton({ asking = true }) { BrickIcon(BrickIcons.trash, "Remove workout") }
    if (!asking) return

    fun takeOut(planned: PlannedWorkout, name: String) =
        actions.changePlan(planned.changeId, (log.changes[planned.changeId] ?: PlanChange(name)).copy(removed = true))
    val one = session.first()
    val planned = one.planned
    val instead = one.custom?.replacesId?.let { id -> log.plan?.workouts?.find { it.id == id } }
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Remove ${session.sessionName}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (planned != null) "You can put it back from + in the calendar." else "The app can't bring your version back.")
                if (instead != null) {
                    OutlinedButton({ asking = false; actions.delete(one.id); done() }, Modifier.fillMaxWidth()) { Text("Back to the planned workout") }
                }
            }
        },
        confirmButton = {
            // The other part of a brick stays, so its planned part can only come back.
            if (instead?.brick == null) {
                Button({
                    asking = false
                    if (planned != null) takeOut(planned, session.sessionName) else actions.delete(one.id)
                    if (instead != null) takeOut(instead, instead.name)
                    done()
                }) { Text("Remove") }
            }
        },
        dismissButton = { TextButton({ asking = false }) { Text("Cancel") } },
    )
}

/** What opens after Remove, with the way back. */
@Composable
fun RemovedScreen(session: List<DayWorkout>, log: LogUi, putBack: (String, PlanChange) -> Unit, back: () -> Unit) = Page(session.sessionName, back) {
    Text("Removed from ${session.first().day.asLongText()}.")
    WideButton("Put it back") {
        val id = checkNotNull(session.first().planned).changeId
        log.changes[id]?.let { putBack(id, it.copy(removed = false)) }
    }
}

/** Everything removed from today on. */
@Composable
fun RemovedList(log: LogUi, open: (String) -> Unit) {
    if (log.removed.isEmpty()) return
    SectionTitle("Removed workouts")
    log.removed.sessions().forEach { session ->
        OutlinedButton({ open(session.sessionId()) }, Modifier.fillMaxWidth()) { Text("${session.sessionName}, ${session.first().day.asLongText()}") }
    }
}

/** After I dropped a workout on another day: what changes, and which rules that breaks (CAL-4). */
@Composable
fun MoveDialog(session: List<DayWorkout>, day: LocalDate, log: LogUi, actions: LogActions, close: () -> Unit) {
    val from = session.first()
    val planned = from.planned
    var part by rememberSaveable { mutableStateOf(planned?.part ?: MORNING) }
    val found = remember(log, day, part) { log.warnings(session.on(day, part), session) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Move ${session.sessionName}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text("${from.day.asLongText()} → ${day.asLongText()}")
                if (planned != null) Choice(listOf(MORNING to "Morning", EVENING to "Evening"), part) { part = it ?: part }
                found.forEach { Warning(it) }
            }
        },
        confirmButton = {
            Button({
                if (planned != null) {
                    val (id, change) = session.movedTo(day, part, log)
                    actions.changePlan(id, change)
                } else {
                    val custom = checkNotNull(from.custom)
                    actions.correct(from.id, custom.copy(day = day.toString()), custom)
                }
                close()
            }) { Text(if (found.isEmpty()) "Move" else "Move anyway") }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

/** Asks first if what I am about to do breaks a rule (CAL-4). [content] gets the function to call instead of [act]. */
@Composable
fun <T : Any> WithWarnings(find: (T) -> List<String>, act: (T) -> Unit, content: @Composable (check: (T) -> Unit) -> Unit) {
    var asking by remember { mutableStateOf<Pair<T, List<String>>?>(null) }
    content { wanted ->
        val found = find(wanted)
        if (found.isEmpty()) act(wanted) else asking = wanted to found
    }
    asking?.let { (wanted, found) ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text("Are you sure?") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { found.forEach { Text(it) } } },
            confirmButton = { Button({ asking = null; act(wanted) }) { Text("Do it anyway") } },
            dismissButton = { TextButton({ asking = null }) { Text("Cancel") } },
        )
    }
}

/** LIB-7, SYS-24: the plan stays as it is until I say yes. */
@Composable
fun NewRulesCard(rules: NewRules, open: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        SectionTitle("New training rules")
        Text("This version of the app would plan ${if (rules.days.size == 1) "one day" else "${rules.days.size} days"} in another way. Your plan stays as it is until you approve that.")
        Button(open) { Text("See the changes") }
    }
}

@Composable
fun NewRulesScreen(rules: NewRules?, saving: ServerSaving, approve: (String) -> Unit, back: () -> Unit) = Page("New training rules", back) {
    if (rules == null) {
        Text("Your plan follows the newest rules.")
        return@Page
    }
    saving.message?.let { Warning(it) }
    Text("What you did stays as it is. If you don't approve the changes, your plan goes on with the earlier rules.")
    WideButton("Approve all changes", enabled = !saving.busy) { approve(rules.id) }
    rules.days.forEach { (day, before, after) ->
        Column {
            SectionTitle(day.asLongText())
            before.forEach { Dim("Now: $it") }
            if (before.isEmpty()) Dim("Now: nothing")
            after.forEach { Text("New: $it") }
            if (after.isEmpty()) Text("New: nothing")
        }
    }
}
