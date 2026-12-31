package app.opeka.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.opeka.core.ride.RideEngine
import app.opeka.core.workout.FirstTest
import app.opeka.mobile.ble.SavedTrainer
import app.opeka.mobile.data.CustomWorkout
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.Equipment
import app.opeka.mobile.data.LogRecord
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.RideDetail
import app.opeka.mobile.data.RideRow
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UserStat
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

class RideActions(
    val saveFtp: (Int) -> Unit = {},
    val useOtherFtp: () -> Unit = {},
    val scan: () -> Unit = {},
    val stopScan: () -> Unit = {},
    val choose: (SavedTrainer) -> Unit = {},
    /** Rides the custom workout with this ID. */
    val startWorkout: (String, FirstTest?) -> Unit = { _, _ -> },
    val resumeUnfinished: () -> Unit = {},
    val finishUnfinished: () -> Unit = {},
    val leaveFinish: () -> Unit = {},
    /** Gets whether the user wants the tour (UI-18). */
    val leaveFirstStart: (Boolean) -> Unit = {},
    /** Sets whether the tour should be shown on Home (UI-18). */
    val wantTour: (Boolean) -> Unit = {},
    val onRide: (RideEngine.() -> Unit) -> Unit = {},
)

/** Recorded rides. */
class HistoryActions(
    val detail: (String) -> Flow<RideDetail?> = { emptyFlow() },
    /** Saves the answers that differ from the ones that were shown. */
    val answer: (id: String, answers: RideAnswers, shown: RideAnswers) -> Unit = { _, _, _ -> },
    /** Call this only after the user confirmed it (LOG-9). */
    val delete: (String) -> Unit = {},
)

private enum class Place {
    HOME, CALENDAR, ANALYTICS, REPORTS, SETTINGS,

    /** The argument is the ID of a workout. */
    OPENED, EDIT, CHANGE,

    /** The same as [OPENED], on its log (UI-7). */
    LOG,

    /** Changes all of its kind (CAL-31). */
    CHANGE_ALL,
    ADD,

    /** The argument is the day that was tapped in the calendar, or blank. */
    NEW, INJURY,

    /** The argument is the ID of an entry. */
    EDIT_MARK,

    /** The argument is a date. */
    DAY,
    CONFLICTS,
    EXERCISES,

    /** The argument is the ID of an exercise, or blank for a new one. */
    EXERCISE,

    /** The argument is the ID of the exercise that a new one replaces. */
    REPLACE,

    /** The argument is a [Reading]. */
    READINGS,
    STATS,

    /** The argument is a [Stat]. */
    STAT,
    INJURY_LOG, SWIM_LOG,

    /** The argument is the ID of a note to complete, or blank for a new entry. */
    ADD_INJURY, ADD_SWIM,

    /** The argument is the ID of a weight phase, or blank for a new one. */
    PHASE,

    /** The argument is the ID of a race, or blank for a new one. */
    RACE,

    /** The argument is the ID of an [Equipment], or its kind for a new one. */
    EQUIPMENT,

    /** Makes this tablet ride-only, or on the phone adds one. */
    RIDE_ONLY,
    ERASE,

    /** What a new version of the app would change in the plan (LIB-7). */
    NEW_RULES,
}

private enum class Tab(val place: Place, val text: String, val icon: ImageVector, val spot: TourSpot) {
    HOME(Place.HOME, "Home", BrickIcons.home, TourSpot.HOME),
    CALENDAR(Place.CALENDAR, "Calendar", BrickIcons.calendar, TourSpot.CALENDAR),
    ANALYTICS(Place.ANALYTICS, "Analytics", BrickIcons.analytics, TourSpot.ANALYTICS),
    REPORTS(Place.REPORTS, "Reports", BrickIcons.report, TourSpot.REPORTS),
    SETTINGS(Place.SETTINGS, "Settings", BrickIcons.settings, TourSpot.SETTINGS),
}

