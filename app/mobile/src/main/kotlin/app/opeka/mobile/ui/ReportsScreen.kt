package app.opeka.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.opeka.core.load.Difficulty
import app.opeka.core.load.durationText
import app.opeka.mobile.data.Equipment
import app.opeka.mobile.data.MonthReview
import app.opeka.mobile.data.Note
import app.opeka.mobile.data.Review
import app.opeka.mobile.data.ReviewAnswer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal val REVIEW_DAY = DateTimeFormatter.ofPattern("MMMM d", Locale.US)

/** The week that the review is about, which is the one before the Monday it was made. */
private val Review.title get() = "Week of ${firstDay.minusWeeks(1).format(REVIEW_DAY)}"

/** The causes of a stall (PROG-6): the server's name and the shown text. */
private val CAUSES = listOf(
    "sleep" to "Poor sleep", "food" to "Eating too little", "illness" to "Illness", "stress" to "Stress", "other" to "Something else",
)

/** Weekly and monthly reviews have a page each (REV-9). [change] switches between them. */
@Composable
fun ReportsScreen(log: LogUi, answering: ServerSaving, actions: LogActions, isMonthly: Boolean, change: (isMonthly: Boolean) -> Unit) =
    key(isMonthly) { // Each page starts at its top.
        Page("Reports") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Weekly", "Monthly").forEachIndexed { index, text ->
                    SegmentedButton(
                        isMonthly == (index == 1), { change(index == 1) }, SegmentedButtonDefaults.itemShape(index, 2), Modifier.heightIn(min = 48.dp),
                        icon = {}, // A checkmark would move the text.
                    ) { Text(text) }
                }
            }
            if (isMonthly) Months(log) else Weeks(log, answering, actions)
        }
    }

/**
 * The weekly review (REV-1, REV-2): the overview, changes that need an answer, answered ones, then information, and the
 * earlier reviews closed below it.
 */
@Composable
private fun Weeks(log: LogUi, answering: ServerSaving, actions: LogActions) {
    val newest = log.reviews.firstOrNull()
    if (newest == null) {
        Dim("Your first weekly review appears here on a Monday, after your plan has started.")
        return
    }
    NewestReview(newest, log, answering, { actions.explainStall(newest.id, it) }, { id, how -> actions.answerCheck(newest.id, id, how) }) { actions.answerReview(newest.id, it) }
    val earlier = log.reviews.drop(1)
    if (earlier.isNotEmpty()) SectionTitle("Earlier")
    earlier.forEach { Earlier(it.id, it.title) { EarlierWeek(it, log) } }
}

@Composable
private fun Months(log: LogUi) {
    val newest = log.months.firstOrNull()
    if (newest == null) {
        Dim("Your first monthly review appears here after the first recovery week of your plan.")
        return
    }
    SectionTitle(newest.title)
    MonthPage(newest, log)
    val earlier = log.months.drop(1)
    if (earlier.isNotEmpty()) SectionTitle("Earlier")
    earlier.forEach { Earlier(it.id, it.title) { MonthPage(it, log) } }
}

/** The last day of the block, or the month it was about. */
private val MonthReview.title get() = until?.let { "Up to ${LocalDate.parse(it).minusDays(1).format(REVIEW_DAY)}" }
    ?: firstDay.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US))

