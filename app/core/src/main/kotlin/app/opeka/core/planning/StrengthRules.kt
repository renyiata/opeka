package app.opeka.core.planning

import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.WorkoutExercise
import java.time.LocalDate
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/*
 * What each strength exercise should do next week (STR-3 to STR-7, STR-10, STR-16), as the server's strength.py. It only
 * proposes: increases apply by themselves, and I approve decreases in the weekly review (STR-14). The values are P36.
 */

internal class StrengthWeek(
    val monday: LocalDate,
    /** False for a recovery, race or taper week, which counts for nothing (STR-8). */
    val isNormal: Boolean,
    val workouts: List<Pair<LocalDate, List<WorkoutExercise>>>,
    /** STR-21: its one workout had the whole body with half the sets, and still counts in full. */
    val halfSets: Boolean = false,
    /** P60: and this many fewer, because the time was short. */
    val fewerSets: Int = 0,
)

/** Of one week. The lowest one of its workouts counts (STR-7). */
internal enum class LiftResult {
    SKIPPED,
    FAILED,
    NEAR_MISS,
    DONE,
    ;

    val isFailed get() = this <= FAILED
}

/** [result]: null if the exercise wasn't done that week, which changes nothing (STR-5). [new]: null if it stays as it is. */
internal class LiftDecision(val result: LiftResult?, val new: ExerciseEntry? = null, val skippedOften: Boolean = false)

/**
 * [weeks] are all weeks up to the one that just ended, oldest first, also those without a workout. The last normal week
 * is judged. Ask only when the coming week is normal too: a recovery week keeps the weights (STR-8), and the week before
 * it is judged after it, once. [returned] has the first day after each break of 14 days or more, which starts the count
 * of failed weeks again.
 */
internal fun decide(target: ExerciseEntry, weeks: List<StrengthWeek>, rule: StrengthSteps, returned: Set<LocalDate> = emptySet()): LiftDecision {
    val normal = weeks.filter { it.isNormal }
    val results = normal.map { week -> resultOf(target, week, rule) }
    val skippedOften = results.takeLast(rule.skippedOften.ofLast).count { it == LiftResult.SKIPPED } >= rule.skippedOften.weeks
    val last = results.lastOrNull() ?: return LiftDecision(null, skippedOften = skippedOften)
    if (last == LiftResult.DONE) return LiftDecision(last, target.changed(1, rule), skippedOften)
    // The count starts again after each decrease, so only every second failed week takes a step off.
    val isDown = last.isFailed && failedInARow(normal, results, returned) % rule.failedWeeks == 0
    return LiftDecision(last, if (isDown) target.changed(-1, rule) else null, skippedOften)
}

private fun failedInARow(weeks: List<StrengthWeek>, results: List<LiftResult?>, returned: Set<LocalDate>): Int {
    var count = 0
    for ((week, result) in weeks.zip(results).asReversed()) {
        if (result != null) {
            if (!result.isFailed) break
            count++
        }
        if (returned.any { it >= week.monday && it < week.monday.plusWeeks(1) }) break
    }
    return count
}

/** One I swapped has the ID of its substitute, so it is not here and changes nothing (STR-6). */
private fun resultOf(target: ExerciseEntry, week: StrengthWeek, rule: StrengthSteps): LiftResult? {
    val sized = if (week.halfSets) target.copy(sets = max(1, halved(target.sets) - week.fewerSets)) else target
    return week.workouts.flatMap { it.second }.filter { it.exerciseId == target.id }.minOfOrNull { resultOf(sized, it, rule) }
}

private fun resultOf(target: ExerciseEntry, done: WorkoutExercise, rule: StrengthSteps): LiftResult {
    val ticked = done.sets.filter { it.done }
    if (done.skipped || ticked.isEmpty()) return LiftResult.SKIPPED
    if (ticked.size < done.targetSets) return LiftResult.FAILED
    val isTimed = done.kind == ExerciseKind.TIMED
    // Extra sets can't make it worse, so the best ones count. A blank counts as nothing done.
    val worst = ticked.map { if (isTimed) max(0, (done.targetHoldS ?: 0) - (it.holdS ?: 0)) else max(0, (done.targetReps ?: 0) - (it.reps ?: 0)) }
        .sorted().take(done.targetSets).maxOrNull() ?: 0
    if (worst > if (isTimed) rule.nearMissHoldS else rule.nearMissReps) return LiftResult.FAILED
    // Less weight or a smaller target than it has now proves nothing.
    return if (worst == 0 && done.targetSets >= target.sets && isAmountReached(target, done)) LiftResult.DONE else LiftResult.NEAR_MISS
}

