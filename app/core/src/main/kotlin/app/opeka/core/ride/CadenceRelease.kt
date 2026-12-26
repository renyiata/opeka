package app.opeka.core.ride

/**
 * Decides when to release resistance, ramp back and pause (RIDE-6, docs/trainer.md section 6).
 *
 * It only decides. The ride engine sets the targets, runs the clock and records the events.
 * Call [tick] at least once per second with fresh readings. A stale reading is null, not zero.
 */
class CadenceRelease(startedAtMs: Long) {
    enum class State { NORMAL, RELEASED, RECOVERING, PAUSED }

    private data class CadenceAt(val rpm: Double, val atMs: Long)

    var state: State = State.NORMAL
        private set

    /** True if the rider tapped Pause. That pause ends only when Resume is tapped. */
    var pausedByRider: Boolean = false
        private set

    var releasesInStep: Int = 0
        private set

    /** After two releases in one step, offer to lower the intensity. Never lower it automatically. */
    val shouldOfferLowerIntensity: Boolean get() = releasesInStep >= RELEASES_BEFORE_OFFER

    private var graceFromMs = startedAtMs
    private var graceMs = GRACE_MS
    private var recoveringFromMs = startedAtMs
    private var rampMs = RAMP_BACK_MS
    private val lowCadence = HeldFor()
    private val spinning = HeldFor()
    private val stopped = HeldFor()
    private val recentCadence = ArrayDeque<CadenceAt>()

    /**
     * Returns the state after this tick.
     *
     * [plannedWatts] is the planned target, not the released one. Below [COASTING_BELOW_WATTS] the flywheel can
     * outrun the rider, so readings of 0 may only mean coasting. Then 0 rpm alone does not release, and a pause
     * needs both power and cadence at 0 for longer. Slow pedaling above 0 rpm still releases as usual.
     */
    fun tick(nowMs: Long, cadenceRpm: Double?, powerWatts: Int?, plannedWatts: Double? = null): State {
        val canCoast = plannedWatts != null && plannedWatts < COASTING_BELOW_WATTS
        val mayBeCoasting = canCoast && cadenceRpm == 0.0
        // While maybe coasting, keep what was known before: a rider who was already too slow is still released.
        if (!mayBeCoasting) lowCadence.update(cadenceRpm != null && cadenceRpm < LOW_RPM, nowMs)
        spinning.update(cadenceRpm != null && cadenceRpm >= SPIN_UP_RPM, nowMs)
        val anyZero = cadenceRpm == 0.0 || powerWatts == 0
        val anyMovement = (cadenceRpm ?: 0.0) > 0 || (powerWatts ?: 0) > 0
        stopped.update(anyZero && !(canCoast && anyMovement), nowMs)
        val stoppedMs = if (canCoast) COASTING_STOPPED_MS else STOPPED_MS
        val dropped = cadenceRpm != null && !mayBeCoasting && isSuddenDrop(cadenceRpm, nowMs)

        val inGrace = nowMs - graceFromMs < graceMs
        when (state) {
            State.NORMAL, State.RECOVERING -> when {
                !inGrace && stopped.atLeast(stoppedMs, nowMs) -> enterPause(byRider = false)
                !inGrace && (dropped || lowCadence.atLeast(LOW_MS, nowMs)) -> {
                    state = State.RELEASED
                    releasesInStep++
                    spinning.reset()
                }
                state == State.RECOVERING && nowMs - recoveringFromMs >= rampMs -> state = State.NORMAL
            }
            State.RELEASED -> when {
                stopped.atLeast(stoppedMs, nowMs) -> enterPause(byRider = false)
                spinning.atLeast(SPIN_UP_MS, nowMs) -> startRecovering(nowMs, RAMP_BACK_MS)
            }
            State.PAUSED ->
                if (!pausedByRider && spinning.atLeast(SPIN_UP_MS, nowMs)) resume(nowMs)
        }
        return state
    }

    /** The rider stopped a test. Resistance returns once they spin, as after any release. */
    fun release() {
        if (state == State.PAUSED) return
        state = State.RELEASED
        spinning.reset()
    }

    /** The rider tapped Pause. */
    fun pause() = enterPause(byRider = true)

    /** Continues a ride that was paused when the app stopped (RIDE-7). */
    fun restorePause(byRider: Boolean) = enterPause(byRider)

    /** The rider tapped Resume, or an automatic pause ended. */
    fun resume(nowMs: Long) {
        if (state != State.PAUSED) return
        pausedByRider = false
        restart(nowMs)
    }

    /** The trainer is back and the countdown has ended. A paused ride stays paused. */
    fun reconnected(nowMs: Long) {
        if (state != State.PAUSED) restart(nowMs)
    }

    fun stepChanged() {
        releasesInStep = 0
    }

    /** How far the ramp back has come, from 0 to 1. It is 1 in the normal state and 0 while released or paused. */
    fun rampBackFraction(nowMs: Long): Double = when (state) {
        State.NORMAL -> 1.0
        State.RECOVERING -> ((nowMs - recoveringFromMs) / rampMs.toDouble()).coerceIn(0.0, 1.0)
        State.RELEASED, State.PAUSED -> 0.0
    }

    private fun enterPause(byRider: Boolean) {
        state = State.PAUSED
        pausedByRider = byRider
        spinning.reset()
    }

    private fun restart(nowMs: Long) {
        lowCadence.reset()
        spinning.reset()
        stopped.reset()
        recentCadence.clear()
        graceFromMs = nowMs
        // Full resistance is back soon, so a rider who can't turn it must be released soon too.
        graceMs = RESUME_GRACE_MS
        startRecovering(nowMs, RESUME_RAMP_MS)
    }

    private fun startRecovering(nowMs: Long, overMs: Long) {
        state = State.RECOVERING
        rampMs = overMs
        recoveringFromMs = nowMs
    }

    private fun isSuddenDrop(cadenceRpm: Double, nowMs: Long): Boolean {
        while (recentCadence.isNotEmpty() && nowMs - recentCadence.first().atMs > DROP_WINDOW_MS) {
            recentCadence.removeFirst()
        }
        recentCadence.addLast(CadenceAt(cadenceRpm, nowMs))
        return cadenceRpm < DROP_BELOW_RPM && recentCadence.any { it.rpm - cadenceRpm >= DROP_RPM }
    }

    companion object {
        const val LOW_RPM = 50.0
        const val LOW_MS = 3_000L
        const val DROP_RPM = 25.0
        const val DROP_WINDOW_MS = 3_000L
        const val DROP_BELOW_RPM = 60.0
        const val SPIN_UP_RPM = 65.0
        const val SPIN_UP_MS = 3_000L
        const val STOPPED_MS = 5_000L
        const val COASTING_BELOW_WATTS = 100.0
        const val COASTING_STOPPED_MS = 7_000L
        const val GRACE_MS = 10_000L

        /** After a release, because the rider has just struggled with this target. */
        const val RAMP_BACK_MS = 10_000L

        /**
         * After a pause, a lost connection or a restart of the app. The target is sent at most once a second, so all of
         * it is there after 2.25 s at the latest.
         */
        const val RESUME_RAMP_MS = 1_500L
        const val RESUME_GRACE_MS = 3_000L
        const val RELEASES_BEFORE_OFFER = 2

        private const val RELEASED_WATTS = 50.0
        private const val RELEASED_FRACTION = 0.5

        /** 50% of the target in force when the release starts, or 50 W if that is lower. */
        fun releasedWatts(currentTargetWatts: Double): Double =
            minOf(currentTargetWatts * RELEASED_FRACTION, RELEASED_WATTS)
    }
}
