package app.opeka.core.planning

import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.serialization.Serializable

/** What this device has decided from the records: plans and reviews (SYS-24). Every change makes a new object. */
@Serializable
data class CoachState(
    /** Approved ones, oldest first. An older one keeps only the days before the next one's first day. */
    val plans: List<PlanVersion> = emptyList(),
    /** The plan that new rules would make (LIB-7). */
    val proposal: PlanVersion? = null,
    /** The weekly reviews by their Monday. */
    val reviews: Map<String, StoredReview> = emptyMap(),
    /** The monthly reviews by the Monday they were made for. */
    val months: Map<String, Month> = emptyMap(),
    /** The strength breaks by their first missed day (STR-9). */
    val breaks: Map<String, StoredBreak> = emptyMap(),
    /** The rules that a plan was made with. */
    val libraries: Map<String, String> = emptyMap(),
)

/** How a break changed the weights: before and after, by exercise (STR-9). */
@Serializable
data class StoredBreak(val percent: Double, val weights: Map<String, List<Double>>)

/** What the user still has to enter, in plain words. */
class Missing(val items: List<String>) : Exception(items.joinToString())

/** The records and the decisions made from them. Every part of the coach reads and changes them here. */
internal class Book(val records: Records, var state: CoachState, private val active: ActiveLibrary, val newId: () -> String) {
    private val libraries = HashMap<String, Library>().apply { put(active.id, active.library) }
    private var known: Pair<List<PlanVersion>, List<Planned>>? = null

    val current get() = state.plans.lastOrNull()

    fun library(id: String): Library = libraries.getOrPut(id) { WIRE.decodeFromString<Library>(state.libraries.getValue(id)) }

    val currentLibrary get() = current?.let { library(it.library) }

    /** Every planned workout of the season, each day from the plan of its time. */
    val planned: List<Planned>
        get() {
            val plans = state.plans
            known?.let { (of, found) -> if (of === plans) return found }
            return daysOf(plans).flatMap { it.workouts }.sortedBy { it.day }.also { known = plans to it }
        }

    /** The changes from the weekly reviews of this season that apply, with or without an answer (ADJ-7). */
    fun adjustments(started: LocalDate): List<Adjustment> = state.reviews.values.filter { it.monday >= started.toString() }.sortedBy { it.monday }
        .flatMap { review ->
            review.items.filter { it.exerciseId == null && it.stat == null && (it.status == "approved" || it.status == "automatic") }
                .sortedBy { it.subject }
                .map { Adjustment(LocalDate.parse(review.monday), it.sport, it.zone, it.change, it.minutes.toSortedMap().toList()) }
        }

    /** The values that came from a review. An FTP among them is no test (FTP-3). */
    val suggested: Set<String> get() = state.reviews.values.flatMap { it.items }.mapNotNull { it.statId }.toSet()

    fun review(monday: LocalDate) = state.reviews[monday.toString()]

    fun save(review: StoredReview) {
        state = state.copy(reviews = state.reviews + (review.monday to review))
    }

    /** Everything or nothing. */
    fun <T> together(change: () -> T): T {
        val before = state
        val undo = records.snapshot()
        try {
            return change()
        } catch (error: Throwable) {
            state = before
            undo()
            throw error
        }
    }

    // --- What the plan is made from ---

