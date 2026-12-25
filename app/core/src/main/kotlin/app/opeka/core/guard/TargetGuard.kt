package app.opeka.core.guard

import app.opeka.core.ftms.PowerRange
import app.opeka.core.workout.percentOfFtpToWatts
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * A trainer target that has passed every check. Only [TargetGuard] can create one, and the trainer
 * accepts nothing else, so an unchecked target does not compile.
 */
sealed interface SafeTarget {
    val watts: Int

    /** Releases replace any waiting target and go to the front of the Bluetooth queue. */
    val isRelease: Boolean
}

// Private to this file: this is what makes TargetGuard the only source.
private data class CheckedTarget(override val watts: Int, override val isRelease: Boolean) : SafeTarget

sealed interface TargetRequest {
    /** A planned target. [easeIn] is set while ramping back after a pause, release or reconnect. */
    data class Planned(
        val percentOfFtp: Double,
        val intensity: Intensity = Intensity.AS_PLANNED,
        val easeIn: EaseIn? = null,
    ) : TargetRequest

    /** A target already in watts. Intensity does not apply. */
    data class Watts(val watts: Double) : TargetRequest

    /** Easy resistance, sent without waiting for the once-per-second limit. */
    data class Release(val watts: Double) : TargetRequest
}

/** Part of the way from [fromWatts] to the planned target: 0 is the start and 1 is the planned target. */
data class EaseIn(val fromWatts: Double, val fraction: Double)

sealed interface GuardResult {
    data class Send(val target: SafeTarget) : GuardResult

    /** The trainer already has this target. */
    data object Unchanged : GuardResult

    /** Less than a second since the last target. Ask again on the next tick. */
    data object TooSoon : GuardResult

    /** Not a usable number. The previous target stays. */
    data object Rejected : GuardResult
}

/**
 * The only route to a trainer target. Applies the checks in docs/trainer.md section 5, in that order.
 *
 * [isTest] raises the cap for planned targets to 200% (TEST-1).
 * [overCapConfirmed] is true when the rider confirmed beforehand a workout that goes
 * over 150% of FTP. It allows the planned percentages only: raising the intensity still can't
 * take a target past the cap.
 */
class TargetGuard(
    private val ftpWatts: Int,
    private val range: PowerRange = PowerRange.DEFAULT,
    private val overCapConfirmed: Boolean = false,
    private val isTest: Boolean = false,
) {
    init {
        require(ftpWatts > 0) { "FTP must be above 0" }
    }

    private var lastSentWatts: Int? = null
    private var lastSentAtMs: Long? = null

    /** A [GuardResult.Send] counts as sent. If sending then fails, call [forgetLastSent]. */
    fun check(request: TargetRequest, nowMs: Long): GuardResult {
        if (!request.isValid()) return GuardResult.Rejected

        val capWatts = percentOfFtpToWatts(capPercent(request), ftpWatts)
        val capped = toWatts(request).coerceAtMost(capWatts)
        val watts = fitToRange(capped, capWatts)

        val isRelease = request is TargetRequest.Release
        if (watts == lastSentWatts) return GuardResult.Unchanged
        val sentAt = lastSentAtMs
        if (!isRelease && sentAt != null && nowMs - sentAt < MIN_INTERVAL_MS) return GuardResult.TooSoon

        lastSentWatts = watts
        lastSentAtMs = nowMs
        return GuardResult.Send(CheckedTarget(watts, isRelease))
    }

    /**
     * Call after a reconnect, lost control or a failed command, so the same target is sent again.
     * The once-per-second limit still applies, so repeated failures can't flood the trainer.
     */
    fun forgetLastSent() {
        lastSentWatts = null
    }

    private fun TargetRequest.isValid(): Boolean = when (this) {
        is TargetRequest.Planned ->
            percentOfFtp.isUsable() &&
                (easeIn == null || (easeIn.fromWatts.isUsable() && easeIn.fraction in 0.0..1.0))
        is TargetRequest.Watts -> watts.isUsable()
        is TargetRequest.Release -> watts.isUsable()
    }

    private fun Double.isUsable() = isFinite() && this >= 0

    private fun toWatts(request: TargetRequest): Double = when (request) {
        is TargetRequest.Planned -> {
            val planned = percentOfFtpToWatts(request.percentOfFtp, ftpWatts) * request.intensity.percent / 100.0
            // Cap before easing in, so the ramp back ends at the capped target instead of reaching it early.
            val end = planned.coerceAtMost(percentOfFtpToWatts(capPercent(request), ftpWatts))
            request.easeIn?.let { it.fromWatts + (end - it.fromWatts) * it.fraction } ?: end
        }
        is TargetRequest.Watts -> request.watts
        is TargetRequest.Release -> request.watts
    }

    private fun capPercent(request: TargetRequest): Double = when {
        request !is TargetRequest.Planned -> CAP_PERCENT
        isTest -> TEST_CAP_PERCENT
        overCapConfirmed -> maxOf(CAP_PERCENT, request.percentOfFtp)
        else -> CAP_PERCENT
    }

    /** The nearest watts the trainer supports, without rounding up past the cap. */
    private fun fitToRange(watts: Double, capWatts: Double): Int {
        val min = range.minWatts
        val limited = watts.coerceIn(min.toDouble(), range.maxWatts.toDouble())
        val limit = minOf(capWatts, range.maxWatts.toDouble())
        val maxSteps = floor((limit - min) / range.stepWatts).toInt().coerceAtLeast(0)
        val steps = ((limited - min) / range.stepWatts).roundToInt().coerceAtMost(maxSteps)
        // A trainer with a negative minimum and a large step could otherwise round below 0.
        return (min + steps * range.stepWatts).coerceAtLeast(0)
    }

    companion object {
        const val CAP_PERCENT = 150.0
        const val TEST_CAP_PERCENT = 200.0
        const val MIN_INTERVAL_MS = 1_000L
    }
}