@Composable
private fun NewestReview(review: Review, log: LogUi, answering: ServerSaving, explain: (List<String>?) -> Unit, check: (String, String) -> Unit, answer: (List<ReviewAnswer>) -> Unit) {
    val isOpen = review.isOpen(log.today)
    val waiting = review.waiting(log.today)
    SectionTitle(review.title)
    // Not "all answered" while equipment is still to be checked.
    if (isOpen && review.items.isNotEmpty() && (waiting.isNotEmpty() || review.toCheck(log.today).isEmpty())) {
        Dim(
            when (waiting.size) {
                0 -> "All answered. The rest of the week is up to date."
                1 -> "1 change waits for you until the end of Monday."
                else -> "${waiting.size} changes wait for you until the end of Monday."
            },
        )
    }
    Overview(review, log)
    if (answering.busy) Dim("Saving…")
    answering.message?.let { Warning(it) }
    if (isOpen) {
        if (waiting.size > 1) {
            WideButton("Approve all ${waiting.size} changes", enabled = !answering.busy) { answer(waiting.map { ReviewAnswer(it.id, "approve") }) }
        }
        // By its ID, or an answer would close or open another card.
        waiting.forEach { key(it.id) { ItemCard(it, !answering.busy) { how, value -> answer(listOf(ReviewAnswer(it.id, how, value))) } } }
        if (waiting.isNotEmpty()) Dim("Without an answer, decreases and repeated weeks apply. Larger steps, new values and a new weight phase don't.")
        if (review.stall != null && review.stall.causes == null) StallCard(review.stall, !answering.busy, explain)
        (review.items - waiting.toSet()).forEach { key(it.id) { AnsweredCard(it, !answering.busy) { answer(listOf(ReviewAnswer(it.id, "none"))) } } }
        if (review.items.isEmpty() && review.stall == null && review.equipment.isEmpty()) Dim("Nothing needs your answer this week.")
    } else {
        Outcome(review)
        val applied = review.items.filter { it.status == "automatic" }
        if (review.canUndo && applied.isNotEmpty()) {
            OutlinedButton({ answer(applied.map { ReviewAnswer(it.id, "reject") }) }, enabled = !answering.busy) { Text("Undo these") }
        }
        if (review.stall != null && review.stall.causes == null) StallCard(review.stall, !answering.busy, explain)
    }
    review.toCheck(log.today).forEach { key(it.id) { CheckCard(it, !answering.busy) { how -> check(it.id, how) } } }
    review.equipment.filter { it.answer != null }.forEach { key(it.id) { AnsweredCheck(it) } }
    if (review.stall?.causes != null) AnsweredStall(review.id, review.stall, !answering.busy) { explain(null) }
    Information(review)
}

/** Equipment to check (GEAR-5, GEAR-6). */
@Composable
private fun CheckCard(check: Review.Check, enabled: Boolean, answer: (String) -> Unit) = Card(Modifier.fillMaxWidth()) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val isShoe = check.kind == Equipment.SHOE
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
        val title = if (isShoe) "Check your shoes" else if (check.kind == Equipment.CHAIN) "Check your chain" else "Check your tires and brake pads"
        Text("■ $title", color = Brick.warn, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
        Text(check.name, fontWeight = FontWeight.SemiBold)
        Text(check.text)
        check.signs.forEach { Text("• $it") }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Choice(if (check.kind == Equipment.CHAIN) "Under 0.5%" else "Still good", enabled, Modifier.weight(1f)) { answer("good") }
            Choice(if (isShoe) "Discard" else if (check.kind == Equipment.CHAIN) "Replaced" else "Tires replaced", enabled, Modifier.weight(1f)) { confirming = true }
        }
    }
    if (!confirming) return@Card
    if (isShoe) {
        DeleteDialog("Discard these shoes?", GONE, { confirming = false }, "Discard them", "Keep them") {
            confirming = false
            answer("discarded")
        }
    } else {
        ReplaceDialog(check.name, { confirming = false }) {
            confirming = false
            answer("replaced")
        }
    }
}

@Composable
private fun AnsweredCheck(check: Review.Check) = Closed("check-${check.id}", "✓ ${check.name}: ${if (check.answer == "replaced") "replaced" else "still good"}", Brick.ok) {
    Text(check.text)
}

/** A stall, with the question what may explain it (PROG-4, PROG-6). */
@Composable
private fun StallCard(stall: Review.Stall, enabled: Boolean, save: (List<String>) -> Unit) = Card(Modifier.fillMaxWidth()) {
    var chosen by rememberSaveable { mutableStateOf(emptyList<String>()) }
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
        Text("■ Progress is flat", color = Brick.warn, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
        Text("Over the last 3 normal weeks, these improved by less than 1%:")
        stall.flat.forEach { Text(it, fontWeight = FontWeight.SemiBold) }
        Dim("This can have many causes. Does one of these apply? Your plan stays as it is.")
        CAUSES.forEach { (cause, text) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(cause in chosen, enabled, Role.Checkbox) {
                    chosen = if (it) chosen + cause else chosen - cause
                },
                Arrangement.spacedBy(8.dp),
                Alignment.CenterVertically,
            ) {
                Checkbox(cause in chosen, null, enabled = enabled)
                Text(text)
            }
        }
        WideButton(if (chosen.isEmpty()) "None of these" else "Save", enabled) { save(chosen) }
    }
}