private data class Route(val place: Place, val argument: String = "")

/** The first is a tab, the last is shown. */
private val StackSaver = listSaver<List<Route>, String>(
    save = { stack -> stack.flatMap { listOf(it.place.name, it.argument) } },
    restore = { saved ->
        val routes = saved.chunked(2) { (place, argument) -> Place.entries.find { it.name == place }?.let { Route(it, argument) } }
        // An older version may have saved a page that no longer exists.
        routes.filterNotNull().takeIf { it.size == routes.size } ?: listOf(Route(Place.HOME))
    },
)

/** A ride in progress always comes first, then the ride that just ended. Neither has the navigation (UI-1). */
@Composable
fun OpekaApp(
    ui: RideUi,
    actions: RideActions,
    log: LogUi,
    logActions: LogActions,
    history: HistoryActions,
    sync: SyncUi = SyncUi(),
    syncActions: SyncActions = SyncActions(),
    saving: ServerSaving = ServerSaving(),
    answering: ServerSaving = ServerSaving(),
    device: DeviceUi = DeviceUi(),
    deviceActions: DeviceActions = DeviceActions(),
    /** The 3D view of the ride in progress. Used only on a tablet (VIEW-1). */
    world: RideWorld? = null,
    backup: BackupUi = BackupUi(),
    backupActions: BackupActions = BackupActions(),
    view: ViewChoice? = null,
    look: LookChoice = LookChoice(),
    reminders: ReminderChoice = ReminderChoice(),
) {
    // Sets the units before anything below reads them (UI-15).
    val chosen = log.unitChoice
    val units = chosen ?: if (ui.isFirstStart) UnitChoice.ofRegion(LocalConfiguration.current.locales[0]) else UnitChoice()
    if (Shown.units != units) Shown.units = units
    // Also when it stands upright: the same limit as Android's own apps.
    val isTablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
    var settingUpRideOnly by rememberSaveable { mutableStateOf(false) }
    var statsFirst by rememberSaveable { mutableStateOf(false) }
    var injuryAfterRide by rememberSaveable { mutableStateOf(false) }
    // The workout whose card disappears from Home (UI-2).
    var logged by rememberSaveable { mutableStateOf<String?>(null) }
    val finished = ui.finished
    val maxHr = MaxHrOffer(log.maxHr) { logActions.add(UserStat(Stat.MAX_HR.wire, log.today.toString(), it.toDouble())) }
    CompositionLocalProvider(LocalIsTablet provides isTablet, LocalMaxHrOffer provides maxHr) {
        when {
            ui.ride != null -> RideScreen(ui.ride, actions.onRide, trace = ui.trace, world = world?.takeIf { isTablet })
            finished != null -> {
                val states = rememberSaveableStateHolder()
                states.SaveableStateProvider(injuryAfterRide) {
                    if (injuryAfterRide) {
                        val back = {
                            injuryAfterRide = false
                        }
                        BackHandler(onBack = back)
                        InjuryScreen(null, log.today, { logActions.add(it); back() }, back)
                    } else {
                        val leave = {
                            logged = finished.id
                            actions.leaveFinish()
                        }
                        BackHandler(onBack = leave)
                        val detail = rideDetail(history, finished.id)
                        FinishScreen(
                            detail,
                            finished.problem,
                            openInjury = { injuryAfterRide = true },
                            save = { history.answer(finished.id, it, checkNotNull(detail).summary.answers) },
                            leave = leave,
                        ) {
                            // Not shown over a warning that the pedals may still be heavy.
                            FtpResult(it, log, ask = finished.problem == null, actions.saveFtp)
                        }
                    }
                }
            }
            !ui.loaded -> Unit
            ui.isFirstStart && settingUpRideOnly -> {
                val back = { settingUpRideOnly = false }
                BackHandler(onBack = back)
                BecomeRideOnlyScreen(device, deviceActions, sync, syncActions, back)
            }
            ui.isFirstStart -> FirstStartScreen(log.today, sync, syncActions, { settingUpRideOnly = true }, backup, backupActions.restore) { records, openStats, wantsTour ->
                // The usual ones need no entry.
                ((if (chosen == null && units != UnitChoice()) units.toStats(log.today) else emptyList()) + records).forEach(logActions.add)
                statsFirst = openStats
                actions.leaveFirstStart(wantsTour)
            }
            // Asked until answered. An interrupted ride comes first.
            sync.earlierRides > 0 && ui.unfinished == null -> EarlierRidesScreen(sync.earlierRides, syncActions.uploadEarlier)
            ui.otherFtp != null && ui.ftpWatts != null && ui.unfinished == null ->
                WhichFtpScreen(ui.ftpWatts, ui.otherFtp, { actions.saveFtp(ui.ftpWatts) }, actions.useOtherFtp)
            else -> Places(ui, actions, log, logActions, history, sync, syncActions, saving, answering, device, deviceActions, statsFirst, backup, backupActions, view, look, reminders, logged) { logged = it }
        }
    }
}