    /**
     * [started]: the Monday the season's plan began, once there is one. [carried]: it follows another plan. Null takes
     * what the plan already says. [follows]: the A race that plan came after.
     */
    fun inputs(today: LocalDate, rules: Rules, started: LocalDate? = null, carried: Boolean? = null, follows: Follows? = null): PlanInputs {
        val missing = mutableListOf<String>()
        val stats = records.stats.filter { it.localDate <= today.toString() }.sortedWith(compareBy({ it.localDate }, { it.id })).associateBy { it.name }
        val races = records.races.sortedWith(compareBy({ it.localDate }, { it.id }))
        val first = started ?: today.nextMonday
        val after = (if (carried == null) current?.let(Follows::of) else follows)?.let { after(it, races) }
        val goal = goal(rules, stats, races, today, first, carried ?: (current?.inputs?.goal?.carried == true), after)
        if (goal == null) missing += "your A race, or what you train for"
        if (!stats.keys.containsAll(AVAILABLE.keys)) missing += "your time to train, all four values"

        var before = lastWeek(first.minusWeeks(1))
        // The last week may have been a recovery week, so earlier ones count too (CAL-30).
        if (goal?.movedUp == true) before = (1L..4L).map { lastWeek(first.minusWeeks(it)) }.maxBy { week -> ENDURANCE.sumOf { week.minutes.getValue(it) } }
        if (after != null) {
            val full = if (goal != null && after.week.isEmpty) after.week.atLeast(Shape.firstWeek(rules, goal.level)) else after.week
            rules.afterRace?.let { before = full.share(it.values.startPercent / 100) }
        }
        // The answer has to be from the week before the start, or it says nothing about that week. A later answer
        // changes no plan.
        val said = records.history("first_week", first).lastOrNull()?.takeIf { it.localDate >= first.minusWeeks(1).toString() }
        fun hasNone() = before.isEmpty
        if (goal != null && !goal.carried) {
            if (said != null) {
                before = before.atLeast(Shape.firstWeek(rules, if (said.text == "beginner") "beginner" else goal.level))
            } else if (goal.level == "beginner" && hasNone()) {
                before = before.atLeast(Shape.firstWeek(rules, goal.level))
            }
        }
        if (hasNone()) missing += "whether you trained last week, or a swim, ride or run logged in the week before the plan starts"
        if (missing.isNotEmpty() || goal == null) throw Missing(missing)
        val new = newcomer(this, rules, first, goal.carried)
        val opening = new.opening
        return PlanInputs(
            // Until the first Monday, every new log can still change where the plan starts.
            today = maxOf(today, opening ?: first),
            races = races.map { PlannedRace(it.name, it.day, it.priority, if (it.priority == "a") Shape.distanceOf(rules, it.bikeM) else "half") },
            available = AVAILABLE.entries.associate { (name, key) -> key to (stats.getValue(name).value ?: 0.0) / 60 },
            before = before,
            poolPaceS = poolPace(stats, rules),
            started = first,
            ftpTested = records.history(FTP, today, suggested).lastOrNull()?.day,
            strengthMinutes = strengthMinutes(),
            strengthSets = if (rules.oneOfEach == null) emptyMap() else strengthSets(),
            adjustments = adjustments(first),
            rises = rises(records, first, today),
            // An injury in the taper or the race still counts.
            health = Absence(this).health(after?.fullWeek ?: opening ?: first, today),
            // Rest after a race is no break.
            aways = Absence(this).aways(backToNormal(first, after, rules), today),
            goal = goal,
            after = after,
            metricPool = (stats["pool"]?.text ?: TextUnits.YARD_POOL) != TextUnits.YARD_POOL,
            opening = opening,
            settling = new.settling,
            until = Shape.until(rules, today),
            wanted = stats["training_for"]?.text?.takeIf { goal.kind == "race" },
            trained = trained(rules, goal, races, before, today, first),
        )
    }

    /** The last full week before the taper, once it is over (CAL-28). Null if nothing was logged up to it. */
    private fun trained(rules: Rules, goal: Goal, races: List<RaceEntry>, before: TrainingWeek, today: LocalDate, started: LocalDate): After? {
        if (rules.yearAhead == null || goal.kind != "race") return null
        val raced = races.filter { it.priority == "a" && it.day >= today }.minOf { it.day }
        val made = Shape.of(rules, goal, raced, before)
        val fullWeek = made.week1.plusWeeks(made.firstTaper - 2L)
        if (fullWeek.plusWeeks(1) > today || fullWeek < started) return null
        return after(Follows(goal.distance, raced, fullWeek, started), races).takeIf { !it.week.isEmpty }
    }

