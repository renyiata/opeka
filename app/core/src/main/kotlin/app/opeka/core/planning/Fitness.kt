package app.opeka.core.planning

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/*
 * FTP and heart rate from the logged training (FTP-1 to FTP-5, P34, P38, P39), like the server's fitness.py. These
 * values are only offered: the weekly review asks before one applies.
 */

/** Every increase of the FTP this season, also from a test, with the hard blocks finished by then (FTP-4). */
internal fun rises(records: Records, started: LocalDate, today: LocalDate): List<FtpRise> =
    records.history(FTP, today).zipWithNext().mapNotNull { (before, after) ->
        val (old, new) = (before.value ?: 0.0) to (after.value ?: 0.0)
        if (new > old && old > 0 && after.day >= started) FtpRise(after.day, old / new, finished(records, after.day, new)) else null
    }

/** The hard blocks of finished rides, newest first: in % of the FTP then, and in % of this one. */
private fun finished(records: Records, before: LocalDate, ftp: Double): List<Pair<Double, Double>> {
    val rides = records.workouts.filter {
        it.sport == "indoor_bike" && it.status == "completed" && it.workoutJson != null && it.localDate != null && it.localDate < before.toString()
    }.sortedWith(compareBy<WorkoutEntry>({ it.localDate }, { it.startedAt.orEmpty() }).reversed())
    val found = LinkedHashMap<Double, Double>()
    for (ride in rides) {
        if ((ride.ftpUsed ?: 0) == 0 || ride.isWithoutFtp || ride.wasLowered) continue
        hardBlocks(ride).sortedDescending().forEach { found.putIfAbsent(it, it * checkNotNull(ride.ftpUsed) / ftp) }
    }
    return found.toList()
}

private fun hardBlocks(ride: WorkoutEntry): Set<Double> {
    // A test is not a level that can be repeated.
    if (ride.steps.has("test")) return emptySet()
    return ridden(ride.steps).orEmpty().filter { it.role == "work" }.mapNotNull { it.pct }.toSet()
}

/** A threshold or VO2 max ride on the trainer. */
internal class HardRide(
    val day: LocalDate,
    /** Finished at full intensity, and easier than expected (RPE-4). */
    val easier: Boolean,
    /** The workout was cut short or lowered as too hard. */
    val failed: Boolean,
)

/** Calculates a new FTP in whole watts (FTP-1 to FTP-3). The [rides] since the last change, oldest first. */
internal fun newFtp(rule: FtpSteps, ftp: Double, rides: List<HardRide>): Int? {
    fun last(count: Int) = if (rides.size >= count) rides.takeLast(count) else emptyList()
    val (easier, failed) = last(rule.easierRides) to last(rule.failedRides)
    val new = when {
        failed.isNotEmpty() && failed.all { it.failed } -> ceil((ftp * (100 - rule.percent) / 100).rounded(6))
        easier.isNotEmpty() && easier.all { it.easier } -> floor((ftp * (100 + rule.percent) / 100).rounded(6))
        else -> ftp
    }
    return if (new == ftp) null else new.toInt()
}

/** One easy workout with a heart rate. [amount]: seconds per mile, or average watts. */
internal class HeartEffort(val day: LocalDate, val amount: Double, val hr: Int, val seconds: Double)

internal fun SimilarHeartRate.isSimilar(isRun: Boolean, one: HeartEffort, other: HeartEffort): Boolean {
    val near = if (isRun) runPaceS else one.amount * ridePowerPercent / 100
    // A much longer workout isn't similar, because the heart rate drifts up over time.
    return abs(one.amount - other.amount) <= near && one.seconds <= longestTimes * other.seconds
}

/**
 * How much higher the heart rate was in the week from [week], in %, or null if there is too little to compare (P38).
 * [efforts] has only one sport, from `earlier_days` before that week to its end.
 */
internal fun SimilarHeartRate.change(isRun: Boolean, efforts: List<HeartEffort>, week: LocalDate): Double? {
    val changes = efforts.filter { it.day >= week }.mapNotNull { one ->
        val same = efforts.filter { it.day < week && isSimilar(isRun, one, it) }.map { it.hr }
        if (same.size < leastEarlier) null else 100 * (one.hr / (same.sum().toDouble() / same.size) - 1)
    }
    return if (changes.size >= leastInWeek) changes.averageOrNull() else null
}
