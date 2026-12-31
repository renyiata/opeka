package app.opeka.core.planning

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * The weekly review: what last week changes in the coming ones (section 7 of the requirements, REV-1 to REV-4), like
 * the server's reviews.py. It is made as Monday begins and follows late logs until it is answered or Monday ends
 * (ADJ-7).
 */

@Serializable
data class StoredReview(
    val id: String,
    val monday: String,
    val facts: Facts = Facts(),
    val items: List<ReviewItem> = emptyList(),
    /** What may explain a stall (PROG-6). Null until the user answers. Empty if none of the causes applies. */
    val causes: List<String>? = null,
    /** The parts to check (GEAR-5). Null until the wear was looked at. */
    val checks: List<CheckOut>? = null,
)

/** The facts the review was decided from (REV-4). */
@Serializable
data class Facts(
    val trainingS: Long = 0,
    val warnings: List<String> = emptyList(),
    /** The overview, in sentences (REV-2). */
    val text: List<String> = emptyList(),
    /** The minutes of each sport in the last week and the coming one: the steps the plan takes without a review. */
    val plannedMinutes: Map<String, List<Double>> = emptyMap(),
    /** Notable workouts (REV-8). */
    val notable: List<NoteOut> = emptyList(),
    /** What was flat (PROG-4). */
    val stall: List<String> = emptyList(),
    /** Null while the trend follows the phase (WT-5). */
    val weight: WeightTrendOut? = null,
    /** Whether this review compared the sports with each other (P35). */
    val timeChecked: Boolean = false,
)

/** One change from a weekly review, also those that apply without a question (REV-4). */
@Serializable
data class ReviewItem(
    val id: String,
    /** `strength:` with the ID of the exercise, or the sport and zone. */
    val subject: String,
    val sport: String,
    val zone: String,
    /** `more`, `same`, `less`, `recovery`, `restart` or `value`, as in [Adjustment]. A strength step is `more` or `less`. */
    val change: String,
    val title: String,
    val before: String,
    val after: String,
    val reason: String,
    /**
     * `waiting`, `approved` or `rejected`. Without an answer, `automatic` or `not_applied` (ADJ-7), and `undone` if the
     * user undid an automatic one. `applied` needs no answer (STR-14, GOAL-7).
     */
    val status: String = "waiting",
    val exerciseId: String? = null,
    /** Of an exercise: weight in its own unit, seconds or reps. Of a user stat: its value. */
    val oldValue: Double? = null,
    val newValue: Double? = null,
    /** The name of the user stat it offers to change (FTP-1, FTP-2, TEST-6), or `weight_phase` for a new phase (WT-8). */
    val stat: String? = null,
    /** The user stat or weight phase that was created. */
    val statId: String? = null,
    /** Minutes by sport: the training to restart from, or what moves between sports. */
    val minutes: Map<String, Double> = emptyMap(),
    val phaseEnd: String? = null,
    val ended: EndedPhase? = null,
) {
    val isInEffect get() = status == "applied" || status == "approved" || status == "automatic"
    val isAnswered get() = status == "approved" || status == "rejected" || status == "undone"

    /** A new FTP or pace always needs approval, also a lower one (FTP-3, TEST-6). */
    val unanswered get() = if (change == "more" || change == "value" || stat != null) "not_applied" else "automatic"
}

/** The phase that a new one ended (WT-8). [removed]: it began on the same day, so it had no day left. */
@Serializable
data class EndedPhase(val id: String, val end: String, val removed: Boolean)

// --- As the app shows it ---

@Serializable
data class ReviewOut(
    val id: String,
    val monday: String,
    /** Whether answers are still possible: until the end of Monday. */
    val open: Boolean,
    /** Whether changes that applied without an answer can be undone: during their week. */
    val canUndo: Boolean,
    val trainingS: Long,
    val text: List<String>,
    /** Only the changes that need an answer. The others are recorded but not shown (REV-2, STR-14). */
    val items: List<ItemOut>,
    val notable: List<NoteOut>,
    val stall: StallOut?,
    val weight: WeightTrendOut?,
    /** Race targets that moved (GOAL-7). */
    val targets: List<TargetOut>,
    val equipment: List<CheckOut>,
)

@Serializable
data class ItemOut(
    val id: String,
    val change: String,
    val status: String,
    val title: String,
    val before: String,
    val after: String,
    val reason: String,
    val edit: EditOut?,
    val label: String?,
)

/** How a strength decrease can be edited before it is approved (ADJ-6). [most]: the current value. */
@Serializable
data class EditOut(val value: Double, val most: Double, val step: Double, val unit: String)

@Serializable
data class StallOut(val flat: List<String>, val causes: List<String>?)

@Serializable
data class TargetOut(val title: String, val before: String, val after: String, val reason: String)

/**
 * [answer]: `approve`, `reject`, or `none` to undo an earlier answer. [value]: the new value of an edited strength
 * decrease.
 */
data class Answer(val itemId: String, val answer: String, val value: Double? = null)

private const val CHANGED = "The review changed. Look at it again."

/** The most careful change comes first. */
private val SHOWN_ORDER = listOf("recovery", "restart", "less", "same", "more", "value")
private val LABELS = mapOf(
    (FTP to "more") to "▲ FTP increase",
    (FTP to "less") to "▼ FTP decrease",
    (null to "value") to "● Time moves between sports",
    (null to "restart") to "▼ Restart from what you did",
    (PHASE to "value") to "● New weight phase",
)

/** Makes, closes and answers the reviews. */
internal class ReviewKeeper(private val book: Book) {
    private val records = book.records

    // --- Changes to the records ---

    /**
     * Changes the exercise only if it still has the value the review expected. A value the user changed since then
     * stays.
     */
    private fun setAmount(exerciseId: String?, expected: Double?, value: Double?): Boolean {
        val row = records.find<ExerciseEntry>(exerciseId)?.takeIf { !it.deleted }
        if (row == null || value == null || row.amount != expected) return false
        if (value != expected) {
            val number = if (row.kind == "weight") JsonPrimitive(value) else JsonPrimitive(value.whole())
            records.save(Records.EXERCISE, row.id, JsonObject(mapOf(row.amountField to number)))
        }
        return true
    }