    /** The last full week, or an earlier one if nothing was logged in it. */
    private fun after(follows: Follows, races: List<RaceEntry>): After {
        var monday = follows.fullWeek
        var week = lastWeek(monday)
        while (monday > follows.since && week.isEmpty) {
            monday = monday.minusWeeks(1)
            week = lastWeek(monday)
        }
        val skipped = races.any { it.notStarted == true && it.priority == "a" && it.day == follows.raced }
        return After(follows.distance, follows.raced, monday, week, skipped, runTested = records.history(RUN_THRESHOLD, follows.raced).isNotEmpty())
    }

    private val TrainingWeek.isEmpty get() = ENDURANCE.all { sessions.getValue(it) == 0 }

    fun backToNormal(started: LocalDate, after: After?, rules: Rules): LocalDate {
        val rule = rules.afterRace?.values
        return if (after == null || after.skipped || rule == null) started else started.plusWeeks(rule[after.distance].percent.size.toLong())
    }

    /**
     * A coming A race counts before the chosen goal. Without either, there is only a plan after an A race, which keeps
     * the user fit for the next one (CAL-17).
     */
    private fun goal(
        rules: Rules, stats: Map<String, StatEntry>, races: List<RaceEntry>, today: LocalDate, started: LocalDate, carried: Boolean, after: After?,
    ): Goal? {
        val usual = Goal(
            level = stats["level"]?.text ?: "intermediate",
            winter = stats["winter"]?.text?.let { it == "on" },
            south = stats["time_zone"]?.text.orEmpty().let { zone -> SOUTHERN.any { if (it.endsWith("/")) zone.startsWith(it) else zone == it } },
            carried = carried,
            // The user hasn't chosen another level since it went up (CAL-30).
            movedUp = carried && stats["level_up"]?.let { up ->
                stats["level"]?.let { it.text == up.text && it.localDate <= up.localDate } == true && up.localDate > started.minusWeeks(1).toString()
            } == true,
        )
        races.firstOrNull { it.priority == "a" && it.localDate >= today.toString() }?.let {
            val isClose = after != null && Shape.isClose(rules, after.raced, it.day)
            return usual.copy(kind = "race", distance = Shape.distanceOf(rules, it.bikeM), shortTaper = isClose)
        }
        val last = Shape.lastWeekFrom(rules, started, maxOf(today, started))
        val wanted = stats["training_for"]?.text ?: return after?.let {
            // The same distance again, as long as the user chooses nothing else (CAL-28).
            usual.copy(kind = if (rules.yearAhead == null) "between" else "distance", distance = it.distance, lastWeek = last)
        }
        if (wanted == "none") return usual.copy(kind = "none", distance = rules.withoutDate.values.noRace.distance, lastWeek = last)
        return usual.copy(kind = "distance", distance = wanted, lastWeek = last)
    }

    /** What was done in the week from this Monday (CAL-12). */
    private fun lastWeek(monday: LocalDate): TrainingWeek {
        val done = SPORTS.associateWith { mutableListOf<Double>() }
        for (one in records.workouts) {
            if (one.localDate == null || one.localDate < monday.toString() || one.localDate >= monday.plusWeeks(1).toString()) continue
            if (one.seconds > 0) done.getValue(one.plain) += one.seconds / 60
        }
        return TrainingWeek(done.mapValues { it.value.size }, done.mapValues { it.value.sum() }, done.mapValues { it.value.maxOrNull() ?: 0.0 })
    }

    /** A single logged workout must not make the start easier than the answer about last week (CAL-24). */
    private fun TrainingWeek.atLeast(first: TrainingWeek) = TrainingWeek(
        sessions.mapValues { (sport, done) -> maxOf(done, first.sessions[sport] ?: 0) },
        minutes.mapValues { (sport, done) -> maxOf(done, first.minutes[sport] ?: 0.0) },
        longest.mapValues { (sport, done) -> maxOf(done, first.longest[sport] ?: 0.0) },
    )