private fun isAmountReached(target: ExerciseEntry, done: WorkoutExercise): Boolean = when {
    done.kind.name.lowercase() != target.kind -> false
    done.kind == ExerciseKind.WEIGHT && done.weightUnit?.label != target.weightUnit -> false
    done.kind == ExerciseKind.TIMED -> (done.targetHoldS ?: 0) >= (target.holdS ?: 0)
    (done.targetReps ?: 0) < (target.reps ?: 0) -> false
    done.kind == ExerciseKind.BODYWEIGHT -> true
    else -> done.sets.count { it.done && (it.weight ?: 0.0) >= (target.weight ?: 0.0) } >= target.sets
}

/** One step up or down. Null if it never changes, is at its limit, or its usual step isn't known. */
private fun ExerciseEntry.changed(way: Int, rule: StrengthSteps): ExerciseEntry? {
    val now = amount ?: return null
    if (step == 0.0) return null
    val size = step ?: when {
        kind == "bodyweight" -> max(1.0, floor(now * rule.step.repsPercent / 100))
        kind == "timed" -> rule.step.holdS.toDouble()
        else -> rule.step.usual(weightUnit, now) ?: return null
    }
    val new = now + way * size
    if (kind == "weight") return if (new >= 0) copy(weight = new) else null
    if (new < 1) return null
    if (kind == "timed") return copy(holdS = new.whole().toInt())
    // More than the limit, entered by me, stays.
    val limited = min(new, max(now, rule.maxReps.toDouble()))
    return if (limited == now) null else copy(reps = limited.whole().toInt())
}

/** For example 95 lb, 40 s or 14 reps. */
internal fun ExerciseEntry.amountText(value: Double) = "${value.short()} $unit"

internal val ExerciseEntry.unit get() = when (kind) {
    "weight" -> weightUnit.orEmpty()
    "timed" -> "s"
    else -> "reps"
}

internal fun ExerciseEntry.withAmount(value: Double?) = when {
    value == null -> this
    kind == "weight" -> copy(weight = value)
    kind == "timed" -> copy(holdS = value.whole().toInt())
    else -> copy(reps = value.whole().toInt())
}

/** Every week from my first strength workout to the one before [monday], oldest first. */
internal fun Book.strengthWeeks(monday: LocalDate, grows: (LocalDate) -> Boolean): List<StrengthWeek> {
    val byWeek = records.workouts.filter { it.setsJson != null && it.localDate != null && it.localDate < monday.toString() }
        .groupBy({ it.day.monday }, { it.day to it.exercises })
    // P60: also one that had only a part of the body because the time was short. It says how many sets fewer.
    val wholeBody = planned.filter { it.sport == "strength" && it.halfSets && ("+" in it.workout || it.fewerSets != null) }.associate { it.day.monday to (it.fewerSets ?: 0) }
    return generateSequence(byWeek.keys.minOrNull()) { it.plusWeeks(1) }.takeWhile { it < monday }
        .map { StrengthWeek(it, grows(it), byWeek[it].orEmpty(), it in wholeBody, wholeBody[it] ?: 0) }.toList()
}

/** STR-18: the score after each week that counts, by its Monday. The app's charts have the same in StrengthScore. */
internal fun strengthScores(weeks: List<StrengthWeek>): List<Pair<LocalDate, Double>> {
    val seen = mutableSetOf<String>()
    val last = HashMap<String, Pair<Double, Double>>()
    var score = 100.0
    val result = mutableListOf<Pair<LocalDate, Double>>()
    for (week in weeks.filter { it.isNormal }) {
        val lifted = LinkedHashMap<String, MutableList<Pair<Double, Int>>>()
        for (one in week.workouts.flatMap { it.second }) {
            val unit = one.weightUnit
            if (one.kind != ExerciseKind.WEIGHT || one.perSide || unit == null) continue
            val sets = one.sets.filter { it.done && (it.weight ?: 0.0) != 0.0 && (it.reps ?: 0) != 0 }
                .map { unit.toKilograms(checkNotNull(it.weight)) to checkNotNull(it.reps) }
            if (sets.isNotEmpty()) lifted.getOrPut(one.exerciseId) { mutableListOf() } += sets
        }
        val changes = mutableListOf<Double>()
        for ((key, sets) in lifted) {
            // The first week is ignored, the second is the baseline, and the third is the first to count.
            if (seen.add(key)) continue
            val now = sets.maxOf { (weight, reps) -> weight * (1 + reps / 30.0) } to sets.sumOf { (weight, reps) -> weight * reps }
            last.put(key, now)?.let { changes += 0.75 * (now.first / it.first - 1) + 0.25 * (now.second / it.second - 1) }
        }
        changes.averageOrNull()?.let { score *= 1 + it }
        if (last.isNotEmpty()) result += week.monday to score
    }
    return result
}

/** After the last week that was over by [day]. */
internal fun List<Pair<LocalDate, Double>>.scoreBefore(day: LocalDate): Double? = lastOrNull { it.first.plusWeeks(1) <= day }?.second