    private fun newestStat(name: String?) = records.stats.filter { it.name == name }.maxWithOrNull(compareBy({ it.localDate }, { it.id }))

    /** The item with the ID of the new user stat. Null if the user changed the value since. */
    private fun setStat(review: StoredReview, one: ReviewItem): ReviewItem? {
        if (one.stat == PHASE) return setPhase(review, one)
        if (newestStat(one.stat)?.value != one.oldValue) return null
        val id = book.newId()
        val fields = mapOf(
            "name" to JsonPrimitive(one.stat), "local_date" to JsonPrimitive(review.monday), "value" to JsonPrimitive(one.newValue),
            "weight_unit" to JsonNull, "text" to JsonNull, "deleted" to JsonPrimitive(false),
        )
        records.save(Records.STAT, id, JsonObject(fields))
        return one.copy(statId = id)
    }

    /** Starts a new weight phase and ends the current one the day before (WT-8). Null if the phases changed since. */
    private fun setPhase(review: StoredReview, one: ReviewItem): ReviewItem? {
        val end = checkNotNull(one.phaseEnd)
        val others = records.phases.filter { it.startDate <= end && it.endDate >= review.monday }
        if (others.size > 1 || others.any { it.startDate > review.monday }) return null
        val before = others.firstOrNull()?.let { EndedPhase(it.id, it.endDate, it.startDate == review.monday) }
        if (before != null) {
            val change = if (before.removed) "deleted" to JsonPrimitive(true) else "end_date" to JsonPrimitive(LocalDate.parse(review.monday).minusDays(1).toString())
            records.save(Records.PHASE, before.id, JsonObject(mapOf(change)))
        }
        val id = book.newId()
        val fields = mapOf(
            "kind" to JsonPrimitive(one.zone), "start_date" to JsonPrimitive(review.monday), "end_date" to JsonPrimitive(end),
            "weekly_change" to JsonNull, "weight_unit" to JsonNull, "deleted" to JsonPrimitive(false),
        )
        records.save(Records.PHASE, id, JsonObject(fields))
        return one.copy(statId = id, ended = before)
    }

    private fun dropStat(one: ReviewItem): ReviewItem {
        val gone = JsonObject(mapOf("deleted" to JsonPrimitive(true)))
        if (one.stat != PHASE) {
            records.find<StatEntry>(one.statId)?.takeIf { !it.deleted }?.let { records.save(Records.STAT, it.id, gone) }
            return one.copy(statId = null)
        }
        val dropped = one.copy(statId = null, ended = null)
        val row = records.find<PhaseEntry>(one.statId)?.takeIf { !it.deleted } ?: return dropped
        records.save(Records.PHASE, row.id, gone)
        val ended = one.ended ?: return dropped
        val before = records.find<PhaseEntry>(ended.id) ?: return dropped
        if (ended.removed) {
            records.save(Records.PHASE, before.id, JsonObject(mapOf("deleted" to JsonPrimitive(false))))
        } else if (!before.deleted && before.endDate == LocalDate.parse(row.startDate).minusDays(1).toString()) {
            records.save(Records.PHASE, before.id, JsonObject(mapOf("end_date" to JsonPrimitive(ended.end))))
        }
        return dropped
    }

    // --- Breaks ---

    /**
     * Makes weights lighter once a break is long enough, and lighter still if it lasts longer (STR-9). They stay when
     * the user is back, and grow from there. If it turns out that there was training, they return.
     */
    fun lighten(today: LocalDate) {
        val current = book.current ?: return
        val rules = checkNotNull(book.currentLibrary).rules.rules
        val rule = rules.breaks.values.strength
        val aways = book.inputs(today, rules, current.started).aways.filter { it.sport == "strength" && it.days >= rule.fromDays }.associateBy { it.missed.toString() }
        for ((missed, one) in book.state.breaks) {
            if (missed in aways) continue
            one.weights.forEach { (key, change) -> setAmount(key, change[1], change[0]) }
            book.state = book.state.copy(breaks = book.state.breaks - missed)
        }
        for ((missed, away) in aways) {
            val percent = if (away.isLong(rules.breaks.values)) rule.long.lighterPercent else rule.medium.lighterPercent
            val earlier = book.state.breaks[missed]
            if (earlier?.percent == percent) continue
            // This break was logged long after. The current weights are right.
            if (earlier == null && daysBetween(away.back, today) >= 7 * rule.weeks) continue
            val weights = LinkedHashMap(earlier?.weights.orEmpty())
            for (exercise in records.exercises) {
                val weight = exercise.weight?.takeIf { exercise.kind == "weight" && it != 0.0 } ?: continue
                val (before, now) = weights[exercise.id] ?: listOf(weight, weight)
                val wanted = before * (100 - percent) / 100
                val step = exercise.step?.takeIf { it != 0.0 } ?: rules.strength.values.step.usual(exercise.weightUnit, wanted)
                val lighter = if (step == null) wanted else floor((wanted / step).rounded(6)) * step
                if (lighter > 0 && lighter < before && setAmount(exercise.id, now, lighter)) weights[exercise.id] = listOf(before, lighter)
            }
            book.state = book.state.copy(breaks = book.state.breaks + (missed to StoredBreak(percent, weights)))
        }
    }

    // --- Making it ---

    /** Updates the review of this week. Returns whether the plan has to follow. */
    fun update(today: LocalDate): Boolean {
        val monday = today.monday
        var changed = closeEarlier(monday)
        val current = book.current
        if (current == null || monday < current.started) return changed
        val isOpen = today == monday
        val isNew = book.review(monday) == null
        // The very first one waits for a Monday, so that nothing applies without a day to answer.
        if (isNew && !isOpen && book.state.reviews.isEmpty()) return changed
        val library = checkNotNull(book.currentLibrary)
        val inputs = book.inputs(today, library.rules.rules, current.started)
        if (isNew) book.save(StoredReview(book.newId(), monday.toString()))
        val made = ReviewMaker(book, library, inputs, monday)
        if (isOpen || isNew) {
            val (facts, changes) = made.endurance()
            val (lifts, notes) = made.strength()
            store(monday, changes, isOpen)
            storeStrength(monday, lifts, made, isOpen)
            book.save(checkNotNull(book.review(monday)).copy(facts = facts.copy(text = facts.text + notes)))
            return true
        }
        changed = close(monday) || changed
        val later = ReviewMaker(book, library, book.inputs(today, library.rules.rules, inputs.started), monday)
        val (lifts, _) = later.strength()
        if (later.recovers) {
            storeStrength(monday, lifts, later, isOpen)
            return changed
        }
        // A workout that arrives later still counts for what never asks. Nothing else moves within a week.
        val known = checkNotNull(book.review(monday)).items.map { it.subject }
        storeStrength(monday, lifts.filter { it.change == "more" && it.subject !in known }, later, isOpen, onlyNew = true)
        return changed
    }