    /**
     * The entered pool pace, or that of the first pool swim with a distance, or the careful one of P55. It only turns
     * yards into time. The first swim counts and not the last, so the plan doesn't change after every swim.
     */
    private fun poolPace(stats: Map<String, StatEntry>, rules: Rules): Double {
        stats[POOL_PACE]?.value?.takeIf { it != 0.0 }?.let { return it }
        val swim = records.workouts.filter { it.sport == "swim" && it.water != "open_water" && (it.distanceM ?: 0.0) > 0 && (it.durationS ?: 0) > 0 && it.durationEstimated != true }
            .minWithOrNull(compareBy({ it.localDate.orEmpty() }, { it.id }))
            ?: return rules.withoutValues.values.poolPaceS
        return (checkNotNull(swim.durationS) / (checkNotNull(swim.distanceM) / METERS_PER_YARD / 100)).rounded(1)
    }

    /**
     * A strength workout takes 30 seconds per set, 2 minutes of rest between sets, and 1 more minute between exercises
     * (STR-17).
     */
    private fun strengthMinutes(): Map<String, Double> = strengthSets().mapValues { (_, sets) -> sets.sum() * 0.5 + (sets.sum() - 1) * 2 + (sets.size - 1) }

    private fun strengthSets(): Map<String, List<Int>> {
        val parts = mapOf<String, (ExerciseEntry) -> Int?>("lower" to { it.lowerPosition }, "upper_a" to { it.upperAPosition }, "upper_b" to { it.upperBPosition })
        val exercises = records.exercises.sortedBy { it.id }
        return parts.mapValues { (_, position) -> exercises.filter { position(it) != null }.map { it.sets } }.filterValues { it.isNotEmpty() }
    }

    private companion object {
        val AVAILABLE = mapOf(
            "available_weekday_morning_s" to (false to "morning"),
            "available_weekday_evening_s" to (false to "evening"),
            "available_weekend_morning_s" to (true to "morning"),
            "available_weekend_evening_s" to (true to "evening"),
        )

        /**
         * The time zones south of the equator, as on the server (CAL-22). One that ends with a slash is a whole area.
         */
        val SOUTHERN: Set<String> by lazy {
            val file = checkNotNull(Book::class.java.getResource("southern-zones.json")) { "southern-zones.json is missing" }
            WIRE.decodeFromString<Set<String>>(file.readText())
        }
    }
}

/** The A race that a plan came after, from the plan before it (CAL-17). */
internal class Follows(
    val distance: String,
    val raced: LocalDate,
    val fullWeek: LocalDate,
    /** The start of the earlier plan. */
    val since: LocalDate,
) {
    companion object {
        fun raceOf(plan: PlanVersion, rules: Rules): Follows {
            val made = Shape.of(rules, plan.inputs.goal, plan.end, null)
            return Follows(plan.inputs.goal.distance, plan.end, made.week1.plusWeeks(made.firstTaper - 2L), plan.started)
        }

        /** The race as the earlier plan stored it. */
        fun of(plan: PlanVersion): Follows? = plan.inputs.after?.let { Follows(it.distance, it.raced, it.fullWeek, it.fullWeek) }
    }
}

internal val LocalDate.nextMonday: LocalDate get() = plusDays((-weekday).mod(7).toLong())

/** The rules in this version of the app. [id] changes with every change in them. */
class ActiveLibrary(val id: String, val library: Library) {
    companion object {
        fun bundled(): ActiveLibrary {
            val library = Library.bundled()
            val hash = MessageDigest.getInstance("SHA-256").digest(library.toJson().toByteArray()).take(8).joinToString("") { "%02x".format(it) }
            return ActiveLibrary("${library.rules.version}-$hash", library)
        }
    }
}

/** What new rules would change on one day (LIB-7). */
@Serializable
data class DayChange(val day: Day, val before: List<String>, val after: List<String>)

/** [id] makes sure that exactly the changes on the screen are approved. */
@Serializable
data class NewRules(val id: String, val days: List<DayChange>)

