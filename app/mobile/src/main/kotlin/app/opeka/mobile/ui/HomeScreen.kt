package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.UnfinishedRide

/** What is left to do today (UI-2). A ride that has to be resumed or saved comes first (RIDE-7). */
@Composable
fun HomeScreen(
    ui: RideUi,
    log: LogUi,
    actions: RideActions,
    sync: SyncUi,
    open: (String) -> Unit,
    newWorkout: () -> Unit,
    logActions: LogActions,
    openInjury: () -> Unit,
    openRace: (String) -> Unit,
    openConflicts: () -> Unit,
    /** To answer for a ride from the ride-only tablet (SYS-21). */
    answer: (String) -> Unit,
    openStats: () -> Unit,
    openSettings: () -> Unit,
    openNewRules: () -> Unit,
) = Page(log.today.asLongText()) {
    ui.message?.let { Warning(it) }
    ui.unfinished?.let { Unfinished(it, actions) }
    if (sync.needsLogin) Warning("Log in to the server again in Settings. Nothing is lost.")
    if (sync.conflicts.isNotEmpty()) {
        Warning("Your devices have different answers.")
        OutlinedButton(openConflicts) { Text("Choose what to keep") }
    }
    if (!log.loaded) return@Page
    if (log.planFailed) Warning("Your plan could not be updated. The earlier one stays, and everything you logged is safe.")
    log.newRules?.let { NewRulesCard(it, openNewRules) }
    log.reasonsNeeded.forEach { ride -> ReasonCard(ride) { answer(ride.id) } }
    log.newTests.forEach { ride -> TestCard(ride) { open(ride.id) } }
    PlanNeedsCard(log, sync, openStats, openSettings) { logActions.dismiss(PLAN_NEEDS) }
    HealthCards(log, logActions, openInjury)
    BodyCard(log, logActions.add)
    log.races.filter { it.record.asksForSplits(log.today) }.forEach { (id, race) ->
        RaceResultCard(race, { logActions.correct(id, race.copy(notStarted = true), race) }) { openRace(id) }
    }
    NextRaceCard(log, openStats)
    // Its card with the other sports is above.
    val left = log.left.filter { it.singleOrNull()?.id != (log.runOffer?.second?.id ?: "") }
    if (LocalIsTablet.current) {
        left.chunked(2).forEach { pair -> SideBySide({ SessionCard(pair[0], open) }) { pair.getOrNull(1)?.let { SessionCard(it, open) } } }
    } else {
        left.forEach { SessionCard(it, open) }
    }
    if (log.left.isEmpty() && ui.unfinished == null) {
        NothingLeft(log)
        NewWorkoutButton(newWorkout)
    }
}

/** SYS-21: the tablet never asks why. */
@Composable
private fun ReasonCard(workout: DayWorkout, answer: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        SectionTitle("Reason needed")
        val ride = checkNotNull(workout.ride)
        Text("${workout.name}, ${workout.day.asLongText()}. " + if (ride.completed) "The effort was not what was expected." else "You stopped early.")
        Button(answer) { Text("Answer") }
    }
}

/** TEST-1: accepted here if it was ridden on the ride-only tablet. */
@Composable
private fun TestCard(workout: DayWorkout, open: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        SectionTitle("New test result")
        Text("${workout.name}, ${workout.day.asLongText()}. Your FTP changes only if you accept it.")
        Button(open) { Text("See the result") }
    }
}

@Composable
private fun SessionCard(session: List<DayWorkout>, open: (String) -> Unit) {
    val one = session.singleOrNull()
    if (one != null) WorkoutCard(one) { open(one.id) } else BrickCard(session) { open(session.sessionId()) }
}

/** What opens it: a brick has a page for both parts. */
fun List<DayWorkout>.sessionId() = singleOrNull()?.id ?: checkNotNull(first().brick).id

/** UI-8 */
@Composable
fun NothingLeft(log: LogUi) = Column(
    Modifier.fillMaxWidth().padding(vertical = 64.dp),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterHorizontally,
) {
    BrickIcon(BrickIcons.rest, null, 72.dp)
    Text(
        if (log.workouts.any { it.day == log.today }) {
            "No workouts left for the day! Enjoy and get some rest."
        } else {
            "Nothing planned today."
        },
        textAlign = TextAlign.Center,
    )
}

/** CUST-1 */
@Composable
fun NewWorkoutButton(newWorkout: () -> Unit) =
    OutlinedButton(newWorkout, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("+ New Workout") }

@Composable
fun Unfinished(ride: UnfinishedRide, actions: RideActions) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        SectionTitle("Unfinished ride")
        Text("${ride.workoutName ?: "Workout"}, started ${ride.startedAt.asLocalText()}. Everything recorded is saved.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = actions.resumeUnfinished) { Text("Resume") }
            OutlinedButton(onClick = actions.finishUnfinished) { Text("Finish and save") }
        }
    }
}