    private fun closeEarlier(monday: LocalDate): Boolean {
        val earlier = book.state.reviews.keys.filter { it < monday.toString() }
        return earlier.map { close(LocalDate.parse(it)) }.any { it }
    }

    /** A change that makes the week easier applies without an answer, and a larger step doesn't (ADJ-7). */
    private fun close(monday: LocalDate): Boolean {
        val review = checkNotNull(book.review(monday))
        if (review.items.none { it.status == "waiting" }) return false
        val items = review.items.map { one ->
            if (one.status != "waiting") return@map one
            if (one.exerciseId != null && one.unanswered == "automatic") setAmount(one.exerciseId, one.oldValue, one.newValue)
            one.copy(status = one.unanswered)
        }
        book.save(review.copy(items = items))
        return true
    }

    private fun change(monday: LocalDate, change: (List<ReviewItem>) -> List<ReviewItem>) =
        checkNotNull(book.review(monday)).let { book.save(it.copy(items = change(it.items))) }

    /** Saves the changes of the review. An answer stays as long as it is about the same change. */
    private fun store(monday: LocalDate, changes: List<ReviewItem>, isOpen: Boolean) {
        val review = checkNotNull(book.review(monday))
        val wanted = LinkedHashMap(changes.associateBy { it.subject })
        for (row in review.items.filter { it.exerciseId == null }) {
            val new = wanted.remove(row.subject)
            if (new != null && new.change == row.change && new.after == row.after) {
                change(monday) { all -> all.map { if (it.id == row.id) it.copy(reason = new.reason, before = new.before) else it } }
                continue
            }
            if (row.statId != null) {
                // The user entered another value after approving this one.
                if (newestStat(row.stat).let { it != null && it.id != row.statId }) continue
                dropStat(row)
            }
            change(monday) { all -> all.filter { it.id != row.id } }
            if (new != null) wanted[new.subject] = new
        }
        for (one in wanted.values) {
            // A race target changes no workout, so it needs no answer (GOAL-7).
            val isTarget = one.stat?.startsWith("target_") == true
            val added = one.copy(id = book.newId(), status = if (isTarget) "applied" else if (isOpen) "waiting" else one.unanswered)
            val made = if (isTarget) setStat(review, added) else added
            if (made != null) change(monday) { it + made }
        }
    }

    private fun storeStrength(monday: LocalDate, lifts: List<ReviewItem>, made: ReviewMaker, isOpen: Boolean, onlyNew: Boolean = false) {
        val wanted = LinkedHashMap(lifts.associateBy { it.subject })
        val rows = if (onlyNew) emptyList() else checkNotNull(book.review(monday)).items.filter { it.exerciseId != null }
        for (row in rows) {
            val new = wanted.remove(row.subject)
            // An amount that was edited in the answer stays too.
            val isSame = new != null && new.oldValue == row.oldValue && new.change == row.change && (new.newValue == row.newValue || row.isAnswered)
            if (isSame || row.subject in made.mine) continue
            if (row.isInEffect) setAmount(row.exerciseId, row.newValue, row.oldValue)
            change(monday) { all -> all.filter { it.id != row.id } }
            if (new != null) wanted[new.subject] = new
        }
        for (one in wanted.values) {
            val added = one.copy(id = book.newId(), status = if (one.change == "more") "applied" else if (isOpen) "waiting" else "automatic")
            change(monday) { it + added }
            if (added.isInEffect) setAmount(added.exerciseId, added.oldValue, added.newValue)
        }
    }

    // --- Showing and answering it ---

    /** Every review, the newest first. All of them can be read on any day (REV-9). */
    fun shown(today: LocalDate): List<ReviewOut> = book.state.reviews.values.sortedByDescending { it.monday }.map { review ->
        val moved = review.items.filter { it.status == "applied" && it.exerciseId == null }.sortedBy { it.title }
        val asked = review.items.filter { it.status != "applied" }
            .sortedWith(compareBy({ SHOWN_ORDER.indexOf(it.change) }, { it.exerciseId == null }, { it.title }, { it.id }))
        ReviewOut(
            id = review.id, monday = review.monday, open = review.monday == today.toString(),
            canUndo = review.monday == today.monday.toString() && today != today.monday,
            trainingS = review.facts.trainingS, text = review.facts.text,
            items = asked.map { one ->
                val label = LABELS[one.stat to one.change] ?: if (one.stat == null) null else "● New value"
                ItemOut(one.id, one.change, one.status, one.title, one.before, one.after, one.reason, editOf(one), label)
            },
            notable = review.facts.notable,
            stall = if (review.facts.stall.isEmpty()) null else StallOut(review.facts.stall, review.causes),
            weight = review.facts.weight,
            targets = moved.map { TargetOut(it.title, it.before, it.after, it.reason) },
            equipment = review.checks.orEmpty(),
        )
    }

    private fun editOf(one: ReviewItem): EditOut? {
        val row = records.find<ExerciseEntry>(one.exerciseId) ?: return null
        val (old, new) = (one.oldValue ?: return null) to (one.newValue ?: return null)
        val step = listOfNotNull(row.step, abs(old - new)).firstOrNull { it != 0.0 } ?: 1.0
        return EditOut(new, old, step, row.unit)
    }

    private fun reviewOf(id: String) = book.state.reviews.values.firstOrNull { it.id == id }

    fun explainStall(reviewId: String, causes: List<String>?) {
        val review = reviewOf(reviewId)?.takeIf { it.facts.stall.isNotEmpty() } ?: throw Refusal("There is no such stall.")
        book.save(review.copy(causes = causes?.distinct()?.sorted()))
    }

