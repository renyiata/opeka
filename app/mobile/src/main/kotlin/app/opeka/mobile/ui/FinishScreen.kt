package app.opeka.mobile.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.opeka.core.load.EffortBlock
import app.opeka.core.ride.TrainerProblem
import app.opeka.core.workout.Role
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.Equipment
import app.opeka.mobile.data.Exercise
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.RideDetail
import app.opeka.mobile.data.asksMaxHr
import app.opeka.mobile.data.checkRpe
import app.opeka.mobile.data.haveHardPart

/** Shown once after a ride. The ride itself is already saved, so leaving loses nothing recorded. */
@Composable
fun FinishScreen(
    ride: RideDetail?,
    problem: TrainerProblem?,
    openInjury: () -> Unit,
    save: (RideAnswers) -> Unit,
    leave: () -> Unit,
    result: @Composable (RideDetail) -> Unit = {},
) = Page("Ride saved") {
    // First: resistance may still be high while the rider is on the bike.
    problem?.let { Warning(it.text()) }
    if (ride == null) return@Page
    result(ride)
    RideFacts(ride)
    RideQuestions(ride, openInjury) {
        save(it)
        leave()
    }
    OutlinedButton(leave) { Text("Skip for now") }
}

/** The same questions, later (LOG-3). */
@Composable
fun EditRideScreen(ride: RideDetail?, openInjury: () -> Unit, save: (RideAnswers) -> Unit, back: () -> Unit) =
    Page(ride?.summary?.workoutName ?: "Ride", back, sports = listOf(LoggedSport.INDOOR_BIKE)) {
        if (ride != null) RideQuestions(ride, openInjury.takeIf { ride.summary.reasonNeeded }, save)
    }

@Composable
private fun ColumnScope.RideQuestions(
    ride: RideDetail,
    openInjury: (() -> Unit)?,
    save: (RideAnswers) -> Unit,
) {
    val summary = ride.summary
    val form = LogForm(
        key = summary.id,
        sport = LoggedSport.INDOOR_BIKE,
        recorded = true,
        initial = summary.answers.toInput(),
        seconds = summary.workoutMs / 1000,
        cutShort = !summary.completed,
        check = { rpe -> summary.expected?.check(rpe) },
        asksMaxHr = summary.workout?.let { EffortBlock.ofSteps(it.expand()).haveHardPart() } == true,
        asksAnyway = summary.reasonNeeded,
        isRampTest = summary.workout?.expand().orEmpty().any { it.role == Role.TEST },
    )
    LogFields(form, openInjury) { save(it.toAnswers(summary.answers)) }
}

/** Corrects a workout logged by hand (LOG-3). */
@Composable
fun EditLogScreen(
    workout: DayWorkout,
    exercises: List<Saved<Exercise>>,
    equipment: List<Saved<Equipment>>,
    save: (LoggedWorkout) -> Unit,
    back: () -> Unit,
) = Page(workout.name, back, sports = listOf(workout.sport)) {
    val log = checkNotNull(workout.log)
    val form = LogForm(workout.id, log.sport, recorded = false, log.toInput(), check = workout::checkRpe, exercises = exercises, asksMaxHr = workout.asksMaxHr, equipment = equipment)
    LogFields(form, openInjury = null) { input -> input.toLog(log)?.let(save) }
}
