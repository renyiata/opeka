package app.opeka.core.ride

import app.opeka.core.ftms.Readings
import app.opeka.core.guard.TargetGuard
import app.opeka.core.workout.Role
import app.opeka.core.workout.WorkoutStep
import app.opeka.core.workout.percentOfFtpToWatts

enum class RideStatus {
    CONNECTING,
    CONTROL_REFUSED,
    READY,
    RIDING,
    RELEASED,
    RECOVERING,
    PAUSED_BY_RIDER,
    PAUSED,
    SIGNAL_LOST,
    RECONNECTING,
    WAITING_FOR_PEDALING,
    COUNTDOWN,

    /** The ride is over but not yet saved and disconnected. */
    FINISHING,
    FINISHED,
}

enum class TrainerProblem { START_REFUSED, TARGET_REJECTED, TARGET_FAILED, TARGETS_NOT_SUPPORTED, NOT_RELEASED_AT_END }

/** Everything a ride screen shows (RIDE-3). */
data class RideState(
    val workoutName: String,
    val status: RideStatus = RideStatus.CONNECTING,
    val started: Boolean = false,
    val paused: Boolean = false,
    val readings: Readings? = null,
    /** The FTP this ride started with. */
    val ftpWatts: Int? = null,
    /** Every step in riding order, for the workout profile. */
    val steps: List<WorkoutStep> = emptyList(),
    /** How long each step is: as ridden for those done, as planned for those ahead. */
    val stepsMs: List<Long> = emptyList(),
    /** Equal to the number of steps once the workout is over. */
    val stepIndex: Int = 0,
    /** How much of the current step is done, from 0 to 1. */
    val stepFraction: Double = 0.0,
    val step: WorkoutStep? = null,
    val nextStep: WorkoutStep? = null,
    val stepLeftMs: Long = 0,
    val workoutMs: Long = 0,
    val workoutLeftMs: Long = 0,
    /** The same position in full, for the road of the 3D view (VIEW-5). */
    val position: WorkoutPosition? = null,
    /** False before the start, in a pause, while the trainer is away, and after the end. */
    val clockRuns: Boolean = false,
    /** The planned target after the intensity adjustment, before any release or ramp back. */
    val plannedWatts: Double? = null,
    /** The last target sent to the trainer. */
    val sentWatts: Int? = null,
    val intensityPercent: Int = 100,
    /** Two releases in this step: offer to lower the intensity by 5%. */
    val offerLowerIntensity: Boolean = false,
    /** The trainer has been gone for 2 minutes: offer to keep trying, continue without it, or finish. */
    val offerTrainerChoices: Boolean = false,
    val withoutTrainer: Boolean = false,
    val countdownSeconds: Int? = null,
    val supportsPowerTarget: Boolean? = null,
    val shortPackets: Int = 0,
    val problem: TrainerProblem? = null,
    /** Saving fails at the moment. Nothing is lost while the app stays open. */
    val savingFails: Boolean = false,
    /** Set when the ride is over: true if the workout reached its end, false if it was cut short. */
    val completed: Boolean? = null,
    /** The rider sets the power. [ftpWatts] is then only a reference and not an FTP (P55). */
    val byFeel: Boolean = false,
    /** False if [ftpWatts] is only a reference, so no percentage of it may be shown as one of FTP. */
    val hasFtp: Boolean = true,
) {
    /** The planned target as % of FTP, after the intensity adjustment. */
    val plannedPercent: Double? get() = ftpWatts?.takeIf { hasFtp }?.let { ftp -> plannedWatts?.let { it * 100.0 / ftp } }

    val isTest: Boolean get() = steps.any { it.role == Role.TEST }

    /** In the ramp of a test, where the only choice is to stop. */
    val inRamp: Boolean get() = step?.role == Role.TEST

    /** What a step's percentage means in watts at the current intensity. */
    fun wattsFor(percent: Double): Double? = ftpWatts?.let { plannedWatts(percent, it, intensityPercent, isTest, byFeel) }
}

/** The planned target in watts, with the intensity adjustment and the cap that [TargetGuard] applies. */
internal fun plannedWatts(percent: Double, ftpWatts: Int, intensityPercent: Int, isTest: Boolean, byFeel: Boolean): Double =
    (if (byFeel) percentOfFtpToWatts(percentByFeel(percent, intensityPercent), ftpWatts) else percentOfFtpToWatts(percent, ftpWatts) * intensityPercent / 100.0)
        .coerceAtMost(percentOfFtpToWatts(if (isTest) TargetGuard.TEST_CAP_PERCENT else TargetGuard.CAP_PERCENT, ftpWatts))

/** By feel, each step adds the same watts instead of a share of the target (P55). */
internal fun percentByFeel(percent: Double, intensityPercent: Int): Double = (percent + intensityPercent - 100).coerceAtLeast(0.0)
