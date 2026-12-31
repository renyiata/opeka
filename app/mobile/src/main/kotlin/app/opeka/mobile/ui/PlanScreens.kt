package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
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
import app.opeka.core.uuidV7
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.EVENING
import app.opeka.mobile.data.MORNING
import app.opeka.mobile.data.PlanChange
import app.opeka.mobile.data.PlannedWorkout
import app.opeka.mobile.data.changeId
import app.opeka.mobile.data.monday
import app.opeka.mobile.data.sessions
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The name of a session on its card: that of the brick, or of the workout. */
val List<DayWorkout>.sessionName get() = first().brick?.name ?: first().name

/**
 * Workouts can be changed from today on (CAL-4, CAL-5). A completed one, or one whose day is over, stays where it is.
 */
fun List<DayWorkout>.canChange(today: LocalDate) = none { it.isDone } && first().day >= today

fun DayWorkout.canChangeAlone(today: LocalDate) = listOf(this).canChange(today)

fun List<DayWorkout>.on(day: LocalDate, part: String?) = map { one ->
    one.copy(day = day, planned = one.planned?.let { it.copy(day = day.toString(), part = part ?: it.part) })
}

/**
 * The remove button at the top right (CAL-4). A brick is removed as a whole, from its own page. [offersAll]: also
 * offers its whole kind (CAL-31).
 */
@Composable
fun RemoveButton(session: List<DayWorkout>, log: LogUi, actions: LogActions, offersAll: Boolean, done: () -> Unit) {
    if (!session.canChange(log.today)) return
    var asking by rememberSaveable { mutableStateOf(false) }
    CornerButton(BrickIcons.trash, "Delete workout") { asking = true }
    if (asking) RemoveDialog(session, log, actions, { asking = false }, done, offersAll && log.hasMoreLike(session))
}

/** Opens after Remove, with a way to put the workout back. */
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

/** How many broken rules to list, if all of a kind move. */
private const val SHOWN_WARNINGS = 4

/**
 * Opens after a workout was dropped on another day: asks whether to move only this one or all of its kind, and shows
 * which rules that breaks (CAL-4, CAL-31). [before] is the card below it, null at the end, or empty if it goes where
 * the plan would have it.
 */
@Composable
fun MoveDialog(session: List<DayWorkout>, day: LocalDate, before: String?, log: LogUi, actions: LogActions, close: (isSaved: Boolean) -> Unit) {
    val from = session.first()
    val planned = from.planned
    val here = (if (before == "") null else log.partAt(from.sessionId, day, before)) ?: planned?.part ?: MORNING
    var part by rememberSaveable { mutableStateOf(here) }
    var all by rememberSaveable { mutableStateOf(false) }
    // In another week, there would be a week with none of them.
    val hasMore = day.monday() == from.day.monday() && log.hasMoreLike(session)
    val found = remember(log, day, part, all) {
        val away = ChronoUnit.DAYS.between(from.day, day)
        val moved = if (all) log.series.sameKind(from) else session
        log.warnings(moved.flatMap { listOf(it).on(it.day.plusDays(away), part) }, moved)
    }
    AlertDialog(
        onDismissRequest = { close(false) },
        title = { Text(if (all) "Move all ${from.kindText}?" else "Move ${session.sessionName}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text("${from.day.asLongText()} → ${day.asLongText()}")
                if (hasMore) {
                    Choice(listOf("one" to "Only this one", "all" to "All ${from.kindText}"), if (all) "all" else "one") { all = (it ?: if (all) "all" else "one") == "all" }
                    if (all) {
                        Dim("${log.series.sameKind(from).size} workouts from this day on, and those that are planned later. Races and bricks stay, and so does the week of an A race.")
                        TestsOf(from, log)
                    }
                }
                if (planned != null) Choice(listOf(MORNING to "Morning", EVENING to "Evening"), part) { part = it ?: part }
                found.take(SHOWN_WARNINGS).forEach { Warning(it) }
                if (found.size > SHOWN_WARNINGS) Dim("And ${found.size - SHOWN_WARNINGS} more like these.")
            }
        },
        confirmButton = {
            Button({
                // Morning or evening is the last choice, so it counts more than the place of the drop.
                val one = if (before == "" || part != here) log.movedTo(from.sessionId, day, part) else log.placedAt(from.sessionId, day, before, part)
                val others = if (all) log.series.moveAll(from, day, part, uuidV7().toString()) else emptyList()
                actions.saveAll((others.associateBy { it.id } + one.associateBy { it.id }).values.toList())
                close(true)
            }) { Text(if (found.isEmpty()) "Move" else "Move anyway") }
        },
        dismissButton = { TextButton({ close(false) }) { Text("Cancel") } },
    )
}

/** Asks first if a change breaks a rule (CAL-4). [content] gets the function to call instead of [act]. */
@Composable
fun <T : Any> WithWarnings(find: (T) -> List<String>, act: (T) -> Unit, content: @Composable (check: (T) -> Unit) -> Unit) {
    var asking by remember { mutableStateOf<Pair<T, List<String>>?>(null) }
    content { wanted ->
        val found = find(wanted)
        if (found.isEmpty()) act(wanted) else asking = wanted to found
    }
    asking?.let { (wanted, found) -> AreYouSure(found, { asking = null }) { asking = null; act(wanted) } }
}

@Composable
fun AreYouSure(found: List<String>, close: () -> Unit, doIt: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text("Are you sure?") },
    text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { found.forEach { Text(it) } } },
    confirmButton = { Button(doIt) { Text("Do it anyway") } },
    dismissButton = { TextButton(close) { Text("Cancel") } },
)

/** New rules wait for approval (LIB-7, SYS-24). The plan stays unchanged until then. */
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
    Text("What you did stays as it is. If you don't approve the changes, your plan continues with the earlier rules.")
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
