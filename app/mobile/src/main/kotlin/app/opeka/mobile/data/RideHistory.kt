package app.opeka.mobile.data

import app.opeka.core.load.ExpectedRpe
import app.opeka.core.load.Stress
import app.opeka.core.load.bestAverage
import app.opeka.core.ride.EndReason
import app.opeka.core.ride.RideStatus
import app.opeka.core.workout.FirstTest
import app.opeka.core.workout.Workout
import app.opeka.core.workout.WorkoutStep
import java.time.Instant
import java.time.LocalDate

/** A finished ride. Null means not answered. */
data class RideSummary(
    val id: String,
    val workoutName: String,
    val startedAt: Instant,
    /** False if it was cut short. */
    val completed: Boolean,
    /** Time on the workout clock, without pauses or skipped parts. */
    val workoutMs: Long,
    /** The FTP at the time. A later change of FTP does not affect it. */
    val ftpUsed: Int,
    val rpe: Int? = null,
    val avgHr: Int? = null,
    val notes: String? = null,
    val endReason: EndReason? = null,
    /** From another device, so its samples arrive separately. */
    val samplesFollow: Boolean = false,
    /** The user chose not to upload it. */
    val onlyHere: Boolean = false,
    val rpeReason: String? = null,
    val rpeConfirmed: Boolean? = null,
    val carbsG: Int? = null,
    val fluidsMl: Int? = null,
    val sodiumMg: Int? = null,
    val fuelNotes: String? = null,
    /** The local date on which it was started. Null for rides from before the app stored it. */
    val localDate: LocalDate? = null,
    /** The planned or custom workout it was ridden for, and a copy of that. */
    val planId: String? = null,
    val planJson: String? = null,
    /** Null if it can't be read. */
    val workout: Workout? = null,
    val maxHr: Int? = null,
    /** The ride is from the ride-only tablet, and its questions still have to be answered here (SYS-21). */
    val reasonNeeded: Boolean = false,
) {
    /** Null if it was ridden by feel or as a first test: [ftpUsed] is then only what the steps are a percentage of. */
    val ftp get() = ftpUsed.takeIf { workout?.referenceWatts == null }

    val firstTest get() = FirstTest.entries.find { workout?.isTest == true && it.referenceWatts == workout.referenceWatts }

    val answers get() = RideAnswers(rpe, avgHr, notes, endReason, rpeReason, rpeConfirmed, carbsG, fluidsMl, sodiumMg, fuelNotes, maxHr)

    /**
     * The expected RPE for the part that was ridden, not for the plan. Skipped or added parts are not taken into
     * account: the ridden time is counted from the start.
     */
    val expected: ExpectedRpe? by lazy {
        // Without an FTP the steps don't say how hard it should feel (P55).
        val whole = workout?.takeIf { it.referenceWatts == null }?.expand() ?: return@lazy null
        if (completed) ExpectedRpe.of(whole) else ExpectedRpe.ofRidden(whole.upTo(workoutMs), whole)
    }

    private fun List<WorkoutStep>.upTo(ms: Long): List<WorkoutStep> {
        var left = (ms / 1000).toInt()
        return mapNotNull { step ->
            val ridden = minOf(step.seconds, left)
            left -= ridden
            step.takeIf { ridden > 0 }?.copy(seconds = ridden, toPct = step.percentAt(ridden * 1000L))
        }
    }
}

data class RideDetail(val summary: RideSummary, val samples: List<SampleRow>, val events: List<Event>) {
    data class Event(val tMs: Long, val type: String, val data: Map<String, String>)

    val awaitsSamples get() = summary.samplesFollow && samples.isEmpty()

    val averagePower: Double? = average { it.powerW?.toDouble() }
    val averageCadence: Double? = average { it.cadenceRpm }

    /** Stress and best averages of the ride (requirements section 8). Null while the samples haven't arrived. */
    fun metric(): RideMetricRow? {
        if (samples.isEmpty()) return null
        val ridden = samples.filter { it.state in CLOCK_RUNS }
        val watts = ridden.map { it.powerW?.toDouble() }
        val unbroken = unbrokenPower()
        return RideMetricRow(
            rideId = summary.id,
            formula = RideMetricRow.FORMULA,
            stress = summary.ftp?.let { Stress.fromPower(watts, it) },
            normalizedW = Stress.normalizedPower(watts),
            best1W = bestAverage(unbroken, 60),
            best5W = bestAverage(unbroken, 300),
            best20W = bestAverage(unbroken, 1200),
        )
    }

    /** Each second of the workout clock. A pause or a gap breaks a stretch, so it can't be bridged by a best average. */
    fun unbrokenPower(within: LongRange = 0..Long.MAX_VALUE): List<Double?> {
        val ridden = samples.filter { it.state in CLOCK_RUNS && it.tMs in within }
        return ridden.flatMapIndexed { index, sample ->
            val gap = index > 0 && sample.tMs - ridden[index - 1].tMs > LONGEST_STEP_MS
            if (gap) listOf(null, sample.powerW?.toDouble()) else listOf(sample.powerW?.toDouble())
        }
    }

    /** Over the seconds the workout clock ran. Seconds without a reading are left out, not counted as 0. */
    private fun average(value: (SampleRow) -> Double?): Double? = samples
        .filter { it.state in CLOCK_RUNS }
        .mapNotNull(value)
        .ifEmpty { null }
        ?.average()

    private companion object {
        /** The same limit as in the ride's graph. */
        const val LONGEST_STEP_MS = 2_500L

        val CLOCK_RUNS = listOf(
            RideStatus.RIDING,
            RideStatus.RELEASED,
            RideStatus.RECOVERING,
            RideStatus.SIGNAL_LOST,
        ).map { it.name.lowercase() }
    }
}

/** What the rider says about a ride afterwards. Every answer can be left out (LOG-5, LOG-6). */
data class RideAnswers(
    val rpe: Int? = null,
    val avgHr: Int? = null,
    val notes: String? = null,
    val reason: EndReason? = null,
    val rpeReason: String? = null,
    val rpeConfirmed: Boolean? = null,
    val carbsG: Int? = null,
    val fluidsMl: Int? = null,
    val sodiumMg: Int? = null,
    val fuelNotes: String? = null,
    val maxHr: Int? = null,
) {
    init {
        require(rpe == null || rpe in RPE_RANGE) { "RPE must be from 1 to 10" }
        require(listOfNotNull(avgHr, maxHr).all { it > 0 }) { "Heart rate must be above 0" }
    }

    companion object {
        /** The RPE scale (requirements section 7). */
        val RPE_RANGE = 1..10
    }
}
