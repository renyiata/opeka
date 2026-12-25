package app.opeka.core.ride

import app.opeka.core.workout.WorkoutStep
import kotlinx.serialization.Serializable

/** Where the ride is in its workout. Saved every second, so it must hold all that is needed to go on (RIDE-7). */
@Serializable
data class WorkoutPosition(
    /** Equal to the number of steps once the workout is over. */
    val stepIndex: Int,
    val stepElapsedMs: Long,
    /** Longer than planned after an extension. */
    val stepDurationMs: Long,
    /** The target follows a line from this point to the end of the step. An extension starts a new line. */
    val lineFromMs: Long,
    val lineFromPct: Double,
    /** How long the workout clock has run. It leaves out pauses and the parts skipped. */
    val workoutMs: Long,
    /** How long each step before this one really took. Missing for rides from before app version 0.7. */
    val doneStepsMs: List<Long> = emptyList(),
)

/** Moves through the steps of a workout (RIDE-2, RIDE-4). The caller decides when the clock runs. */
class WorkoutClock(val steps: List<WorkoutStep>, resumeAt: WorkoutPosition? = null) {
    init {
        require(steps.isNotEmpty()) { "The workout has no steps" }
        require(resumeAt == null || resumeAt.stepIndex in 0..steps.size) { "The saved step does not exist" }
    }

    var position: WorkoutPosition = resumeAt ?: startOf(0, workoutMs = 0)
        private set

    val isOver: Boolean get() = position.stepIndex >= steps.size
    val step: WorkoutStep? get() = steps.getOrNull(position.stepIndex)
    val nextStep: WorkoutStep? get() = steps.getOrNull(position.stepIndex + 1)

    /** How much of the current step is done, from 0 to 1. An extension makes it smaller. */
    val stepFraction: Double
        get() = if (position.stepDurationMs == 0L) 0.0 else position.stepElapsedMs / position.stepDurationMs.toDouble()
    val stepLeftMs: Long get() = position.stepDurationMs - position.stepElapsedMs
    val workoutLeftMs: Long get() = stepLeftMs + steps.drop(position.stepIndex + 1).sumOf { it.seconds * 1000L }

    /** How long each step is: as ridden for those done, as planned for those ahead. */
    val stepsMs: List<Long>
        get() = steps.mapIndexed { index, step ->
            if (index == position.stepIndex) position.stepDurationMs else position.doneStepsMs.getOrNull(index) ?: (step.seconds * 1000L)
        }

    /** Planned % of FTP now, before any intensity adjustment. Null once the workout is over. */
    val percent: Double?
        get() {
            val end = step?.toPct ?: return null
            val lineMs = position.stepDurationMs - position.lineFromMs
            if (lineMs <= 0) return end
            val fraction = ((position.stepElapsedMs - position.lineFromMs) / lineMs.toDouble()).coerceIn(0.0, 1.0)
            return position.lineFromPct + (end - position.lineFromPct) * fraction
        }

    /** Time past the end of a step counts toward the next one. */
    fun advance(ms: Long) {
        require(ms >= 0) { "The clock cannot go back" }
        var left = ms
        while (!isOver && left >= stepLeftMs) {
            left -= stepLeftMs
            position = startOf(position.stepIndex + 1, position.workoutMs + stepLeftMs, doneWith(position.stepDurationMs))
        }
        if (!isOver) {
            position = position.copy(
                stepElapsedMs = position.stepElapsedMs + left,
                workoutMs = position.workoutMs + left,
            )
        }
    }

    fun skip() {
        if (!isOver) position = startOf(position.stepIndex + 1, position.workoutMs, doneWith(position.stepElapsedMs))
    }

    /** Adds a minute. The rest of a ramp is spread over the time now left, so the target never jumps. */
    fun extend() {
        val now = percent ?: return
        position = position.copy(
            stepDurationMs = position.stepDurationMs + EXTENSION_MS,
            lineFromMs = position.stepElapsedMs,
            lineFromPct = now,
        )
    }

    /** Stays empty for a ride that began in an older version, because its first steps are unknown. */
    private fun doneWith(ms: Long) = if (position.doneStepsMs.size == position.stepIndex) position.doneStepsMs + ms else emptyList()

    private fun startOf(index: Int, workoutMs: Long, doneStepsMs: List<Long> = emptyList()): WorkoutPosition {
        val step = steps.getOrNull(index)
        return WorkoutPosition(
            stepIndex = index,
            stepElapsedMs = 0,
            stepDurationMs = (step?.seconds ?: 0) * 1000L,
            lineFromMs = 0,
            lineFromPct = step?.fromPct ?: 0.0,
            workoutMs = workoutMs,
            doneStepsMs = doneStepsMs,
        )
    }

    companion object {
        const val EXTENSION_MS = 60_000L
    }
}