@Composable
private fun AnsweredStall(reviewId: String, stall: Review.Stall, enabled: Boolean, undo: () -> Unit) = Closed("stall-$reviewId", "✓ Progress is flat", Brick.ok) {
    Dim("Improved by less than 1%: ${stall.flat.joinToString(", ")}.")
    val causes = CAUSES.filter { it.first in stall.causes.orEmpty() }.map { it.second }
    Text(if (causes.isEmpty()) "None of the causes applies." else causes.joinToString(", "))
    OutlinedButton(undo, enabled = enabled) { Text("Undo") }
}

/** One line. Tapping it shows the rest. */
@Composable
internal fun Closed(id: String, title: String, color: Color = Color.Unspecified, value: String? = null, content: @Composable ColumnScope.() -> Unit) = Card(Modifier.fillMaxWidth()) {
    var isShown by rememberSaveable(id) { mutableStateOf(false) }
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { isShown = !isShown }.heightIn(min = 56.dp).padding(horizontal = 14.dp),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), color = color, fontWeight = FontWeight.SemiBold)
            value?.let { Text(it, color = Brick.brick, textAlign = TextAlign.End) }
            BrickIcon(if (isShown) BrickIcons.up else BrickIcons.open, if (isShown) "Close" else "Open")
        }
        if (isShown) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), Arrangement.spacedBy(8.dp), content = content)
    }
}

/** The parts that need no answer (WT-5, GOAL-7, REV-8). */
@Composable
private fun Information(review: Review) {
    review.weight?.let { weight ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
                SectionTitle("Body weight")
                ReviewFact("Trend, 2 weeks", weight.trend)
                ReviewFact("Aim", weight.aim)
                Dim(weight.text)
            }
        }
    }
    review.targets.forEach { target ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
                SectionTitle(target.title)
                Text("Before: ${target.before}")
                Text("After: ${target.after}", fontWeight = FontWeight.Bold)
                Dim(target.reason)
            }
        }
    }
    if (review.notable.isNotEmpty()) {
        val count = review.notable.size
        Closed("notable-${review.id}", if (count == 1) "1 notable workout" else "$count notable workouts") { ReviewNotes(review.notable, WEEKDAY) }
    }
}

private val WEEKDAY = DateTimeFormatter.ofPattern("EEEE", Locale.US)

@Composable
internal fun ReviewNotes(notes: List<Note>, day: DateTimeFormatter) = notes.forEach {
    Column {
        Text("${LocalDate.parse(it.day).format(day)}: ${it.name}", fontWeight = FontWeight.SemiBold)
        Dim(it.text)
    }
}

/** The overview (REV-2). */
@Composable
private fun Overview(review: Review, log: LogUi) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
        ReviewFact("Training", durationText(review.trainingS))
        ReviewFact("Stress", log.stressBefore(review.firstDay)?.roundToInt()?.toString() ?: "--")
        if (review.text.isNotEmpty()) Dim(review.text.joinToString(" "))
    }
}

@Composable
internal fun ReviewFact(name: String, value: String) = Row(Modifier.fillMaxWidth()) {
    Text(name, Modifier.weight(1f), color = Brick.dim)
    Text(value, fontWeight = FontWeight.Bold)
}

/** The direction of a change, shown by color and always in words too. */
private fun Review.Item.direction(): Pair<Color, String> = when (change) {
    "more" -> Brick.ok to (label ?: "▲ Larger step than planned")
    "same" -> Brick.warn to "■ Same as last week"
    "recovery" -> Brick.less to "▼ Recovery week"
    "value" -> Brick.dim to (label ?: "● New value")
    else -> Brick.less to (label ?: "▼ Decrease")
}

/** A change that needs an answer (ADJ-6). */
@Composable
internal fun ItemCard(item: Review.Item, enabled: Boolean, answer: (String, Double?) -> Unit) = Card(Modifier.fillMaxWidth()) {
    val (color, direction) = item.direction()
    Row(Modifier.height(IntrinsicSize.Min)) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(color))
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
            Text(direction, color = color, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            if (item.change != "recovery") SectionTitle(item.title)
            BeforeAndAfter(item)
            Dim(item.reason)
            Choices(item, enabled, answer)
        }
    }
}