/** The changes that new rules would make to the days from today on, as lines to read. */
data class PlanDifference(val removed: List<Planned>, val added: List<Planned>)

/**
 * Plans the season and reviews it without a server (SYS-24). It does what the server's plans.py, reviews.py, monthly.py
 * and equipment.py do, and gives the same answers: CoachTest replays whole seasons. Change both together.
 *
 * It holds everything in memory. The caller reads [state] and [Records.changes] afterwards and saves both together.
 */
class Coach(private val records: Records, state: CoachState, private val active: ActiveLibrary, newId: () -> String) {
    private val book = Book(records, state, active, newId)
    private val reviews = ReviewKeeper(book)
    val state get() = book.state

    /** What the user still has to enter for a plan. Empty if nothing is missing. */
    var missing: List<String> = emptyList()
        private set

    /** Brings the plan and the reviews up to date: after a change, and when a new day begins. */
    fun update(today: LocalDate) {
        book.together { LevelKeeper(book).update(today) }
        refresh(today)
        val changed = try {
            book.together {
                reviews.lighten(today)
                reviews.update(today)
            }
        } catch (_: Missing) {
            return
        } catch (_: CannotPlan) {
            return
        }
        if (changed) refresh(today)
        try {
            book.together { MonthKeeper(book).update(today) }
        } catch (_: Missing) {
            // For example, the race it was about is gone.
        }
        book.together { book.currentLibrary?.let { Garage(book, it.rules.rules).addChecks(today) } }
    }

    // --- The plan ---

    private fun refresh(today: LocalDate) {
        try {
            book.together { makePlan(today) }
            missing = emptyList()
        } catch (error: Missing) {
            missing = error.items
        } catch (_: CannotPlan) {
            missing = emptyList()
        }
    }

    private fun makePlan(today: LocalDate) {
        val current = book.current
        val rules = active.library.rules.rules
        if (current != null && current.inputs.goal.kind == "race" && current.end < today) {
            // The next season starts on the Monday after the race (CAL-16 to CAL-18).
            val follows = Follows.raceOf(current, book.library(current.library).rules.rules)
            approve(version(active.id, book.inputs(today, rules, current.end.plusDays(1).nextMonday, carried = true, follows = follows)))
            return
        }
        var inputs = book.inputs(today, rules, current?.started)
        if (current == null) {
            approve(version(active.id, inputs))
            return
        }
        if (inputs.goal.key != current.inputs.goal.key) {
            // Another goal or level starts a new plan on the next Monday, from the newest training (CAL-20). A plan
            // that hasn't begun yet is simply changed. So is one in the weeks after a race, because the training of
            // that time says little about the user's fitness.
            val changes = inputs.after != null &&
                (inputs.goal.kind == "between" || today < book.backToNormal(current.started, inputs.after, rules).plusWeeks(1))
            if (current.started < today && !changes) inputs = book.inputs(today, rules, today.nextMonday, carried = true)
            approve(version(active.id, inputs))
            return
        }
        var used = current
        if (!used.isFrom(inputs, PLANNER)) {
            used = version(used.library, inputs)
            approve(used, keepsProposal = true)
        }
        if (used.library == active.id) {
            book.state = book.state.copy(proposal = null)
            return
        }

        // New rules change the plan only after the user approved them (LIB-7).
        val proposal = book.state.proposal
        if (proposal != null && proposal.library == active.id && proposal.isFrom(inputs, PLANNER)) return
        val new = version(active.id, inputs)
        if (new.workouts.map { it.copy(id = "") } == used.workouts.filter { it.day >= inputs.today }.map { it.copy(id = "") }) {
            approve(new)
        } else {
            book.state = book.state.copy(proposal = new)
        }
    }

    private fun version(library: String, inputs: PlanInputs): PlanVersion {
        val year = YearPlan.of(book.library(library), inputs)
        val made = year.plan
        val started = inputs.started ?: inputs.today
        return PlanVersion(
            id = book.newId(), firstDay = inputs.today, started = started, end = year.end, library = library, inputs = inputs.withoutDay(),
            planner = PLANNER, notes = made.notes, workouts = made.workouts.map { it.copy(id = book.newId()) }, later = year.later,
        )
    }

