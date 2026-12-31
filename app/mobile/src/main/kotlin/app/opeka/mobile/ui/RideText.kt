package app.opeka.mobile.ui

import app.opeka.core.ride.EndReason
import app.opeka.core.ride.RideState
import app.opeka.core.ride.RideStatus
import app.opeka.core.ride.TrainerProblem
import app.opeka.core.workout.ByFeel
import app.opeka.core.workout.Role
import app.opeka.core.workout.WorkoutStep
import app.opeka.mobile.ble.SavedTrainer
import app.opeka.mobile.data.RideDetail
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** Milliseconds as minutes and seconds, for example 65:00. */
fun Long.asClock(): String = (this / 1000).let { "%d:%02d".format(it / 60, it % 60) }

/** In the time zone the device is in now. */
fun Instant.asLocalText(): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(atZone(ZoneId.systemDefault()))

/** For example "Wednesday, January 13". */
fun LocalDate.asLongText(): String = format(LONG_DATE)

/** For example "Jan 13, 2027". */
fun LocalDate.asShortText(): String = format(SHORT_DATE)

private val LONG_DATE = DateTimeFormatter.ofPattern("EEEE, MMMM d")
private val SHORT_DATE = DateTimeFormatter.ofPattern("MMM d, yyyy")

fun SavedTrainer.label() = name ?: address

fun WorkoutStep.label(): String {
    val name = role.name.lowercase().replaceFirstChar { it.uppercase() }
    return repeat?.let { "$name ${it.round} of ${it.count}" } ?: name
}

/** For example "Next: recover 5:00 at 77 W". */
fun RideState.nextStepText(): String {
    val next = nextStep ?: return "Next: finish"
    val from = wattsFor(next.fromPct)?.roundToInt()
    val to = wattsFor(next.toPct)?.roundToInt()
    val watts = if (from == to) "at ${to ?: "--"} W" else "from $from to $to W"
    return "Next: ${next.role.name.lowercase()} ${(next.seconds * 1000L).asClock()} $watts"
}

/** The text of the message bar. Null while there is nothing to say. */
data class Notice(val title: String, val detail: String? = null)

fun RideState.notice(): Notice? = when (status) {
    RideStatus.CONNECTING -> Notice("Connecting to the trainer", "Pedal to wake it up.")
    RideStatus.CONTROL_REFUSED ->
        Notice("Another app controls the trainer", "Close TrainerRoad, the Wahoo app and similar apps.")
    RideStatus.READY -> Notice("Ready", "Start pedaling.")
    // There is no button for it, and stopping is how a ramp ends (TEST-1).
    RideStatus.RIDING -> if (step?.role == Role.TEST) Notice("Ramp test", "When you can't continue, stop pedaling. The resistance drops immediately.") else null
    RideStatus.RELEASED -> if (isTest && step?.role == Role.COOLDOWN) {
        Notice("The ramp is over", "Resistance released. The easy cool-down starts above 65 rpm.")
    } else {
        Notice("Spin up to continue", "Resistance released. It returns gradually above 65 rpm.")
    }
    RideStatus.RECOVERING -> Notice("Resistance is returning")
    RideStatus.PAUSED_BY_RIDER ->
        Notice("Paused", if (withoutTrainer) null else "Resistance is off until you tap Resume.")
    RideStatus.PAUSED ->
        when {
            withoutTrainer -> Notice("Paused")
            needsResume -> Notice("Paused", "Resistance is off until you tap Resume.")
            else -> Notice("Paused", "Keep pedaling to resume. Resistance returns after 3 seconds at 65 rpm.")
        }
    RideStatus.SIGNAL_LOST -> Notice("Trainer signal lost")
    RideStatus.RECONNECTING -> Notice(
        "Trainer signal lost. Reconnecting…",
        "Clock paused, ride saved so far. If resistance stays high, shift to an easier gear or stop.",
    )
    RideStatus.WAITING_FOR_PEDALING -> Notice("Reconnected", "Start pedaling to continue.")
    RideStatus.COUNTDOWN -> Notice("Resuming in ${countdownSeconds ?: 0}", "Resistance returns quickly.")
    RideStatus.FINISHING -> Notice("Saving the ride")
    RideStatus.FINISHED -> Notice("Ride saved")
}