@Composable
private fun Places(
    ui: RideUi,
    actions: RideActions,
    log: LogUi,
    logActions: LogActions,
    history: HistoryActions,
    sync: SyncUi,
    syncActions: SyncActions,
    saving: ServerSaving,
    answering: ServerSaving,
    device: DeviceUi,
    deviceActions: DeviceActions,
    /** Right after the first start (UI-14). */
    statsFirst: Boolean,
    backup: BackupUi,
    backupActions: BackupActions,
    view: ViewChoice?,
    look: LookChoice,
    reminders: ReminderChoice,
    logged: String?,
    setLogged: (String?) -> Unit,
) {
    var stack by rememberSaveable(stateSaver = StackSaver) {
        mutableStateOf(if (statsFirst) listOf(Route(Place.SETTINGS), Route(Place.STATS)) else listOf(Route(Place.HOME)))
    }
    // The menu always opens the weekly reviews (REV-9).
    var monthlyReviews by rememberSaveable { mutableStateOf(false) }
    val tour = rememberSaveable(saver = Tour.SAVER) { Tour() }
    // Keeps what is typed in a form while another page is open on top of it.
    val states = rememberSaveableStateHolder()
    val route = stack.last()
    fun leaveFor(next: List<Route>) {
        (stack - next.toSet()).forEach { states.removeState(it.toString()) }
        stack = next
    }
    val open = { place: Place, argument: String -> stack = stack + Route(place, argument) }
    val back = { leaveFor(stack.dropLast(1)) }
    // After something was saved: back to the calendar if the user came from there.
    val done = { leaveFor(listOf(Route(if (stack.first().place == Place.CALENDAR) Place.CALENDAR else Place.HOME))) }
    BackHandler(enabled = route.place != Place.HOME) { if (stack.size > 1) back() else leaveFor(listOf(Route(Place.HOME))) }

    var celebrating by rememberSaveable { mutableStateOf(false) }

    /**
     * After a log is saved. An injury or illness that stopped the workout also changes the plan, so it is entered next
     * (LOG-6).
     */
    fun saved(entry: LoggedWorkout, session: String) {
        setLogged(session)
        leaveFor(listOf(Route(Place.HOME)))
        if (entry.status == RideRow.PARTIAL && entry.endReason in listOf("injury", "illness")) open(Place.INJURY, entry.day)
    }

    val newWorkout = { open(Place.NEW, "") }
    val openInjury = { open(Place.INJURY, "") }
    val openExercises = { open(Place.EXERCISES, "") }
    val opened = { id: String -> open(Place.OPENED, id) }

    // The calendar changes can cover more than one day (CAL-31).
    val fromCalendar = stack.first().place == Place.CALENDAR
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    log.workouts.find { it.id == editing }?.let { one -> EditWhichDialog(one, log, { editing = null }) { all -> open(if (all) Place.CHANGE_ALL else Place.CHANGE, one.id) } }

    @Composable
    fun Workout(workout: DayWorkout, onLog: Boolean) = WorkoutScreen(
        workout, ui, log, workout.ride?.let { rideDetail(history, it.id) },
        WorkoutPageActions(
            back = back,
            ride = { actions.startWorkout(workout.id, it) },
            chooseTrainer = { leaveFor(listOf(Route(Place.SETTINGS))) },
            change = { if (fromCalendar && log.hasMoreLike(listOf(workout))) editing = workout.id else open(Place.CHANGE, workout.id) },
            openInjury = openInjury,
            save = {
                logActions.add(it)
                saved(it, workout.id)
            },
            saveTest = { entry, values ->
                logActions.add(entry)
                values.forEach(logActions.add)
                saved(entry, workout.id)
            },
            useFtp = actions.saveFtp,
            edit = { open(Place.EDIT, workout.id) },
            delete = {
                if (workout.ride != null) history.delete(workout.id) else logActions.delete(workout.id)
                done()
            },
            remove = { if (workout.brick == null) RemoveButton(listOf(workout), log, logActions, fromCalendar, done) },
        ),
        onLog,
    )

    // A workout opens on its instructions the first time that day, and later on its log (UI-7).
    val openedFromHome = { id: String ->
        val rides = log.workouts.find { it.id == id }?.isRidden(log.today) == true
        val key = "opened-$id"
        if (key in log.dismissed && !rides) open(Place.LOG, id) else opened(id)
        if (key !in log.dismissed) logActions.dismiss(key)
    }

    @Composable
    fun Shown() {
        val workout = log.workouts.find { it.id == route.argument }
        when (route.place) {
            Place.HOME -> HomeScreen(
                ui, log, actions, sync, openedFromHome, newWorkout, logActions, openInjury, { open(Place.RACE, it) }, { open(Place.CONFLICTS, "") },
                { open(Place.EDIT, it) }, { open(Place.STATS, "") }, { leaveFor(listOf(Route(Place.SETTINGS))) }, { open(Place.NEW_RULES, "") }, reminders,
                logged, { celebrating = log.left.isEmpty(); setLogged(null) },
            )
            Place.NEW_RULES -> NewRulesScreen(log.newRules, answering, logActions.useNewRules, back)
            Place.CALENDAR -> CalendarScreen(log, logActions, opened, { open(Place.RACE, it) }, { open(Place.DAY, it.toString()) }, { open(Place.ADD, "") },
                { open(Place.NEW, it.toString()) }, { open(Place.INJURY, it.toString()) }, { id, all -> open(if (all) Place.CHANGE_ALL else Place.CHANGE, id) })
            Place.SETTINGS -> {
                DisposableEffect(Unit) { onDispose { actions.stopScan() } }
                SettingsScreen(ui, log, logActions, actions, sync, syncActions, { open(Place.STATS, "") }, openExercises, { open(Place.RIDE_ONLY, "") }, backup, backupActions, view, look, reminders, { actions.wantTour(true); leaveFor(listOf(Route(Place.HOME))) }, { open(Place.ERASE, "") })
            }
            Place.REPORTS -> ReportsScreen(log, answering, logActions, monthlyReviews) { monthlyReviews = it }
            Place.ANALYTICS -> AnalyticsScreen(log) { open(Place.READINGS, it.name) }
            Place.OPENED, Place.LOG -> {
                val onLog = route.place == Place.LOG
                val brick = log.workouts.filter { it.brick?.id == route.argument }
                val removed = log.removed.filter { it.id == route.argument || it.brick?.id == route.argument }
                when {
                    workout != null -> Workout(workout, onLog)
                    brick.size == 2 -> BrickScreen(
                        brick, ui, log, { ride -> StartRide(ride, ui, log, { leaveFor(listOf(Route(Place.SETTINGS))) }) { actions.startWorkout(ride.id, it) } },
                        opened, { open(Place.CHANGE, it) }, openInjury,
                        { it.forEach(logActions.add); saved(it.find { one -> one.endReason in listOf("injury", "illness") } ?: it.first(), route.argument) }, back,
                        startsOnLog = onLog, logPart = { open(Place.LOG, it) },
                    ) { RemoveButton(brick, log, logActions, offersAll = false, done) }
                    // One part was changed to something else, so only the other is left.
                    brick.size == 1 -> Workout(brick.single(), onLog)
                    removed.isNotEmpty() -> RemovedScreen(removed, log, logActions.changePlan, back)
                    else -> Gone(log, back)
                }
            }
            Place.EDIT -> when {
                workout?.ride != null -> EditRideScreen(
                    rideDetail(history, workout.id),
                    openInjury,
                    { history.answer(workout.id, it, workout.ride.answers); back() },
                    back,
                )
                workout?.log != null -> EditLogScreen(workout, log.exercises, log.equipment, { logActions.correct(workout.id, it, workout.log); back() }, back)
                else -> Gone(log, back)
            }
            Place.NEW -> NewWorkoutScreen(
                null, log, openExercises, { logActions.add(it); done() }, back,
                firstDay = route.argument.ifEmpty { null }?.let(LocalDate::parse), saveAll = { logActions.saveAll(it); done() },
            )
            Place.CHANGE_ALL -> {
                val one = workout?.takeIf { it.id == route.argument && it.canChangeAlone(log.today) }
                if (one != null) {
                    NewWorkoutScreen(one.custom ?: one.asCustom(), log, openExercises, {}, back, instead = one, all = true, saveAll = { logActions.saveAll(it); done() })
                } else {
                    Gone(log, back)
                }
            }
            Place.CHANGE -> {
                val open = workout?.takeIf { !it.isDone && it.day >= log.today }
                val custom: CustomWorkout? = open?.custom
                // The parts of a brick are removed together, from its own page.
                val corner = @Composable { if (open != null && open.brick == null) RemoveButton(listOf(open), log, logActions, fromCalendar, done) }
                if (open?.planned != null) {
                    // The plan stays unchanged: this workout replaces it for that day only.
                    val change = { made: CustomWorkout -> logActions.add(made.copy(replacesId = open.id)); done() }
                    NewWorkoutScreen(open.asCustom(), log, openExercises, change, back, instead = open, corner, saveAll = { logActions.saveAll(it); done() }, offersWeekly = fromCalendar)
                } else if (custom != null) {
                    NewWorkoutScreen(custom, log, openExercises, { logActions.correct(workout.id, it.copy(replacesId = custom.replacesId), custom); back() }, back, instead = open, corner, saveAll = { logActions.saveAll(it); done() }, offersWeekly = fromCalendar)
                } else {
                    Gone(log, back)
                }
            }
            Place.ADD -> Page("Add", back) {
                NewWorkoutButton { open(Place.NEW, log.today.toString()) }
                WideButton(LOG_INJURY, onClick = openInjury)
                RemovedList(log, opened)
            }
            // Back to the form it was opened from, which keeps what was typed.
            Place.INJURY -> InjuryScreen(
                null,
                log.today,
                {
                    logActions.add(it)
                    if (stack.any { route -> route.place == Place.ADD }) done() else back()
                },
                back,
                first = route.argument.ifEmpty { null }?.let(LocalDate::parse) ?: log.today,
            )
            Place.EDIT_MARK -> {
                val mark = log.marks.find { it.id == route.argument }
                if (mark != null) {
                    InjuryScreen(mark.record, log.today, { logActions.correct(mark.id, it, mark.record); back() }, back)
                } else {
                    Gone(log, back)
                }
            }
            Place.DAY -> MarksScreen(
                LocalDate.parse(route.argument), log.marks, { open(Place.EDIT_MARK, it.id) }, { logActions.delete(it.id) }, back,
            )
            Place.ERASE -> EraseScreen(device, deviceActions, hasServer = sync.address != null, back)
            Place.RIDE_ONLY -> if (LocalIsTablet.current) BecomeRideOnlyScreen(device, deviceActions, sync, syncActions, back) else AddTabletScreen(device, deviceActions, back)
            Place.CONFLICTS -> ConflictScreen(sync, syncActions.settle, back)
            Place.EXERCISES -> ExercisesScreen(log, saving, logActions.saveExercises, { open(Place.EXERCISE, it) }, back)
            Place.EXERCISE -> {
                val exercise = log.exercises.find { it.id == route.argument }
                if (exercise != null || route.argument.isEmpty()) {
                    ExerciseScreen(exercise, log, saving, logActions.saveExercises, { open(Place.REPLACE, route.argument) }, back, back)
                } else {
                    Gone(log, back)
                }
            }
            Place.REPLACE -> {
                val old = log.exercises.find { it.id == route.argument }
                if (old != null) {
                    // Back to the list, because the page of the old exercise is no longer needed.
                    ExerciseScreen(null, log, saving, logActions.saveExercises, {}, { leaveFor(stack.dropLast(2)) }, back, replaces = old)
                } else {
                    Gone(log, back)
                }
            }
            Place.READINGS -> ReadingsScreen(Reading.valueOf(route.argument), log, logActions, back)
            Place.STATS -> StatsScreen(
                log,
                {
                    when (it) {
                        Stat.INJURIES -> open(Place.INJURY_LOG, "")
                        Stat.OPEN_WATER -> open(Place.SWIM_LOG, "")
                        else -> open(Place.STAT, it.name)
                    }
                },
                { open(Place.READINGS, Reading.WEIGHT.name) }, { open(Place.PHASE, it) },
                SetupActions({ open(Place.RACE, it) }, { open(Place.EQUIPMENT, it) }), back,
            )
            Place.STAT -> StatScreen(Stat.valueOf(route.argument), log, logActions, back)
            Place.INJURY_LOG -> InjuryLogScreen(log, { open(Place.EDIT_MARK, it.id) }, { open(Place.ADD_INJURY, it) }, logActions.delete, back)
            Place.SWIM_LOG -> SwimLogScreen(log, opened, { open(Place.ADD_SWIM, it) }, logActions.delete, back)
            Place.ADD_INJURY, Place.ADD_SWIM -> {
                val note = log.stats.find { it.id == route.argument }
                val save = { it: LogRecord ->
                    if (note != null) logActions.replace(note.id, it) else logActions.add(it)
                    back()
                }
                when {
                    note == null && route.argument.isNotEmpty() -> Gone(log, back)
                    route.place == Place.ADD_INJURY -> AddInjuryScreen(note?.record?.text, log.today, save, back)
                    else -> AddSwimScreen(note?.record, log.today, save, back)
                }
            }
            Place.PHASE -> {
                val phase = log.phases.find { it.id == route.argument }
                if (phase != null || route.argument.isEmpty()) PhaseScreen(phase, log, logActions, back) else Gone(log, back)
            }
            Place.EQUIPMENT -> {
                val part = log.equipment.find { it.id == route.argument }
                val isNew = route.argument in listOf(Equipment.SHOE, Equipment.CHAIN, Equipment.TIRES, Equipment.BRAKES)
                if (part != null || isNew) EquipmentScreen(part, part?.record?.kind ?: route.argument, log.today, logActions, back) else Gone(log, back)
            }
            Place.RACE -> {
                val race = log.races.find { it.id == route.argument }
                if (race != null || route.argument.isEmpty()) RaceScreen(race, log, logActions, back) else Gone(log, back)
            }
        }
    }

    val content = @Composable { states.SaveableStateProvider(route.toString()) { Shown() } }
    val isTablet = LocalIsTablet.current
    val choose = { tab: Tab ->
        monthlyReviews = false
        leaveFor(listOf(Route(tab.place)))
    }
    val needMe = setOfNotNull(Tab.SETTINGS.takeIf { log.racesNeedMe }, Tab.REPORTS.takeIf { log.reviewNeedsMe })
    // The tour starts once the user is on Home, so after User stats if they went there first (UI-18).
    LaunchedEffect(ui.wantsTour, route.place) { tour.follow(ui.wantsTour, route.place == Place.HOME) }
    // The tour presses its buttons itself.
    LaunchedEffect(tour.stop) { tour.stop?.let { stop -> Tab.entries.find { it.spot == stop.page }?.let(choose) } }
    CompositionLocalProvider(LocalTour provides tour) {
        Box {
            if (isTablet) {
                TabletMenu(stack.first().place, needMe, tour, choose, content)
            } else {
                Column {
                    Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                    // Hidden while typing, because it would only take room from the page.
                    if (WindowInsets.ime.getBottom(LocalDensity.current) == 0) PhoneBar(stack.first().place, needMe, choose)
                }
            }
            if (celebrating) Confetti { celebrating = false }
            TourOverlay(tour) {
                tour.end()
                actions.wantTour(false)
                leaveFor(listOf(Route(Place.HOME)))
            }
        }
    }
}