    fun answer(reviewId: String, answers: List<Answer>, today: LocalDate) {
        val review = reviewOf(reviewId) ?: throw Refusal("There is no such review.")
        val monday = LocalDate.parse(review.monday)
        for (given in answers) {
            val one = checkNotNull(book.review(monday)).items.firstOrNull { it.id == given.itemId }
            if (one == null || one.status == "applied") throw Refusal(CHANGED)
            val answered = answer(review, one, given, isOpen = today == monday, isThisWeek = today.monday == monday)
            change(monday) { all -> all.map { if (it.id == one.id) answered else it } }
        }
    }

    private fun answer(review: StoredReview, item: ReviewItem, given: Answer, isOpen: Boolean, isThisWeek: Boolean): ReviewItem {
        val isUndoing = isThisWeek && item.status == "automatic" && given.answer == "reject"
        if (!isOpen && !isUndoing) throw Refusal("This review is closed.")
        if (item.exerciseId != null && item.isInEffect) setAmount(item.exerciseId, item.newValue, item.oldValue)
        var one = dropStat(item)
        if (given.value != null && (one.exerciseId == null || given.answer != "approve")) {
            throw Refusal("Only a strength exercise has an amount to edit.")
        }
        if (given.answer == "approve" && one.stat != null) {
            one = setStat(review, one) ?: throw Refusal("You changed ${if (one.stat == PHASE) "your weight phases" else "this value"} yourself since.")
        }
        if (given.answer == "approve" && one.exerciseId != null) {
            if (given.value != null) one = edited(one, given.value)
            if (!setAmount(one.exerciseId, one.oldValue, one.newValue)) throw Refusal("You changed this exercise yourself since.")
        }
        val status = when (given.answer) {
            "approve" -> "approved"
            "reject" -> if (isOpen) "rejected" else "undone"
            else -> "waiting"
        }
        return one.copy(status = status)
    }

    private fun edited(one: ReviewItem, value: Double): ReviewItem {
        val row = records.find<ExerciseEntry>(one.exerciseId) ?: return one
        val isWhole = row.kind == "weight" || value >= 1 && value == floor(value)
        if (value < 0 || value > (one.oldValue ?: 0.0) || !isWhole) throw Refusal("The amount is not possible.")
        return one.copy(newValue = value, after = row.amountText(value))
    }
}

private class Signal(val warning: String?, val text: String)

private val SPORT = mapOf("swim" to "Swim", "bike" to "Bike", "run" to "Run", "all" to "Swim, bike and run")
private val DOING = mapOf("swim" to "swimming", "bike" to "cycling", "run" to "running", "strength" to "strength training")
private val ZONE = mapOf("tempo" to "tempo", "threshold" to "threshold", "vo2max" to "VO2 max")

/** Shown in place of a value that doesn't exist. */
private const val NONE = "not entered"

/** A strength break is at least this long (STR-4, STR-9). */
private const val LONG_BREAK_DAYS = 14

/** Decides what one review says, without changing anything. */
internal class ReviewMaker(private val book: Book, private val library: Library, private val inputs: PlanInputs, private val monday: LocalDate) {
    private val records = book.records
    private val rules = library.rules.rules
    private val started = inputs.started ?: monday
    private val lastWeek = monday.minusWeeks(1)

    /**
     * The state without what this review changes itself. Otherwise an approved recovery week would remove its own
     * reason.
     */
    private val others = inputs.copy(today = monday, adjustments = inputs.adjustments.filter { it.monday != monday })
    private val weeks = Planner(library, others)
    val recovers = inputs.adjustments.any { it.monday == monday && it.change == "recovery" }
    private val saved = book.planned
    private val progress = Progress(book, rules, inputs, monday, weeks)

    /** The exercises that the user changed after this review did. */
    val mine = mutableSetOf<String>()

    private fun plannedMinutes(week: LocalDate, sport: String) = saved.filter { it.day >= week && it.day < week.plusWeeks(1) }.sumOf { it.minutesOf(sport) }

    private fun factsOf(monday: LocalDate) = book.review(monday)?.facts ?: Facts()

    fun endurance(): Pair<Facts, List<ReviewItem>> {
        val logs = records.logged(lastWeek, monday)
        val judge = Judge(library, progress.planned)
        val normal = lastWeek.weeksBack(started).firstOrNull { weeks.grows(it) }
        val first = monday.minusDays(28)
        // As far back as the last change of the FTP, because threshold rides can be weeks apart.
        val ftp = ftp()
        val since = listOfNotNull(first, lastWeek.minusDays(rules.similarHr.values.earlierDays.toLong()), progress.stallSince(), ftp?.day).min()
        val history = records.logged(since, monday).mapNotNull { judge.judge(it) }
        val sessions = history.filter { it.day >= first }
        val (warnings, text) = signals(logs, sessions.filter { it.day >= lastWeek }, history)
        val paces = firstValues(history) + easyPace(history) + besides(warnings)
        val facts = Facts(
            trainingS = logs.sumOf { it.seconds }.whole(), warnings = warnings, text = text,
            plannedMinutes = ENDURANCE.associateWith { listOf(plannedMinutes(lastWeek, it), plannedMinutes(monday, it)) },
            notable = progress.notable(history), stall = progress.stall(history) { factsOf(it).stall.isNotEmpty() }, weight = progress.weightTrend(),
        )
        if (!weeks.grows(monday) || normal == null) return facts to paces
        // Everything else counts from the level it replaces.
        restart(normal)?.let { return facts to listOf(it) + paces }
        val change = ftpChange(ftp, history, normal, warnings.size)
        val isDue = isTimeDue(rules.timeShift.values.everyWeeks)
        val split = if (isDue) timeSplit(warnings.size, normal) else null
        return facts.copy(timeChecked = isDue) to changes(warnings.size, sessions, normal, change) + listOfNotNull(split) + paces
    }

    private fun item(subject: String, sport: String, zone: String, change: String, title: String, before: String, after: String, reason: String) =
        ReviewItem("", subject, sport, zone, change, title, before, after, reason)