    private fun approve(version: PlanVersion, keepsProposal: Boolean = false) {
        val plans = daysOf(book.state.plans + version)
        val used = plans.map { it.library }.toSet()
        val libraries = book.state.libraries + if (version.library == active.id) mapOf(active.id to active.library.toJson()) else emptyMap()
        book.state = book.state.copy(
            plans = plans, libraries = libraries.filterKeys { it in used }, proposal = book.state.proposal.takeIf { keepsProposal },
        )
    }

    /** What the proposal would change from [today] on. Null if there is none. */
    fun proposed(today: LocalDate): PlanDifference? {
        val new = book.state.proposal ?: return null
        fun of(version: PlanVersion) = version.workouts.filter { it.day >= today && it.day >= new.firstDay }.map { it.copy(id = "") }
        val (before, after) = of(checkNotNull(book.current)) to of(new)
        return PlanDifference(before - after.toSet(), after - before.toSet())
    }

    /** The same changes as text, by day. */
    fun newRules(today: LocalDate): NewRules? {
        val changes = proposed(today) ?: return null
        val proposal = checkNotNull(book.state.proposal)
        fun lines(of: List<Planned>, version: PlanVersion): Map<LocalDate, List<String>> {
            val writer = Writer(book.library(version.library), version.inputs.poolPaceS / 100, mutableMapOf(), version.inputs.metricPool)
            return of.groupBy({ it.day }) { row ->
                val name = if (row.sport == "race") "Race" else writer.write(row, "").joinToString(" + ") { it.name }
                listOfNotNull(
                    name, "${row.minutes} min".takeIf { row.sport != "race" }, row.part, "hard".takeIf { row.hard }, "fewer sets".takeIf { row.fewerSets != null },
                    "outdoors".takeIf { row.place == "outdoor" }, "open water".takeIf { row.place == "open_water" },
                ).joinToString(", ")
            }
        }
        val (before, after) = lines(changes.removed, checkNotNull(book.current)) to lines(changes.added, proposal)
        return NewRules(proposal.id, (before.keys + after.keys).sorted().map { DayChange(it, before[it].orEmpty(), after[it].orEmpty()) })
    }

    /** Approves the changes of new rules. [id] is the proposal that was on the screen. */
    fun approveProposal(id: String, today: LocalDate) {
        val new = book.state.proposal
        if (new == null || new.id != id) throw Refusal("The plan changed. Look at it again.")
        // Past days stay as they were.
        val from = maxOf(new.firstDay, today)
        approve(new.copy(firstDay = from, workouts = new.workouts.filter { it.day >= from }))
        update(today)
    }

    /** The plan as the app shows it. */
    fun season(today: LocalDate): SeasonOut {
        val versions = daysOf(book.state.plans)
        if (versions.isEmpty()) return SeasonOut()
        val turns = mutableMapOf<String, Int>()
        val workouts = mutableListOf<WorkoutOut>()
        for (version in versions) {
            val writer = Writer(book.library(version.library), version.inputs.poolPaceS / 100, turns, version.inputs.metricPool)
            val slots = Slots()
            version.workouts.filter { it.sport != "race" }.forEach { workouts += writer.write(it, slots.of(it)) }
        }
        val newest = versions.last()
        val library = book.library(newest.library)
        val rules = library.rules.rules
        val templates = templates(library, versions, today)
        val wanted = (workouts + templates).flatMap { it.drills }.toSet()
        val injury = rules.injury.values
        val metric = rules.metric?.values?.takeIf { newest.inputs.metricPool }
        return SeasonOut(
            reach = reach(rules, newest),
            workouts = workouts,
            started = (newest.inputs.opening ?: newest.started).toString(),
            settled = settled(rules, newest),
            breaks = breaks(rules, newest, today),
            injury = InjuryOut(injury.otherSportFrom, injury.otherSportLocations, injury.healedAtMost, injury.healedDays, injury.adviceAfterDays),
            weeks = weekLimits(rules, newest).filter { it.monday <= (newest.workouts.maxOfOrNull { one -> one.day } ?: newest.end).toString() },
            drills = (library.drills.swim.drills + library.drills.run.drills).filter { it.id in wanted }.associate { it.id to it.shown().inMeters(metric) },
            drillRules = mapOf("swim" to library.drills.swim.rules.map { rule -> metric?.let { rule.inMeters(it.swimRoundM) } ?: rule }, "run" to library.drills.run.rules),
            templates = templates,
        )
    }

