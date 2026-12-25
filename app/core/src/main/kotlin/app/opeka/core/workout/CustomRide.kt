package app.opeka.core.workout

/** A step of a ride I put together myself (CUST-7). */
data class CustomStep(val minutes: Int, val percent: Int) {
    init {
        require(minutes in 1..MAX_MINUTES) { "A step lasts from 1 to $MAX_MINUTES minutes" }
        require(percent in 1..MAX_PERCENT) { "A target is from 1 to $MAX_PERCENT% of FTP" }
    }

    companion object {
        /** docs/trainer.md: the cap of TargetGuard. */
        const val MAX_PERCENT = 150
        const val MAX_MINUTES = 999
    }
}

/**
 * [id] must be new for every version of the steps: a ride keeps pointing to the ones it was ridden with.
 *
 * I don't say what each step is for, so it follows from the steps around it: easier than the one after it at the start
 * is a warm-up, easier than the one before it at the end is a cool-down, and easier than both is recovery.
 */
fun customRide(id: String, name: String, steps: List<CustomStep>): Workout {
    val roles = steps.indices.map { index ->
        val percent = steps[index].percent
        val before = steps.take(index).lastOrNull { it.percent != percent }?.percent
        val after = steps.drop(index).firstOrNull { it.percent != percent }?.percent
        val easierThanBefore = before != null && percent < before
        val easierThanAfter = after != null && percent < after
        when {
            before == null && easierThanAfter -> Role.WARMUP
            after == null && easierThanBefore -> Role.COOLDOWN
            easierThanBefore && easierThanAfter -> Role.RECOVER
            else -> Role.WORK
        }
    }
    val isSteady = roles.all { it == Role.WORK }
    return Workout(
        schema = Workout.SUPPORTED_SCHEMA,
        id = id,
        version = 1,
        name = name,
        sport = Sport.BIKE,
        steps = steps.zip(roles) { step, role ->
            SteadyPart(if (isSteady) Role.STEADY else role, step.minutes * 60, step.percent.toDouble())
        },
    )
}
