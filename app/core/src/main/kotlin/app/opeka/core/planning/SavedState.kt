package app.opeka.core.planning

import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** What a part of a [CoachState] is, and which one. */
data class PartKey(val kind: String, val id: String)

/**
 * A [CoachState] in small parts, because a whole season is too large for one row of a database, and a change touches few
 * of them. A later version of the app has to read what this one saved: new fields need a default value. NewRulesTest
 * reads one that is kept.
 */
object SavedState {
    private const val PLAN = "plan"
    private const val PROPOSAL = "proposal"
    private const val REVIEW = "review"
    private const val MONTH = "month"
    private const val BREAK = "break"
    private const val LIBRARY = "library"

    /** Only the parts that differ from [before], with null for removed ones. */
    fun changes(before: CoachState, after: CoachState): Map<PartKey, String?> {
        val (old, new) = parts(before) to parts(after)
        return (old.keys - new.keys).associateWith { null } + new.filter { (key, part) -> old[key] != part }.mapValues { (_, part) -> write(part) }
    }

    fun read(parts: Map<PartKey, String>): CoachState {
        fun of(kind: String) = parts.filterKeys { it.kind == kind }.mapKeys { it.key.id }.toSortedMap()
        return CoachState(
            plans = of(PLAN).values.map { WIRE.decodeFromString<PlanVersion>(it) }.sortedBy { it.firstDay },
            proposal = of(PROPOSAL).values.singleOrNull()?.let { WIRE.decodeFromString<PlanVersion>(it) },
            reviews = of(REVIEW).mapValues { WIRE.decodeFromString<StoredReview>(it.value) },
            months = of(MONTH).mapValues { WIRE.decodeFromString<Month>(it.value) },
            breaks = of(BREAK).mapValues { WIRE.decodeFromString<StoredBreak>(it.value) },
            libraries = of(LIBRARY),
        )
    }

    private fun parts(state: CoachState): Map<PartKey, Any> = buildMap {
        state.plans.forEach { put(PartKey(PLAN, it.id), it) }
        state.proposal?.let { put(PartKey(PROPOSAL, ""), it) }
        state.reviews.forEach { (id, one) -> put(PartKey(REVIEW, id), one) }
        state.months.forEach { (id, one) -> put(PartKey(MONTH, id), one) }
        state.breaks.forEach { (id, one) -> put(PartKey(BREAK, id), one) }
        state.libraries.forEach { (id, one) -> put(PartKey(LIBRARY, id), one) }
    }

    private fun write(part: Any): String = when (part) {
        is PlanVersion -> WIRE.encodeToString(part)
        is StoredReview -> WIRE.encodeToString(part)
        is Month -> WIRE.encodeToString(part)
        is StoredBreak -> WIRE.encodeToString(part)
        else -> part as String
    }
}

/** What the app shows of it, in the words of the server's answers, so that the same screens read both. */
class Shown(
    /** Null without a plan. */
    val plan: String?,
    val reviews: String,
    val months: String,
    val estimate: String,
    val wear: String,
    /** Null unless new rules wait for approval. */
    val newRules: String?,
) {
    companion object {
        /** The server leaves out what is empty only in the plan. */
        private val FULL = Json(WIRE) { encodeDefaults = true }

        fun of(coach: Coach, today: LocalDate) = Shown(
            plan = coach.season(today).takeIf { coach.state.plans.isNotEmpty() }?.let { WIRE.encodeToString(it) },
            reviews = FULL.encodeToString(coach.reviews(today)),
            months = FULL.encodeToString(coach.months().map { JsonObject(FULL.encodeToJsonElement(it.content).jsonObject + ("month" to JsonPrimitive(it.month))) }),
            estimate = FULL.encodeToString(coach.estimate(today)),
            wear = FULL.encodeToString(coach.wear()),
            newRules = coach.newRules(today)?.let { FULL.encodeToString(it) },
        )
    }
}
