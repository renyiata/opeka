package app.opeka.core.ride

/**
 * Tracks a lost trainer signal and the return to riding (RIDE-1, docs/trainer.md section 7).
 *
 * It only decides. The ride engine stops the clock and sets targets; the Bluetooth code reconnects.
 *
 * [connected] is false for a ride resumed after the app stopped. It then returns to riding as after a drop.
 */
class ReconnectTiming(startedAtMs: Long, connected: Boolean = true) {
    sealed interface Phase {
        data object Connected : Phase

        /** Show "Trainer signal lost". The clock still runs. */
        data object SignalLost : Phase

        /** The clock is stopped. After 2 minutes, [offerChoices] asks the rider what to do. */
        data class Reconnecting(val offerChoices: Boolean) : Phase

        /** Data is back. Hold the released target until the rider pedals. */
        data object WaitingForPedaling : Phase

        /** The rider is pedaling. The ramp back starts when this reaches 0. */
        data class Countdown(val secondsLeft: Int) : Phase
    }

    var phase: Phase = if (connected) Phase.Connected else Phase.Reconnecting(offerChoices = false)
        private set

    private var lostAtMs = startedAtMs
    private var countdownFromMs = startedAtMs
    private var watchingFromMs = startedAtMs

    /**
     * @param linkUp false once Android reports a disconnect, until setup has finished again
     * @param lastPacketAtMs when the last readable packet arrived, or null if none has
     * @param ridePaused true if the ride is paused, so there is nothing to count down to
     * @return the phase after this tick. [Phase.Connected] straight after [Phase.Countdown] means ramp back now
     */
    fun tick(
        nowMs: Long,
        linkUp: Boolean,
        lastPacketAtMs: Long?,
        isPedaling: Boolean,
        ridePaused: Boolean,
    ): Phase {
        val silentMs = nowMs - maxOf(watchingFromMs, lastPacketAtMs ?: watchingFromMs)
        val current = phase
        phase = when {
            current is Phase.Reconnecting -> {
                val dataIsBack = linkUp && lastPacketAtMs != null && lastPacketAtMs > lostAtMs
                if (dataIsBack) {
                    watchingFromMs = nowMs
                    afterReturn(nowMs, isPedaling, ridePaused, countingDown = false)
                } else {
                    Phase.Reconnecting(offerChoices = nowMs - lostAtMs >= OFFER_CHOICES_MS)
                }
            }
            !linkUp || silentMs >= RECONNECT_MS -> {
                lostAtMs = nowMs
                Phase.Reconnecting(offerChoices = false)
            }
            current is Phase.WaitingForPedaling || current is Phase.Countdown ->
                afterReturn(nowMs, isPedaling, ridePaused, countingDown = current is Phase.Countdown)
            silentMs >= SIGNAL_LOST_MS -> Phase.SignalLost
            else -> Phase.Connected
        }
        return phase
    }

    private fun afterReturn(nowMs: Long, isPedaling: Boolean, ridePaused: Boolean, countingDown: Boolean): Phase {
        if (ridePaused) return Phase.Connected
        if (!isPedaling) return Phase.WaitingForPedaling
        if (!countingDown) countdownFromMs = nowMs
        val leftMs = COUNTDOWN_MS - (nowMs - countdownFromMs)
        // Round up, so the last second shows 1 and not 0.
        return if (leftMs <= 0) Phase.Connected else Phase.Countdown(((leftMs + 999) / 1000).toInt())
    }

    companion object {
        const val SIGNAL_LOST_MS = 3_000L
        const val RECONNECT_MS = 5_000L
        const val COUNTDOWN_MS = 5_000L
        const val OFFER_CHOICES_MS = 120_000L

        private val RETRY_DELAYS_MS = listOf(0L, 1_000L, 2_000L, 5_000L, 10_000L)

        /** How long to wait before reconnect attempt number [attempt], counted from 0, after the one before it. */
        fun retryDelayMs(attempt: Int): Long {
            require(attempt >= 0) { "Attempts are counted from 0" }
            return RETRY_DELAYS_MS.getOrElse(attempt) { RETRY_DELAYS_MS.last() }
        }
    }
}