    /** The weight phase and the race targets. They change no workout, so they are offered in an easier week too. */
    private fun besides(warnings: List<String>): List<ReviewItem> {
        val phase = progress.newPhase(warnings, factsOf(lastWeek).warnings)?.let {
            item(PHASE, "all", it.kind, "value", "Weight phase", it.before, it.after, it.reason).copy(stat = PHASE, phaseEnd = it.end.toString())
        }
        return listOfNotNull(phase) + progress.targets(::values).map {
            val name = "target_${it.sport}_s"
            item("stat:$name", it.sport, "", "value", "Race target, ${it.sport}", clockText(it.old), clockText(it.new), it.reason)
                .copy(oldValue = it.old, newValue = it.new, stat = name)
        }
    }

    // --- Time ---

    /**
     * Far less training than planned in 2 normal weeks in a row, without a break that already changed the plan (P42).
     */
    private fun restart(normal: LocalDate): ReviewItem? {
        val rule = rules.breaks.values.restart
        val last = normal.weeksBack(started).filter { weeks.grows(it) }.take(rule.weeks).toList()
        if (last.size < rule.weeks) return null
        if (inputs.aways.any { it.missed < normal.plusWeeks(1) && it.back > last.last() && it.days > Absence.FEW_DAYS }) return null
        if (inputs.adjustments.any { it.change == "restart" && it.monday > last.last() && it.monday < monday }) return null
        var plannedAll = 0.0
        var doneAll = 0.0
        val done = ENDURANCE.associateWith { 0.0 }.toMutableMap()
        val longest = ENDURANCE.associateWith { 0.0 }.toMutableMap()
        for (week in last) {
            val planned = plannedMinutes(week, "all")
            var real = 0.0
            for (row in records.logged(week, week.plusWeeks(1))) {
                if (row.plain !in done) continue
                val minutes = row.seconds / 60
                real += minutes
                done.merge(row.plain, minutes / last.size, Double::plus)
                longest.merge(row.plain, minutes, ::maxOf)
            }
            if (planned == 0.0 || 100 * real / planned >= rule.belowPercent) return null
            plannedAll += planned / last.size
            doneAll += real / last.size
        }
        val minutes = done.mapValues { it.value.rounded(1) } +
            mapOf("long_ride" to longest.getValue("bike").rounded(1), "long_run" to longest.getValue("run").rounded(1))
        return item(
            "all:restart", "all", "restart", "restart", "Training time", "${timeText(60 * plannedAll.rounded())} a week",
            "Restart from the ${timeText(60 * doneAll.rounded())} a week you did",
            "You did less than ${rule.belowPercent.short()}% of the planned time in ${rule.weeks} normal weeks.",
        ).copy(minutes = minutes)
    }

    /** Moves time between the sports, every 4 weeks and after a test (P35). It never applies without an answer. */
    private fun timeSplit(warnings: Int, normal: LocalDate): ReviewItem? {
        val rule = rules.timeShift.values
        val ranking = Estimator(rules, records).estimate(monday, book.weeklySeconds(monday)).ranking
        if (ranking.size < ENDURANCE.size || warnings >= rules.signals.values.warnings.noExtra) return null
        val (first, last) = ranking.first() to ranking.last()
        if (first.savedS / first.weeklyS < (1 + rule.leadPercent / 100) * last.savedS / last.weeklyS) return null
        if (first.sport == "run" && isInjured()) return null
        val weekly = listOf(first, last).associate { it.sport to plannedMinutes(normal, it.sport) }
        val moved = floor(min(weekly.getValue(last.sport) * rule.movedPercent / 100, rule.maxMinutes))
        if (moved < 1) return null
        val minutes = mapOf(first.sport to moved, last.sport to -moved)
        val change = Adjustment(monday, first.sport, "time", "value", minutes.toList())
        // Not if the sport is already as far from its milestones as allowed.
        if (planWith(change).workouts == usual.workouts) return null
        fun text(more: Double): String {
            val gains = timeText(60 * (weekly.getValue(first.sport) + more).rounded())
            val gives = timeText(60 * (weekly.getValue(last.sport) - more).rounded())
            return "${DOING.getValue(first.sport).capital()} $gains, ${DOING[last.sport]} $gives a week"
        }
        return item(
            "time", first.sport, "time", "value", "Time split", text(0.0), text(moved),
            "An hour of ${DOING[first.sport]} saves the most race time now, and an hour of ${DOING[last.sport]} the least. " +
                "It moves step by step, within the weekly limits.",
        ).copy(minutes = minutes)
    }

    private val usual by lazy { Planner(library, others).plan() }

    private fun planWith(change: Adjustment) = Planner(library, others.copy(adjustments = others.adjustments + change)).plan()

    private fun isTimeDue(every: Int): Boolean {
        if (monday.minusWeeks(every.toLong()) < started) return false
        val since = monday.minusWeeks(every - 1L).toString()
        if (book.state.reviews.values.none { it.monday >= since && it.monday < monday.toString() && it.facts.timeChecked }) return true
        // A test whose result was accepted (TIME-5).
        val suggested = book.suggested
        return records.stats.any { it.name in TESTED && it.day >= lastWeek && it.day < monday && it.id !in suggested }
    }

    // --- FTP and easy pace ---

    /** The entries without what this review changed itself, like [weeks]. */
    private fun values(name: String): List<StatEntry> = records.history(name, monday, book.review(monday)?.items.orEmpty().mapNotNull { it.statId }.toSet())

    /** The entry that last changed it. A later one with the same value starts nothing again. */
    private fun ftp(): StatEntry? = values(FTP).fold(null as StatEntry?) { found, row -> if (found == null || row.value != found.value) row else found }

    /** A new FTP, only from rides on the trainer (FTP-1 to FTP-3, P39, BIKE-3). */
    private fun ftpChange(ftp: StatEntry?, sessions: List<Rated>, normal: LocalDate, warnings: Int): ReviewItem? {
        val rule = rules.ftpSteps.values
        val old = ftp?.value ?: return null
        val rides = sessions.filter { it.row.sport == "indoor_bike" && (it.zone == "threshold" || it.zone == "vo2max") && it.day >= ftp.day }.map { one ->
            val isEasier = one.difference.let { it != null && it < -rules.weeklyTable.values.difference }
            HardRide(one.day, one.row.status == "completed" && !one.cut && isEasier, one.cut)
        }
        val new = newFtp(rule, old, rides) ?: return null
        // Without a new hard ride there is no new reason for a change.
        if (rides.last().day < normal) return null
        val isUp = new > old
        if (isUp && warnings >= rules.signals.values.warnings.noExtra) return null
        val reason = if (isUp) {
            "Your last ${rule.easierRides} threshold or VO2 max rides felt easier than expected. Hard rides restart near the watts you finished last."
        } else {
            "${rule.failedRides} threshold or VO2 max rides in a row were too hard."
        }
        return item("stat:ftp", "bike", "", if (isUp) "more" else "less", "FTP", "${old.short()} W", "$new W", reason)
            .copy(oldValue = old, newValue = new.toDouble(), stat = FTP)
    }