/**
 * A trainer without cadence can't show that the rider spins up again, and a pause of another kind ends only by a tap.
 */
val RideState.needsResume get() = status == RideStatus.PAUSED_BY_RIDER ||
    (status == RideStatus.PAUSED && (withoutTrainer || readings?.trainerSendsCadence == false))

/**
 * Whether the ride can be ended (RIDE-4): the workout stands still, or there is no trainer that could show that the
 * rider stopped.
 */
val RideState.canEnd get() = started && (withoutTrainer || status in STILL)

private val STILL = setOf(
    RideStatus.PAUSED, RideStatus.PAUSED_BY_RIDER, RideStatus.RECONNECTING, RideStatus.WAITING_FOR_PEDALING, RideStatus.CONTROL_REFUSED,
)

/** Things that are wrong but do not stop the ride. The most serious comes first. */
fun RideState.warnings(): List<String> = listOfNotNull(
    "The ride can't be saved right now. Free up storage and keep the app open. It keeps trying."
        .takeIf { savingFails },
    problem?.text(),
    "This trainer does not support power targets.".takeIf { supportsPowerTarget == false },
    "The trainer sends no cadence, so resistance will not release automatically when you slow down."
        .takeIf { readings.let { it?.powerWatts != null && !it.trainerSendsCadence } },
)

fun TrainerProblem.text() = when (this) {
    TrainerProblem.START_REFUSED -> "The trainer did not accept Start."
    TrainerProblem.TARGET_REJECTED -> "The trainer rejected the target and kept the previous one."
    TrainerProblem.TARGET_FAILED -> "The trainer could not set the target. Trying again."
    TrainerProblem.TARGETS_NOT_SUPPORTED -> "The trainer does not support power targets."
    TrainerProblem.NOT_RELEASED_AT_END ->
        "The trainer did not confirm the release. Resistance may still be high."
}

fun EndReason.text() = when (this) {
    EndReason.TOO_HARD -> "Too hard"
    // The saved name is "pain", from the first version of the app.
    EndReason.PAIN -> "Injury"
    EndReason.ILLNESS -> "Illness"
    EndReason.TIME -> "Time"
    EndReason.EQUIPMENT -> "Equipment"
}

/** The names are those of RideEvent.Type, as saved. */
/** In a ride by feel, the percentages are 5 W steps around the start (RIDE-12). */
private fun byFeelWatts(percent: String?) = percent?.toDoubleOrNull()?.let { "${ByFeel.START_WATTS + it.roundToInt() - 100} W" } ?: "--"

fun RideDetail.Event.text(byFeel: Boolean = false): String = when (type) {
    "pause" -> when (data["by"]) {
        "stopped_pedaling" -> "Paused: pedaling stopped"
        "control_refused" -> "Paused: another app controlled the trainer"
        else -> "Paused"
    }
    "resume" -> "Resumed"
    "skip" -> "Skipped the rest of a step"
    "extend" -> "Added 1 minute"
    "intensity" -> if (byFeel) {
        "Target ${byFeelWatts(data["from_pct"])} to ${byFeelWatts(data["to_pct"])}"
    } else {
        "Intensity ${data["from_pct"]}% to ${data["to_pct"]}%"
    }
    "cadence_release" -> "Resistance released: cadence too low"
    "test_start" -> "The ramp began"
    "test_end" -> when (data["by"]) {
        "cadence" -> "The ramp ended: cadence too low"
        "limit" -> "The ramp ended: highest target reached"
        else -> "You ended the ramp"
    }
    "disconnect" -> "Trainer signal lost"
    "reconnect" -> "Trainer reconnected"
    "continue_without_trainer" -> "Continued without the trainer"
    "app_restart" -> {
        val gap = data["gap_ms"]?.toLongOrNull()?.let { ", ${it.asClock()} not recorded" }.orEmpty()
        "The app stopped and the ride was resumed$gap"
    }
    else -> type
}