@Composable
private fun BeforeAndAfter(item: Review.Item) {
    Text("Before: ${item.before}")
    Text("After: ${item.after}", fontWeight = FontWeight.Bold)
}

/** An answered change is a single line until it is opened. */
@Composable
internal fun AnsweredCard(item: Review.Item, enabled: Boolean, undo: () -> Unit) {
    val isApproved = item.status == "approved"
    val title = if (item.change == "recovery") "Recovery week" else item.title
    Closed("item-${item.id}", if (isApproved) "✓ $title" else "Rejected: $title", if (isApproved) Brick.ok else Brick.dim) {
        BeforeAndAfter(item)
        Dim(item.reason)
        if (!isApproved) Text(if (item.edit != null || item.label != null) "It stays at ${item.before}." else "The plan stays as it is.")
        OutlinedButton(undo, enabled = enabled) { Text("Undo") }
    }
}

@Composable
private fun Choices(item: Review.Item, enabled: Boolean, answer: (String, Double?) -> Unit) {
    // The key has the amount, so a review that changed starts again from the new one.
    var edited by rememberSaveable(item.id, item.after) { mutableStateOf<Double?>(null) }
    val value = edited
    val edit = item.edit
    if (value != null && edit != null) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            // A count can't go below 1, and 0 lb is no weight.
            val least = minOf(edit.step, edit.value)
            Step("−", "Less", enabled && value - edit.step >= least) { edited = value - edit.step }
            Text("${plain(value)} ${edit.unit}", Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
            Step("+", "More", enabled && value < edit.most) { edited = minOf(edit.most, value + edit.step) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Choice("Cancel", enabled, Modifier.weight(1f)) { edited = null }
            Button({ answer("approve", value) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled) { Text("OK") }
        }
        return
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Choice("Approve", enabled, Modifier.weight(1f)) { answer("approve", null) }
        if (edit != null) Choice("Edit", enabled, Modifier.weight(1f)) { edited = edit.value }
        Choice("Reject", enabled, Modifier.weight(1f)) { answer("reject", null) }
    }
}

@Composable
private fun Choice(text: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.heightIn(min = 48.dp), enabled, contentPadding = PaddingValues(4.dp)) { Text(text) }

@Composable
private fun Step(text: String, description: String, enabled: Boolean, onClick: () -> Unit) =
    OutlinedButton(onClick, Modifier.heightIn(min = 48.dp).semantics { contentDescription = description }, enabled) { Text(text) }

/** The result of each change once Monday was over (ADJ-7). */
@Composable
private fun Outcome(review: Review) {
    val groups = listOf(
        "Applied without your answer" to "automatic",
        "Approved" to "approved",
        "Rejected" to "rejected",
        "Undone" to "undone",
        "Not applied without your answer" to "not_applied",
        // Until the next sync.
        "Not answered in time" to "waiting",
    )
    groups.forEach { (title, status) ->
        val items = review.items.filter { it.status == status }
        if (items.isEmpty()) return@forEach
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
                SectionTitle(title)
                items.forEach {
                    Column {
                        val (color, direction) = it.direction()
                        Text(direction, color = color, style = MaterialTheme.typography.bodyMedium)
                        if (it.change != "recovery") Text(it.title, fontWeight = FontWeight.SemiBold)
                        Text("Before: ${it.before}")
                        Text("After: ${it.after}")
                    }
                }
            }
        }
    }
    if (review.items.isEmpty()) Dim("Nothing needed your answer that week.")
}

@Composable
private fun Earlier(id: String, title: String, content: @Composable () -> Unit) {
    var isShown by rememberSaveable(id) { mutableStateOf(false) }
    OutlinedButton({ isShown = !isShown }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(title, Modifier.weight(1f))
        BrickIcon(if (isShown) BrickIcons.up else BrickIcons.open, if (isShown) "Close" else "Open")
    }
    if (isShown) content()
}

@Composable
private fun EarlierWeek(review: Review, log: LogUi) {
    Overview(review, log)
    Outcome(review)
    review.stall?.let { stall ->
        val causes = CAUSES.filter { it.first in stall.causes.orEmpty() }.map { it.second }
        Dim("Progress was flat: ${stall.flat.joinToString(", ")}." + if (causes.isEmpty()) "" else " You chose: ${causes.joinToString(", ")}.")
    }
    Information(review)
}
