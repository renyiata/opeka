package app.opeka.core.ride

import app.opeka.core.trainer.Trainer
import app.opeka.core.trainer.TrainerConnection
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * Connects, and reconnects after every drop, with the waits in docs/trainer.md section 7 (RIDE-1).
 *
 * Runs until cancelled. It returns only if control is refused: trying again would not help until the
 * rider has closed the other app.
 */
suspend fun Trainer.keepConnected() {
    var attempt = 0
    while (true) {
        delay(ReconnectTiming.retryDelayMs(attempt))
        connect()
        if (connection.value is TrainerConnection.Ready) {
            connection.first { it !is TrainerConnection.Ready }
            attempt = 0
        } else {
            attempt++
        }
        if (connection.value is TrainerConnection.ControlRefused) return
    }
}
