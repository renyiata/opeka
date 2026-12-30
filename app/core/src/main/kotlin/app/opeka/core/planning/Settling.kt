package app.opeka.core.planning

import java.time.LocalDate
import kotlin.math.floor
import kotlinx.serialization.Serializable

/*
 * The first days of someone new (CAL-25, CAL-26, P59), from what they said and logged, as the server's settling.py. The
 * planner makes a plan of it.
 */

/** A workout of the first weeks that changes the next ones. */
@Serializable
data class Felt(
    /** Of the logged workout. */
    val id: String,
    val day: Day,
    val sport: String,
    /** `harder` and `much_harder` shorten the next one. `easier` ends the careful start. */
    val kind: String,
)

/** The first weeks, in the [sports] they know no value of. */
@Serializable
data class Settling(
    val since: Day,
    /** Not included. */
    val until: Day,
    val sports: List<String>,
    /** By sport, oldest first. */
    val felt: List<Felt> = emptyList(),
)

internal class Newcomer(
    /** CAL-25: only for the very first plan. */
    val opening: LocalDate?,
    val settling: Settling?,
)

/** The user stat with the sports whose value I didn't know at the first start, on that day. `none` if I knew them all. */
const val SETTLING_IN = "settling_in"

/** The user stat with the logged workout whose change to the plan I took back. */
const val SETTLING_KEPT = "settling_kept"

private val VALUES = mapOf("swim" to POOL_PACE, "bike" to FTP, "run" to EASY_PACE)

/** [started]: the Monday on which the plan begins. */
internal fun newcomer(book: Book, rules: Rules, started: LocalDate, carried: Boolean): Newcomer {
    val records = book.records
    val answer = records.history(SETTLING_IN, started).lastOrNull() ?: return Newcomer(null, null)
    val rule = rules.settlingIn?.values ?: return Newcomer(null, null)
    val since = answer.day
    val monday = since.nextMonday
    val until = monday.plusWeeks(rule.weeks.toLong())
    val opening = since.takeIf { monday == started && !carried }
    if (until <= started) return Newcomer(opening, null)
    // A value I entered meanwhile ends it. One that came after it changes nothing about these weeks.
    val unknown = answer.text.orEmpty().split(' ')
    val sports = ENDURANCE.filter { it in unknown && records.history(VALUES.getValue(it), until.minusDays(1)).isEmpty() }
    if (sports.isEmpty()) return Newcomer(opening, null)
    val kept = records.stats.filter { it.name == SETTLING_KEPT }.map { it.text }.toSet()
    val judge = Judge(rules, emptyMap(), byId(book.planned))
    val rated = records.logged(since, until).mapNotNull { judge.judge(it) }
    return Newcomer(opening, Settling(since, until, sports, sports.flatMap { felt(rule, rated, it, kept) }))
}

/** What the workouts of one sport change. Without a rating, nothing. */
private fun felt(rule: SettlingInRule, rated: List<Rated>, sport: String, kept: Set<String?>): List<Felt> {
    var easier = 0
    return rated.filter { it.sport == sport }.mapNotNull { one ->
        val difference = one.difference ?: return@mapNotNull null
        easier = if (difference < -rule.easier.difference) easier + 1 else 0
        val kind = when {
            difference > rule.muchHarder.difference -> "much_harder"
            difference > rule.harder.difference -> "harder"
            easier == rule.easier.inARow -> "easier"
            else -> return@mapNotNull null
        }
        Felt(one.row.id, one.day, sport, kind).takeIf { it.id !in kept }
    }
}

private fun Settling.asExpected(rule: SettlingInRule, sessions: List<Rated>, sport: String) = sessions.filter { one ->
    one.sport == sport && one.zone == "easy" && !one.brick && one.day >= since && one.day < until && one.difference.let { it != null && it <= rule.harder.difference }
}

/** Seconds per mile: the slowest easy run that didn't feel harder than expected. */
internal fun Settling.firstPace(rule: SettlingInRule, sessions: List<Rated>): Double? = asExpected(rule, sessions, "run").mapNotNull { it.row.pace }.maxOrNull()?.rounded()

/**
 * The FTP in whole watts, and the average power it comes from. A steady ride that feels easy is at most at the top of the
 * easy zone, so the real FTP is probably higher.
 */
internal fun Settling.firstFtp(rule: SettlingInRule, sessions: List<Rated>, power: (String) -> Double?): Pair<Int, Int>? {
    val best = floor(asExpected(rule, sessions, "bike").filter { it.row.sport == "indoor_bike" }.mapNotNull { power(it.row.id) }.maxOrNull() ?: 0.0)
    return if (best > 0) floor(best * 100 / rule.ftpFromPercent).toInt() to best.toInt() else null
}