/** Deleted on the other device, or from yesterday, while it was open. */
@Composable
private fun Gone(log: LogUi, back: () -> Unit) = Page("Workout", back) {
    if (log.loaded) Text("This is no longer here.")
}

@Composable
private fun PhoneBar(current: Place, needMe: Set<Tab>, choose: (Tab) -> Unit) = Column(Modifier.background(Brick.panel)) {
    HorizontalDivider()
    Row(Modifier.fillMaxWidth()) {
        Tab.entries.forEach { tab ->
            val selected = tab.place == current
            Box(
                Modifier.weight(1f).height(60.dp).tourSpot(tab.spot).selectable(selected, role = Role.Tab) { choose(tab) },
                Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides if (selected) Brick.brick else Brick.dim) {
                    Badged(tab in needMe) { BrickIcon(tab.icon, tab.text) }
                }
            }
        }
    }
}

@Composable
private fun TabletMenu(current: Place, needMe: Set<Tab>, tour: Tour, choose: (Tab) -> Unit, content: @Composable () -> Unit) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    // During the tour, the menu stays open beside the page that it opened.
    val stop = tour.stop
    var wasInTour by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(stop, drawer.targetValue) {
        if (stop != null && stop >= TourStop.MENU && stop != TourStop.LAST) drawer.open() else if (wasInTour) drawer.close()
        wasInTour = stop != null
    }
    ModalNavigationDrawer(
        drawerState = drawer,
        // The tour dims the page itself.
        scrimColor = if (stop == null) DrawerDefaults.scrimColor else Color.Transparent,
        drawerContent = {
            ModalDrawerSheet(drawer, Modifier.width(280.dp), drawerContainerColor = Brick.panel) {
                Column(Modifier.padding(12.dp)) {
                    Tab.entries.forEach { tab ->
                        NavigationDrawerItem(
                            label = { Text(tab.text) },
                            icon = { Badged(tab in needMe) { BrickIcon(tab.icon, null) } },
                            selected = tab.place == current,
                            onClick = {
                                if (stop == null) scope.launch { drawer.close() }
                                choose(tab)
                            },
                            modifier = Modifier.tourSpot(tab.spot),
                        )
                    }
                }
            }
        },
    ) {
        CompositionLocalProvider(LocalOpenMenu provides { scope.launch { drawer.open() } }, LocalMenuBadge provides needMe.isNotEmpty(), content = content)
    }
}

@Composable
fun rideDetail(history: HistoryActions, rideId: String): RideDetail? {
    val detail by remember(history, rideId) { history.detail(rideId) }.collectAsState(null)
    return detail
}