    /** What the workouts of the first weeks changed, for the note on Home (CAL-26). */
    private fun settled(rules: Rules, version: PlanVersion): List<SettledOut> {
        val new = version.inputs.settling ?: return emptyList()
        val rule = rules.settlingIn?.values ?: return emptyList()
        return new.felt.mapNotNull { one ->
            val following = book.planned.filter { it.sport == one.sport && it.day > one.day && it.day < new.until }.minOfOrNull { it.day } ?: return@mapNotNull null
            val name = if (one.sport == "bike") "ride" else one.sport
            val text = if (one.kind == "easier") {
                "Your last ${rule.easier.inARow} ${name}s felt easier than expected, so your ${name}s are back to the usual time."
            } else {
                val (much, less) = if (one.kind == "much_harder") "much " to rule.muchHarder else "" to rule.harder
                val day = one.day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
                "Your $name on $day felt ${much}harder than expected, so the next one is ${less.shorterPercent.short()}% shorter."
            }
            SettledOut(one.id, one.sport, following.toString(), text)
        }
    }

    /** How far the plan can get by race day (CAL-23). Null without an A race. */
    private fun reach(rules: Rules, version: PlanVersion): ReachOut? {
        val goal = version.inputs.goal
        if (goal.kind != "race") return null
        val full = Shape.reach(Shape.of(rules, goal, version.end, null).rules)
        fun longest(sport: String) = book.planned.filter { it.day >= version.started && it.day <= version.end && !it.test }
            .maxOfOrNull { it.minutesOf(sport).whole().toInt() } ?: 0
        return ReachOut(
            distance = goal.distance, weeks = daysBetween(version.started, version.end.monday) / 7 + 1,
            leastWeeks = rules.distances.values[goal.distance].leastWeeks,
            rideMin = longest("bike"), runMin = longest("run"), fullRideMin = full.first, fullRunMin = full.second,
        )
    }

    private fun breaks(rules: Rules, version: PlanVersion, today: LocalDate): List<BreakOut> {
        val rule = rules.breaks.values
        return version.inputs.aways.mapNotNull { away ->
            val info = BreakOut("${away.sport}:${away.missed}", away.sport, away.days, away.back.toString(), emptyList())
            if (away.sport == "strength") {
                val part = rule.strength
                if (away.days < part.fromDays || today >= away.back.plusWeeks(part.weeks.toLong())) return@mapNotNull null
                return@mapNotNull info.copy(lighterPercent = if (away.isLong(rule)) part.long.lighterPercent else part.medium.lighterPercent)
            }
            val stages = away.stages(rule)
            if (!away.isReal(rule) || today >= stages.last().until) return@mapNotNull null
            val slower = away.slower(rule)
            val shown = info.copy(
                stages = stages.map { StageOut(it.start.toString(), it.until.minusDays(1).toString(), it.percent, it.easy) }, slowerPercent = slower,
            )
            if (slower == 0.0) return@mapNotNull shown
            val estimator = Estimator(rules, records)
            val usual = estimator.estimate(today, emptyMap()).total
            val less = estimator.estimate(today, emptyMap(), mapOf(away.sport to slower)).total
            if (usual == null || less == null) shown else shown.copy(expectedS = less.expectedS, slowerS = less.expectedS - usual.expectedS)
        }
    }