    private fun paceText(pace: Double) = TextUnits.of(records).let { clockText(it.runPace(pace)) + it.perLong }

    /**
     * What the first weeks say about the FTP and the easy pace (CAL-26). It is offered on two Mondays, while there is
     * no value.
     */
    private fun firstValues(sessions: List<Rated>): List<ReviewItem> {
        val new = inputs.settling ?: return emptyList()
        val rule = rules.settlingIn?.values ?: return emptyList()
        if (monday < new.until || monday > new.until.plusWeeks(1)) return emptyList()
        fun isOpen(sport: String, stat: String) = sport in new.sports && values(stat).isEmpty()
        val ftp = new.takeIf { isOpen("bike", FTP) }?.firstFtp(rule, sessions) { records.power(it)?.average }?.let { (ftp, watts) ->
            val reason = "Your strongest easy ride of the first weeks was at $watts W. This counts it as ${rule.ftpFromPercent.short()}% of your FTP, " +
                "so the estimate is careful. A test will be more exact."
            item("stat:ftp", "bike", "", "value", "FTP", NONE, "$ftp W", reason).copy(newValue = ftp.toDouble(), stat = FTP)
        }
        val pace = new.takeIf { isOpen("run", EASY_PACE) }?.firstPace(rule, sessions)?.let {
            val reason = "The slowest of your easy runs in the first weeks that didn't feel harder than expected."
            item("stat:easy_pace", "run", "", "value", "Easy run pace", NONE, paceText(it), reason).copy(newValue = it, stat = EASY_PACE)
        }
        return listOfNotNull(ftp, pace)
    }

    /** A new easy run pace (TEST-6, P40). It is offered in an easier week too, because it changes no workout. */
    private fun easyPace(sessions: List<Rated>): List<ReviewItem> {
        val last = values(EASY_PACE).lastOrNull()
        // Without an easy run pace, the first one is offered from the same runs (P55).
        val old = last?.value
        if (last != null && old == null) return emptyList()
        inputs.settling?.takeIf { last == null && "run" in it.sports }?.let { new ->
            if (monday < new.until || firstValues(sessions).any { it.stat == EASY_PACE }) return emptyList()
        }
        val rule = rules.easyRunPace.values
        val paces = sessions.filter { it.day >= monday.minusDays(rule.days.toLong()) && it.sport == "run" && it.zone == "easy" && !it.brick }.mapNotNull { it.row.pace }
        val new = (paces.averageOrNull() ?: 0.0).rounded()
        if (paces.size < rule.leastRuns || old != null && abs(new - old) < rule.leastDifferenceS) return emptyList()
        val reason = "The average of your ${paces.size} easy runs in the last ${rule.days} days."
        return listOf(
            item("stat:easy_pace", "run", "", "value", "Easy run pace", old?.let(::paceText) ?: NONE, paceText(new), reason)
                .copy(oldValue = old, newValue = new, stat = EASY_PACE),
        )
    }

    // --- The weekly table ---

    /**
     * The change and the reason for each sport and zone. [first] to [normalEnd] is the last week that built up. Later ones
     * were easier, so they can only make the result more careful (ADJ-8).
     */
    private fun fromTable(sessions: List<Rated>, first: LocalDate, normalEnd: LocalDate): Map<Pair<String, String>, Pair<String, String>> {
        val rule = rules.weeklyTable.values
        fun rpe(values: List<Rated>): String {
            val mine = values.map { checkNotNull(it.rated).toDouble() }.averageOrNull() ?: 0.0
            val planned = values.map { checkNotNull(it.expected) }.averageOrNull() ?: 0.0
            return "average RPE ${mine.rounded(1).short()}, where ${planned.rounded(1).short()} was expected"
        }

        val found = LinkedHashMap<Pair<String, String>, Pair<String, String>>()
        val keys = sessions.mapNotNull { one -> one.zone?.let { one.sport to it } }.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        for (key in keys) {
            val mine = sessions.filter { it.sport == key.first && it.zone == key.second }
            var inARow = 0
            var isCut = false
            for (one in mine) {
                inARow = if (one.cut) inARow + 1 else 0
                isCut = isCut || one.day >= first && inARow >= rule.cutAfterWorkouts
            }
            val rated = mine.filter { it.day >= first && it.difference != null }
            val (normal, later) = rated.partition { it.day < normalEnd }
            fun mean(part: List<Rated>) = part.map { checkNotNull(it.difference) }.averageOrNull() ?: 0.0
            val hard = listOf(normal, later).firstOrNull { mean(it) > rule.difference }
            if (isCut) {
                found[key] = "less" to "${rule.cutAfterWorkouts} workouts in a row were cut short or lowered as too hard."
            } else if (hard != null) {
                found[key] = "same" to "Harder than expected: ${rpe(hard)}."
            } else if (mean(normal) < -rule.difference) {
                found[key] = "more" to "Easier than expected: ${rpe(normal)}."
            }
        }
        return found
    }

