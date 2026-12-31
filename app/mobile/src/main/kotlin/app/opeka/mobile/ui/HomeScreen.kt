package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.opeka.core.planning.SETTLING_KEPT
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UnfinishedRide
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.sessions

/** The workouts left today (UI-2). A ride that has to be resumed or saved comes first (RIDE-7). */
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
    /** Opens the questions of a ride from the ride-only tablet (SYS-21). */
    answer: (String) -> Unit,
    openStats: () -> Unit,
    openSettings: () -> Unit,
    openNewRules: () -> Unit,
    reminders: ReminderChoice = ReminderChoice(),
    /** The ID of the ride, workout or brick that was just logged. */
    logged: String? = null,
    /** Called when its card has disappeared. */
    hasLeft: () -> Unit = {},
) = Page(log.today.asLongText()) {
    ui.message?.let { Warning(it) }
    ui.unfinished?.let { Unfinished(it, actions) }
    if (sync.needsLogin) Warning("You've been logged out. Log in to the server again in Settings to keep syncing.")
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
    log.settled.forEach { one -> SettledCard(one, { logActions.dismiss(settledKey(one.id)) }) { logActions.add(UserStat(SETTLING_KEPT, log.today.toString(), text = one.id)) } }
    log.levelUp?.let { up ->
        val before = Stat.LEVEL.choices.map { it.first }.let { all -> all.getOrNull(all.indexOf(up.record.text) - 1) }
        LevelUpCard(up.record.text.orEmpty(), { logActions.dismiss(levelKey(up.id)) }) { logActions.add(UserStat(Stat.LEVEL.wire, log.today.toString(), text = before)) }
    }
    if (!log.asksMorning) BodyCard(log, logActions.add)
    log.races.filter { it.record.asksForSplits(log.today) }.forEach { (id, race) ->
        RaceResultCard(race, { logActions.correct(id, race.copy(notStarted = true), race) }) { openRace(id) }
    }
    NextRaceCard(log, openStats)
    // Its card is above, with those of the other sports.
    val leaving = log.workouts.filter { it.day == log.today }.sessions().find { session -> logged != null && session.all { it.isDone } && session.any { it.id == logged || it.planId == logged || it.brick?.id == logged } }
    val shown = log.workouts.filter { it.day == log.today }.sessions()
        .filter { session -> session == leaving || session.any { !it.isDone } && session.singleOrNull()?.id != (log.runOffer?.second?.id ?: "") }
    if (shown.isNotEmpty()) {
        CardGrid(if (LocalIsTablet.current) 2 else 1) {
            shown.forEach { session ->
                val first = session.first()
                key(first.brick?.id ?: first.planId ?: first.id) {
                    Box(Modifier.slides()) { if (session == leaving) Leaving(hasLeft) { SessionCard(session, open) } else SessionCard(session, open) }
                }
            }
        }
    }
    if (log.left.isEmpty() && leaving == null && ui.unfinished == null) NothingLeft(log)
    NewWorkoutButton(newWorkout)
    // Asked once, below the workouts of today.
    if (log.asksMorning) MorningChoiceCard(logActions.chooseMorning)
    if (reminders.asks) ReminderCard(reminders.choose)
}

/**
 * A change after a workout of the first weeks (CAL-26). It is already in the plan, so that the next workout fits, and
 * the user can undo it.
 */
@Composable
private fun SettledCard(settled: SeasonPlan.Settled, hide: () -> Unit, undo: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        SectionTitle("Your plan adapted")
        Text(settled.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(hide) { Text("OK") }
            OutlinedButton(undo) { Text("Undo") }
        }
    }
}

/** Tells the user that their level went up (CAL-30). */
@Composable
private fun LevelUpCard(level: String, hide: () -> Unit, undo: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        SectionTitle("You reached the $level level")
        Text("You trained steadily for months. From next Monday, your plan starts from what you do now and grows slowly, with at most one more workout every two weeks.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(hide) { Text("OK") }
            OutlinedButton(undo) { Text("Undo") }
        }
    }
}

/** Asks why a ride from the tablet was unusual, because the tablet never asks (SYS-21). */
@Composable
private fun ReasonCard(workout: DayWorkout, answer: () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
        SectionTitle("Reason needed")
        val ride = checkNotNull(workout.ride)
        Text("${workout.name}, ${workout.day.asLongText()}. " + if (ride.completed) "The effort was not what was expected." else "You stopped early.")
        Button(answer) { Text("Answer") }
    }
}

/** The result of a ramp test that was ridden on the ride-only tablet is accepted here (TEST-1). */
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

/** The ID of the page to open: a brick has one for both parts. */
fun List<DayWorkout>.sessionId() = singleOrNull()?.id ?: checkNotNull(first().brick).id

/** Shown when nothing is left today (UI-8). */
@Composable
fun NothingLeft(log: LogUi) = Column(
    Modifier.fillMaxWidth().padding(vertical = 64.dp),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterHorizontally,
) {
    BrickIcon(BrickIcons.rest, null, 72.dp)
    Text(
        if (log.workouts.any { it.day == log.today }) {
            "All of today's workouts are done. Enjoy and get some rest."
        } else {
            "Today is a rest day."
        },
        textAlign = TextAlign.Center,
    )
}

/** Adds a custom workout (CUST-1). */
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
