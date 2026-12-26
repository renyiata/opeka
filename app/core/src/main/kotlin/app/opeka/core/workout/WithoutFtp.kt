package app.opeka.core.workout

/**
 * Rides for someone who doesn't know their FTP yet (P55). Their percentages are of a fixed [Workout.referenceWatts], so
 * the caps of TargetGuard hold as for any other ride: 150% by feel and 200% in a test.
 */
enum class FirstTest(val title: String, val referenceWatts: Int) {
    /** 50 W and 10 W more each minute, to at most 200 W. */
    GENTLE("First FTP test, gentle", 100),

    /** 100 W and 20 W more each minute, to at most 400 W. */
    STANDARD("First FTP test, standard", 200),
    ;

    val startWatts get() = referenceWatts * START_PERCENT / 100
    val stepWatts get() = referenceWatts * STEP_PERCENT / 100
    val mostWatts get() = referenceWatts * MOST_PERCENT / 100

    /** [id] must be new for every ride. */
    fun workout(id: String) = Workout(
        schema = Workout.SUPPORTED_SCHEMA,
        id = id,
        version = 1,
        name = title,
        sport = Sport.BIKE,
        steps = listOf(SteadyPart(Role.WARMUP, EASY_S, START_PERCENT.toDouble())) +
            (START_PERCENT..MOST_PERCENT step STEP_PERCENT).map { SteadyPart(Role.TEST, 60, it.toDouble()) } +
            SteadyPart(Role.COOLDOWN, EASY_S, START_PERCENT.toDouble()),
        referenceWatts = referenceWatts,
    )

    companion object {
        /** As in P4. */
        const val FTP_PERCENT_OF_BEST_MINUTE = 75.0

        /** Warm-up and cool-down, as in P4. */
        private const val EASY_S = 600
        private const val START_PERCENT = 50
        private const val STEP_PERCENT = 10
        private const val MOST_PERCENT = 200
    }
}

/** The rider sets the power while riding, in steps of 5 W from 50 W up to 150 W. */
object ByFeel {
    const val REFERENCE_WATTS = 100
    const val START_WATTS = 50
    const val STEP_WATTS = 5
    const val MOST_WATTS = 150

    /** As long as [planned]. Its targets are left out: they are percentages of an FTP that nobody knows. */
    fun of(planned: Workout, id: String) = Workout(
        schema = Workout.SUPPORTED_SCHEMA,
        id = id,
        version = 1,
        name = planned.name,
        sport = Sport.BIKE,
        steps = listOf(SteadyPart(Role.STEADY, planned.expand().sumOf { it.seconds }, START_WATTS.toDouble())),
        referenceWatts = REFERENCE_WATTS,
    )
}

/** Per 100 yd, until I enter a pool pace or log a pool swim with a distance (P55). It only turns a distance into time. */
const val USUAL_POOL_PACE_S = 180
