package app.opeka.core.planning

import java.time.LocalDate
import java.util.IdentityHashMap

/** Reads injuries, illnesses and breaks from the logs (LOG-4, LOG-6, RPE-7), like the server's absence.py. */
internal class Absence(private val book: Book) {
    private val records = book.records

    /** Null if there was none. What began before the season counts as over. */
    fun health(started: LocalDate, today: LocalDate): Health? {
        val marks = records.health.filter { it.kind != "travel" && it.startDate >= started.toString() && it.startDate <= today.toString() }
            .sortedWith(compareBy({ it.startDate }, { it.id }))
        val belongs = HashMap<String, MutableList<Pair<String, LocalDate>>>()
        val open = mutableListOf<Stop>()
        for ((kind, sport, day) in stops(started)) {
            val mark = markFor(marks, kind, day)
            if (mark == null) {
                open += Stop(sport, day, if (kind == "illness") "your illness" else "your injury")
            } else {
                belongs.getOrPut(mark.id) { mutableListOf() } += sport to day
            }
        }
        if (marks.isEmpty() && open.isEmpty()) return null
        val injuries = marks.filter { it.kind != "illness" }.map { mark ->
            Injury(nameOf(mark), mark.location, ratings(mark).toList(), belongs[mark.id].orEmpty(), mark.clearedOn?.let(LocalDate::parse))
        }
        val illnesses = marks.filter { it.kind == "illness" }.map { mark ->
            Illness(LocalDate.parse(mark.startDate), mark.endDate?.let(LocalDate::parse), mark.fever == true, mark.clearedOn?.let(LocalDate::parse))
        }
        return Health(injuries, illnesses, open, today.monday.plusWeeks(OPEN_WEEKS))
    }

    /** The ratings of an injury, by day. The later one of a day counts. */
    fun ratings(mark: HealthEntry, until: LocalDate? = null): Map<LocalDate, Int> {
        val found = java.util.TreeMap<LocalDate, Int>()
        mark.severity?.let { found[LocalDate.parse(mark.startDate)] = it }
        records.checks.filter { it.injuryId == mark.id && (until == null || it.localDate < until.toString()) }
            .sortedWith(compareBy({ it.localDate }, { it.id })).forEach { found[LocalDate.parse(it.localDate)] = it.severity }
        return found
    }

    private fun nameOf(mark: HealthEntry): String {
        if (mark.location == null || mark.location == "other") return "your injury"
        return "your ${if (mark.side == "left" || mark.side == "right") "${mark.side} " else ""}${mark.location}"
    }

    /** The kind, sport and day of every workout that was cut short, or rated far too hard, for an injury or illness. */
    private fun stops(started: LocalDate): List<Triple<String, String, LocalDate>> = records.workouts.mapNotNull { row ->
        val reasons = setOf(row.endReason, row.rpeReason)
        val kind = if ("pain" in reasons || "injury" in reasons) "injury" else if ("illness" in reasons) "illness" else null
        if (kind == null || row.localDate == null || row.localDate < started.toString() || row.sport == "strength") null else Triple(kind, row.plain, row.day)
    }.sortedWith(compareBy({ it.third }, { it.second }, { it.first }))

    /** The newest one that had begun by then, or else the first one logged after it. */
    private fun markFor(marks: List<HealthEntry>, kind: String, day: LocalDate): HealthEntry? {
        val mine = marks.filter { it.kind == kind }
        return mine.lastOrNull { it.startDate <= day.toString() } ?: mine.firstOrNull { it.startDate > day.toString() }
    }

    /** Every break of the season, by sport. An open break is counted as if training restarted today. */
    fun aways(started: LocalDate, today: LocalDate): List<Away> {
        val planned = plannedDays(started, today)
        val done = SPORTS.associateWith { sortedSetOf(today) }
        records.workouts.filter { it.localDate != null && it.localDate <= today.toString() }.forEach { done.getValue(it.plain) += it.day }
        return SPORTS.flatMap { sport ->
            // Without a workout before it, there is no training to return to.
            done.getValue(sport).zipWithNext().mapNotNull { (before, after) ->
                val missed = planned.getValue(sport).filter { it > before && it < after }
                val first = missed.firstOrNull() ?: return@mapNotNull null
                if (daysBetween(first, after) > FEW_DAYS || missed.size > 1) Away(sport, first, after) else null
            }
        }
    }

    /** A removed workout was not missed, and a moved one was due on its new day. A replaced one was missed. */
    private fun plannedDays(started: LocalDate, today: LocalDate): Map<String, Set<LocalDate>> {
        val days = SPORTS.associateWith { sortedSetOf<LocalDate>() }
        for ((row, day) in book.due()) {
            if (day < started || day >= today) continue
            (if (row.sport == "brick") listOf("bike", "run") else listOf(row.sport)).forEach { days.getValue(it) += day }
        }
        return days
    }

    companion object {
        /** One missed workout within these days is no break (ADJ-7). P42 has the same limit for the volume. */
        const val FEW_DAYS = 5
        private const val OPEN_WEEKS = 2L
    }
}

/** Every planned workout on the day it was moved to, without the removed ones. */
internal fun Book.due(): List<Pair<Planned, LocalDate>> {
    val changes = records.planChanges.associateBy { it.id }
    val ids = IdentityHashMap<Planned, MutableList<String>>()
    byId(planned).forEach { (id, row) -> ids.getOrPut(row) { mutableListOf() } += id }
    return planned.mapNotNull { row ->
        val mine = ids[row]?.mapNotNull { changes[it] } ?: return@mapNotNull null
        if (mine.any { it.removed }) null else row to (mine.firstNotNullOfOrNull { it.localDate }?.let(LocalDate::parse) ?: row.day)
    }
}