    /**
     * Adds every library workout, with the values of the newest planned one of its kind, or else values that suit the
     * user now.
     */
    private fun templates(library: Library, versions: List<PlanVersion>, today: LocalDate): List<WorkoutOut> {
        val newest = versions.last()
        // The values only fit the library they were chosen from.
        val last = versions.filter { it.library == newest.library }
            // A swim in the other unit is written again.
            .flatMap { version -> version.workouts.filter { it.sport != "swim" || version.inputs.metricPool == newest.inputs.metricPool } }
            .filter { it.day <= today }.associateBy { it.workout }
        val week1 = Shape.of(library.rules.rules, newest.inputs.goal, newest.end, null).week1
        val maker = Templates(library, newest.inputs.poolPaceS, maxOf(0, daysBetween(week1, today).floorDiv(7) + 1), newest.inputs.metricPool)
        val now = fitness(newest.workouts, today)
        return library.items.values.filter { it.parts.isEmpty() }.flatMap { item ->
            val found = now[item.sport].orEmpty()
            maker.of(item, last[item.id], (if (item.id in Templates.LONG) found.maxOrNull() else found.averageOrNull()) ?: 0.0)
        }
    }

    /**
     * The usual and the longest time of each sport in the last days. A sport without any goes by the current week of
     * the plan.
     */
    private fun fitness(planned: List<Planned>, today: LocalDate): Map<String, List<Double>> {
        val done = records.logged(today.minusDays(Templates.FITNESS_DAYS - 1), today.plusDays(1)).filter { it.seconds > 0 }
        // The weeks of the season after this one have the same numbers.
        val near = planned.filter { it.day <= today.plusWeeks(2) }
        val week = (near.lastOrNull { it.day <= today } ?: planned.firstOrNull())?.week
        return ENDURANCE.associateWith { sport ->
            done.filter { it.plain == sport }.map { it.seconds / 60 }.ifEmpty {
                near.filter { it.week == week && it.sport == sport && !it.test }.map { it.minutes.toDouble() }
            }
        }
    }

    // --- The rest ---

    fun estimate(today: LocalDate): Estimate = Estimator(active.library.rules.rules, records).estimate(today, book.weeklySeconds(today))

    fun reviews(today: LocalDate): List<ReviewOut> = reviews.shown(today)

    fun months(): List<MonthOut> = book.state.months.entries.sortedByDescending { it.key }.map { (key, month) ->
        MonthOut(LocalDate.parse(key).minusDays(1).toString().take(7), month)
    }

    /** The current wear, for User stats. */
    fun wear(): List<WearOut> = book.currentLibrary?.let { Garage(book, it.rules.rules).all() }.orEmpty()

    fun answer(reviewId: String, answers: List<Answer>, today: LocalDate) {
        update(today)
        book.together { reviews.answer(reviewId, answers, today) }
        update(today)
    }

    /** Saves what may explain a stall, on any day. It is only recorded (PROG-6). */
    fun explainStall(reviewId: String, causes: List<String>?) = book.together { reviews.explainStall(reviewId, causes) }

    fun answerCheck(reviewId: String, partId: String, reply: String, today: LocalDate) = book.together {
        Garage(book, checkNotNull(book.currentLibrary).rules.rules).answer(reviewId, partId, reply, today)
    }

    companion object {
        /**
         * Raise this when the planner would make another plan from the same input. Every device then makes a new one.
         */
        const val PLANNER = 3
    }
}

/** The planned time of the next 4 weeks, on average. The parts of a brick count for their own sport. */
internal fun Book.weeklySeconds(today: LocalDate): Map<String, Long> {
    val next = current?.workouts.orEmpty().filter { it.day >= today && it.day < today.plusWeeks(4) }
    return ENDURANCE.associateWith { sport -> (next.sumOf { it.minutesOf(sport) } * 60 / 4).whole() }
}

/** An answer that is not possible (any more). The message is shown to the user, and nothing is saved. */
class Refusal(message: String) : Exception(message)