    private fun changes(warnings: Int, sessions: List<Rated>, normal: LocalDate, ftp: ReviewItem?): List<ReviewItem> {
        val limits = rules.signals.values.warnings
        var found = fromTable(sessions, normal, normal.plusWeeks(1))
        // The first weeks already adapt after each workout (CAL-26).
        inputs.settling?.takeIf { monday < it.until }?.let { new -> found = found.filterKeys { it.first !in new.sports } }
        // Never both a new FTP and a larger step for the same rides.
        if (ftp?.change == "more") found = found.filter { (key, one) -> key.first != "bike" || key.second == "easy" || one.first != "more" }
        if (warnings >= limits.noExtra) found = found.filterValues { it.first != "more" }
        if (warnings >= limits.holdAll) {
            // The whole sport repeats its level, so only decreases are still of interest.
            val again = limits.recoveryWeekAfterWeeksOfHold
            val heldBefore = (1L until again).all { number -> book.review(monday.minusWeeks(number)).let { it != null && it.facts.warnings.size >= limits.holdAll } }
            found = if (heldBefore) {
                mapOf(("all" to "all") to ("recovery" to "${limits.holdAll} or more warning signs, $again weeks in a row."))
            } else {
                found.filterValues { it.first == "less" } + (("all" to "all") to ("same" to "$warnings warning signs last week."))
            }
        }
        val result = listOfNotNull(ftp) + found.mapNotNull { (key, one) ->
            val (sport, zone) = key
            val (change, reason) = one
            if (change == "more" && sport == "run" && isInjured()) return@mapNotNull null
            val (before, after) = effect(Adjustment(monday, sport, zone, change), normal) ?: return@mapNotNull null
            val title = if (change == "recovery") "Recovery week" else "${SPORT[sport]}, ${ZONE[zone] ?: "weekly time"}"
            item("$sport:$zone", sport, zone, change, title, before, after, reason)
        }
        // The most careful first, as on the page.
        return result.sortedWith(compareBy({ listOf("recovery", "less", "same", "more").indexOf(it.change) }, { it.subject }))
    }

    /** What an adjustment changes in the plan, in words. Both plans keep to all limits. Null if it changes nothing. */
    private fun effect(change: Adjustment, last: LocalDate): Pair<String, String>? {
        val new = planWith(change).workouts
        if (change.zone == "easy" || change.zone == "all") {
            fun minutes(workouts: List<Planned>) = workouts.filter { it.day >= monday && it.day < monday.plusWeeks(1) }.sumOf { it.minutesOf(change.sport) }
            val (planned, changed) = minutes(usual.workouts) to minutes(new)
            if (planned == changed) return null
            val (before, after, not) = listOf(plannedMinutes(last, change.sport), changed, planned).map { timeText(60 * it.rounded()) }
            return before to "$after, not $not"
        }
        // The next hard workout of this zone that differs.
        val made = new.associateBy { it.day to it.workout }
        val old = usual.workouts.firstOrNull { one ->
            one.sport == change.sport && !one.test && library.items[one.workout]?.adjustedZone() == change.zone &&
                made[one.day to one.workout].let { it != null && blocksText(it.steps) != blocksText(one.steps) }
        } ?: return null
        val now = saved.lastOrNull { it.workout == old.workout && it.day < monday }?.let { blocksText(it.steps) } ?: "Not done yet"
        val on = if (old.day >= monday.plusWeeks(1)) " on ${old.day.shown()}" else ""
        return now to "${blocksText(made.getValue(old.day to old.workout).steps)}$on, not ${blocksText(old.steps)}"
    }

    /** The hard blocks as text, for example "3 × 10 min at 95%". */
    private fun blocksText(steps: List<PlannedStep>): String = steps.flatMap { step ->
        val count = if (step.steps == null) "" else "${step.count} × "
        (step.steps ?: listOf(step)).filter { it.role == "work" && it.minutes != null }.map { one ->
            "$count${timeText(checkNotNull(one.minutes) * 60)}${one.pct?.let { " at ${it.short()}%" }.orEmpty()}"
        }
    }.joinToString(" + ")

    // --- The signals (P34) ---

    /** The injury counts until its rating was low enough for a week (PAIN-4). */
    private fun isInjured() = inputs.health?.spans(rules.injury.values).orEmpty().any { it.covers("growth", "run", lastWeek, monday.plusWeeks(1)) }

    /** The warnings and the overview. */
    private fun signals(logs: List<WorkoutEntry>, sessions: List<Rated>, history: List<Rated>): Pair<List<String>, List<String>> {
        val rule = rules.signals.values
        val hard = mapOf("swim" to "swims", "bike" to "rides", "run" to "runs").filterKeys { sport ->
            (sessions.filter { it.sport == sport }.mapNotNull { it.difference }.averageOrNull() ?: 0.0) > rule.rpeAboveExpected
        }.values.toList()
        val found = listOfNotNull(
            if (hard.isEmpty()) null else Signal("rpe", "Your ${hard.andText()} felt harder than expected."),
            recoverySignal(), heartRate(history), failedLifts(), weightSignal(), timeSignal(logs).takeIf { lastWeek >= started },
        )
        val usual = found.filter { it.warning == null }.map { it.text }
        val warnings = found.mapNotNull { it.warning }
        val grows = weeks.grows(monday)
        val text = found.filter { it.warning != null }.map { it.text }.toMutableList()
        inputs.aways.filter { it.back >= lastWeek && it.back < monday && it.days > Absence.FEW_DAYS }
            .forEach { text += "You are back to ${DOING[it.sport]} after ${it.days} days." }
        if (isInjured()) text += "Running doesn't increase until your injury was at 2/10 or less for a week."
        if (usual.isNotEmpty()) text += "Your ${usual.andText()} ${if (usual.size == 1) "was in its" else "were in their"} usual range."
        if (warnings.isEmpty()) {
            text += "There are no warning signs."
        } else if (grows && warnings.size >= rule.warnings.holdAll) {
            text += "With that many warning signs, nothing should increase this week."
        } else if (grows && warnings.size >= rule.warnings.noExtra) {
            text += "With ${warnings.size} warning signs, nothing takes a larger step than planned."
        }
        if (!grows) text += "This is an easier week, so the plan stays as it is."
        return warnings to text
    }

    private fun recoverySignal(): Signal? {
        val rule = rules.signals.values
        for ((name, type) in listOf("Training Readiness" to Records.READINESS, "sleep score" to Records.SLEEP)) {
            val scores = records.scoresIn(type, monday.minusDays(28), monday)
            val week = scores.filterKeys { it >= lastWeek }.values.toList()
            if (week.size < rule.leastReadings) continue
            val lower = (scores.values.toList().averageOrNull() ?: 0.0) - (week.averageOrNull() ?: 0.0)
            return if (lower >= rule.readinessPointsBelow) Signal("recovery", "Your $name was much lower than usual.") else Signal(null, name)
        }
        return null
    }

    /**
     * The warning signs from the heart rate (P34, P38). Each sport is compared only with itself, because the heart rate
     * is normally lower on the bike (TEST-7).
     */
    private fun heartRate(sessions: List<Rated>): Signal? {
        val rule = rules.similarHr.values
        val recent = sessions.filter { it.day >= lastWeek.minusDays(rule.earlierDays.toLong()) }
        val changes = listOf("runs" to "run", "rides" to "indoor_bike").mapNotNull { (name, kind) ->
            rule.change(kind == "run", progress.efforts(recent, kind), lastWeek)?.let { name to it }
        }
        val high = changes.filter { it.second >= rules.signals.values.easyHrPercentAbove }.map { it.first }
        if (high.isNotEmpty()) return Signal("heart_rate", "Your heart rate in easy ${high.andText()} was much higher than usual.")
        return if (changes.isEmpty()) null else Signal(null, "heart rate")
    }

    private fun weightSignal(): Signal? {
        val rule = rules.signals.values
        val found = records.weightsIn(monday.minusWeeks(2), monday)
        val (before, after) = found.entries.partition { it.key < lastWeek }.toList().map { part -> part.map { it.value } }
        if (minOf(before.size, after.size) < rule.leastReadings) return null
        val lost = 100 * (1 - (after.averageOrNull() ?: 0.0) / (before.averageOrNull() ?: 1.0))
        val isCutting = records.phases.any { it.kind == "cut" && it.startDate < monday.toString() && it.endDate >= lastWeek.toString() }
        if (lost > rule.weightPercentLostInWeek && !isCutting) return Signal("weight", "Your average weight fell by ${lost.fixed(1)}% in a week.")
        return Signal(null, "weight")
    }

    /**
     * A warning if less was done than planned, unless the reason was travel or lack of time, or the user removed the
     * workouts.
     */
    private fun timeSignal(logs: List<WorkoutEntry>): Signal? {
        val removed = records.planChanges.filter { it.removed }.map { it.id }.toSet()
        val skipped = java.util.IdentityHashMap<Planned, Unit>().apply { progress.planned.forEach { (id, row) -> if (id in removed) put(row, Unit) } }
        val minutes = saved.filter { it.sport != "race" && it.day >= lastWeek && it.day < monday && it !in skipped.keys }.sumOf { it.minutes }
        if (minutes == 0 || logs.any { it.endReason == "time" } || records.isAway(lastWeek, monday)) return null
        val done = logs.sumOf { it.seconds } / 60
        val rule = rules.signals.values.donePercentBelow
        return if (100 * done / minutes < rule) Signal("time", "You did less than ${rule.short()}% of the planned time.") else null
    }

    // --- Strength ---

    private fun strengthWeeks() = book.strengthWeeks(monday, weeks::grows)

    /** The first day after each long break, counted from the first planned strength workout that was missed. */
    private fun returned(weeks: List<StrengthWeek>): Set<LocalDate> {
        val due = saved.filter { it.sport == "strength" && this.weeks.grows(it.day.monday) }.map { it.day }
        return weeks.flatMap { week -> week.workouts.map { it.first } }.distinct().sorted().zipWithNext().mapNotNull { (before, after) ->
            val missed = due.filter { it > before && it < after }.minOrNull()
            after.takeIf { missed != null && daysBetween(missed, after) >= LONG_BREAK_DAYS }
        }.toSet()
    }

    /**
     * Changes of the strength exercises, with notes (STR-14). In a recovery week the weights stay (STR-8), and the week
     * before it is judged after it.
     */
    fun strength(): Pair<List<ReviewItem>, List<String>> {
        val done = strengthWeeks()
        val returned = returned(done)
        val applied = book.review(monday)?.items.orEmpty().filter { it.exerciseId != null }.associateBy { it.exerciseId }
        val decisions = records.exercises.sortedWith(compareBy({ it.name }, { it.id })).mapNotNull { row ->
            val earlier = applied[row.id]
            if (earlier != null && row.amount != (if (earlier.isInEffect) earlier.newValue else earlier.oldValue)) {
                mine += earlier.subject
                return@mapNotNull null
            }
            val target = row.withAmount(earlier?.oldValue)
            target to decide(target, done, rules.strength.values, returned)
        }
        val often = decisions.filter { it.second.skippedOften }.map { it.first.name }
        val notes = if (often.isEmpty()) emptyList() else listOf("You often skip ${often.andText()}. Consider fewer sets or fewer exercises.")
        if (recovers || !weeks.grows(monday)) return emptyList<ReviewItem>() to notes
        return decisions.mapNotNull { (target, decision) ->
            val old = target.amount ?: return@mapNotNull null
            val new = decision.new?.amount ?: return@mapNotNull null
            item(
                "strength:${target.id}", "strength", "", if (new > old) "more" else "less", "Strength, ${target.name}",
                target.amountText(old), target.amountText(new), why(decision, target),
            ).copy(exerciseId = target.id, oldValue = old, newValue = new)
        } to notes
    }

    private fun why(decision: LiftDecision, target: ExerciseEntry): String {
        if (decision.result == LiftResult.DONE) return "Every set and rep done."
        val rule = rules.strength.values
        val short = if (target.kind == "timed") "${rule.nearMissHoldS} seconds" else "${rule.nearMissReps} reps"
        return "Skipped, or more than $short short, ${rule.failedWeeks} weeks in a row."
    }

    /** The warning sign from failed strength exercises. A skipped one counts as failed (STR-16). */
    private fun failedLifts(): Signal? {
        if (!weeks.grows(lastWeek)) return null
        val week = strengthWeeks().filter { it.monday == lastWeek }
        if (week.isEmpty()) return null
        val judged = records.exercises.mapNotNull { decide(it, week, rules.strength.values).result }
        if (judged.isEmpty() || 100.0 * judged.count { it.isFailed } / judged.size < rules.signals.values.failedExercisesPercent) return null
        return Signal("strength", "Half or more of your strength exercises failed.")
    }

    private companion object {
        val TESTED = setOf(FTP, RUN_THRESHOLD, SWIM_THRESHOLD)
    }
}
