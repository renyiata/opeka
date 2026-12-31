package app.opeka.mobile.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import app.opeka.core.DisplayUnit
import app.opeka.core.planning.NewRules
import app.opeka.core.planning.Refusal
import app.opeka.core.planning.SETTLING_IN
import app.opeka.core.planning.SETTLING_KEPT
import app.opeka.core.workout.USUAL_POOL_PACE_S
import app.opeka.mobile.data.BikeLthr
import app.opeka.mobile.data.BodyWeight
import app.opeka.mobile.data.CustomWorkout
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.Equipment
import app.opeka.mobile.data.Exercise
import app.opeka.mobile.data.Health
import app.opeka.mobile.data.InjuryCheck
import app.opeka.mobile.data.InjuryIllness
import app.opeka.mobile.data.LogEntry
import app.opeka.mobile.data.LogRecord
import app.opeka.mobile.data.LogStore
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.MaxHr
import app.opeka.mobile.data.MonthReview
import app.opeka.mobile.data.OwnShownRow
import app.opeka.mobile.data.PlanChange
import app.opeka.mobile.data.PlanNeeds
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.RaceEstimate
import app.opeka.mobile.data.RecordWork
import app.opeka.mobile.data.Review
import app.opeka.mobile.data.ReviewAnswer
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.RideMetricRow
import app.opeka.mobile.data.RideStore
import app.opeka.mobile.data.RideSummary
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.SeriesPlanner
import app.opeka.mobile.data.Settings
import app.opeka.mobile.data.SleepScore
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.StrengthWorkout
import app.opeka.mobile.data.SyncStateRow
import app.opeka.mobile.data.TimeToTrain
import app.opeka.mobile.data.TrainingReadiness
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.Wear
import app.opeka.mobile.data.WeightPhase
import app.opeka.mobile.data.dayWorkouts
import app.opeka.mobile.data.isHard
import app.opeka.mobile.data.isRampTest
import app.opeka.mobile.data.newWarnings
import app.opeka.mobile.data.plain
import app.opeka.mobile.data.planChanges
import app.opeka.mobile.data.plannedIn
import app.opeka.mobile.data.removedWorkouts
import app.opeka.mobile.data.sessions
import app.opeka.mobile.ride.RideService
import app.opeka.mobile.sync.PlanWorker
import app.opeka.mobile.sync.SyncException
import app.opeka.mobile.sync.SyncWorker
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Injury, illness or travel. */
data class Mark(val id: String, val record: InjuryIllness) {
    val first: LocalDate get() = LocalDate.parse(record.day)
    val last: LocalDate get() = record.endDay?.let(LocalDate::parse) ?: first
    val isTravel get() = record.kind == "travel"

    fun covers(day: LocalDate) = day in first..last
}

/** A record of one kind with its ID. */
data class Saved<out T : LogRecord>(val id: String, val record: T)

private inline fun <reified T : LogRecord> List<LogEntry>.only(): List<Saved<T>> =
    mapNotNull { entry -> (entry.record as? T)?.let { Saved(entry.id, it) } }

data class LogUi(
    val today: LocalDate,
    /** Oldest first: every completed workout, and every planned one that isn't done. */
    val workouts: List<DayWorkout> = emptyList(),
    val marks: List<Mark> = emptyList(),
    /** Every reading, oldest first. If a day has two, from two devices, the last one counts. */
    val weights: List<Saved<BodyWeight>> = emptyList(),
    val sleep: List<Saved<SleepScore>> = emptyList(),
    val readiness: List<Saved<TrainingReadiness>> = emptyList(),
    val exercises: List<Saved<Exercise>> = emptyList(),
    /** Oldest first, so the last one of each [Stat] applies now. */
    val stats: List<Saved<UserStat>> = emptyList(),
    val phases: List<Saved<WeightPhase>> = emptyList(),
    val races: List<Saved<Race>> = emptyList(),
    /** This device never had a server, so it makes the plan itself (SYS-24). */
    val plansItself: Boolean = false,
    /** The last try to update the plan failed (SYS-24). */
    val planFailed: Boolean = false,
    /** What a new version of the app would change in the plan (LIB-7). Only without a server. */
    val newRules: NewRules? = null,
    /** Null until the server has sent one. */
    val estimate: RaceEstimate? = null,
    /** Every weekly review, newest first (REV-9). */
    val reviews: List<Review> = emptyList(),
    val months: List<MonthReview> = emptyList(),
    /** All equipment, oldest first (GEAR-1). */
    val equipment: List<Saved<Equipment>> = emptyList(),
    /** The wear by the ID of the equipment. */
    val wear: Map<String, Wear> = emptyMap(),
    /** Null until the server has sent one. Its workouts are in [workouts]. */
    val plan: SeasonPlan? = null,
    /** Workouts that were removed from today on, and all plan changes by the ID they belong to (CAL-4). */
    val removed: List<DayWorkout> = emptyList(),
    val changes: Map<String, PlanChange> = emptyMap(),
    val checks: List<Saved<InjuryCheck>> = emptyList(),
    /** Cards on Home that were answered. */
    val dismissed: Set<String> = emptySet(),
    /** True until a new user has chosen what to enter in the morning. */
    val asksMorning: Boolean = false,
    val series: SeriesPlanner = SeriesPlanner(emptyList(), workouts, plan, today),
    val morningOff: Set<Reading> = emptySet(),
    /** The values calculated from the samples of each ride. */
    val metrics: Map<String, RideMetricRow> = emptyMap(),
    /** False until the database has answered. */
    val loaded: Boolean = false,
) {
    /** The sessions left today (UI-2). A brick stays until both parts are done. */
    val left get() = workouts.filter { it.day == today }.sessions().filter { session -> session.any { !it.isDone } }

    val health by lazy { Health(today, marks.map { it.id to it.record }, checks.map { it.record }, workouts, plan) }

    /** An injury and today's run, which another sport can replace (PAIN-2). */
    val runOffer get() = health.otherSport?.takeIf { (_, run) -> keepKey(run.id) !in dismissed }

    /**
     * Shown from the first day back. During the break the server counts as if there was training today, so only if that
     * sport is planned.
     */
    val breaks get() = plan?.breaks.orEmpty().filter { one ->
        one.key !in dismissed && (one.back < today.toString() || workouts.any { it.day == today && it.sport.plain() == one.sport })
    }

    /**
     * Plan changes after the last workouts (CAL-26). Shown until the changed workout is over, or the user has read or
     * undone them.
     */
    val settled: List<SeasonPlan.Settled> get() {
        val kept = stats.filter { it.record.name == SETTLING_KEPT }.map { it.record.text }.toSet()
        return plan?.settled.orEmpty().filter { it.until >= today.toString() && it.id !in kept && settledKey(it.id) !in dismissed }
    }

    /** The level went up automatically in the last weeks (CAL-30). Shown until the user has read or undone it. */
    val levelUp: Saved<UserStat>? get() = stats.lastOrNull { it.record.name == LEVEL_UP }?.takeIf {
        LocalDate.parse(it.record.day) > today.minusWeeks(LEVEL_SHOWN_WEEKS) && history(Stat.LEVEL).lastOrNull()?.record?.text == it.record.text && levelKey(it.id) !in dismissed
    }

    /** The plan begins on the day of the first start, not on a Monday (CAL-25). */
    val startsAtOnce get() = stats.any { it.record.name == SETTLING_IN }

    /** Rides from the ride-only tablet that were cut short or felt unusual (SYS-21), oldest first. */
    val reasonsNeeded get() = workouts.filter { it.ride?.reasonNeeded == true }

    /** Ramp tests from the other device in the last days, while no FTP was saved since (TEST-1). */
    val newTests get() = workouts.filter { one ->
        one.ride?.samplesFollow == true && one.isRampTest && one.day > today.minusDays(TEST_SHOWN_DAYS) &&
            history(Stat.FTP).lastOrNull()?.let { LocalDate.parse(it.record.day) < one.day } != false
    }

    /** Rules that would be broken by having [added] instead of [instead] (CAL-4). */
    fun warnings(added: List<DayWorkout>, instead: List<DayWorkout>): List<String> {
        val gone = instead.map { it.id }.toSet()
        // A missed workout puts no load on a day or a week.
        val now = workouts.filter { it.isDone || it.day >= today }
        val time = TimeToTrain(stats.map { it.record })
        // No hard run in the first weeks (P3).
        val tooEarly = added.any { it.sport == LoggedSport.RUN && it.isHard && it.content?.test != true } && history(Stat.RUN_THRESHOLD).isEmpty()
        return listOfNotNull("Until your first run test, all runs should be easy.".takeIf { tooEarly }) +
            newWarnings(now, now.filter { it.id !in gone } + added, races.map { it.record }, time, plan?.weeks.orEmpty())
    }

    /** The plan needs an A race or another goal, or has one race too many (CAL-16). */
    val racesNeedMe: Boolean get() {
        val coming = Race.comingARaces(races.map { it.record }, today).size
        return loaded && (coming > 1 || coming == 0 && history(Stat.TRAINING_FOR).isEmpty())
    }

    private val isBeginner get() = history(Stat.LEVEL).lastOrNull()?.record?.text == "beginner"

    /**
     * A beginner trains for 4 weeks before the first test (TEST-8). Everyone can still enter an FTP or use a test they
     * know.
     */
    val firstTestIsDue: Boolean get() {
        if (!isBeginner) return true
        val first = workouts.firstOrNull { it.isDone && it.sport != LoggedSport.STRENGTH }?.day ?: return false
        return first <= today.minusWeeks(BEGINNER_FIRST_TEST_WEEKS)
    }

    /** What is missing before the first plan (UI-14). Null if there is one, or if the card was hidden. */
    val planNeeds: List<String>? get() {
        if (!loaded || plan?.workouts?.isNotEmpty() == true || PLAN_NEEDS in dismissed) return null
        val trained = workouts.filter { it.isDone && it.sport != LoggedSport.STRENGTH }.map { it.day }
        return PlanNeeds.missing(today, stats.mapNotNull { it.record.stat }.toSet(), races.map { it.record }, trained, history(Stat.FIRST_WEEK).map { LocalDate.parse(it.record.day) }, isBeginner)
    }

    /** Whether a review still needs an answer (REV-9): until everything is answered, or Monday is over. */
    val reviewNeedsMe get() = reviews.any { it.needsMe(today) }

    val shoes get() = equipment.filter { it.record.kind == Equipment.SHOE }

    /** The newest, should two devices have entered one. */
    fun part(kind: String) = equipment.lastOrNull { it.record.kind == kind }

    /** Until the first sync, the wear that was entered. */
    fun wearOf(id: String, part: Equipment) = wear[id]?.wearM ?: part.startM

    /** The total stress of the workouts in the week before this Monday. Null if none of them has a value. */
    fun stressBefore(monday: LocalDate): Double? =
        workouts.filter { it.isDone && it.day >= monday.minusWeeks(1) && it.day < monday }.mapNotNull { it.stress }.takeIf { it.isNotEmpty() }?.sum()

    /** Everything done from [first] until the day [end]. */
    fun doneIn(first: LocalDate, end: LocalDate) = workouts.filter { it.isDone && it.day >= first && it.day < end }

    /** The planned load of each sport from [first] until the day [end] (REV-11). */
    fun plannedLoad(first: LocalDate, end: LocalDate): Map<SportKind, Double> =
        plan?.plannedIn(first, end, changes, exercises.map { it.id to it.record }).orEmpty()
            .groupBy { it.sport.kind }.mapValues { (_, same) -> same.sumOf { it.stress ?: 0.0 } }

    /** How far back the monthly review compares, from Settings. */
    fun reviewWeeks(which: MonthReview.Weeks): Int =
        stats.lastOrNull { it.record.name == which.wire }?.record?.value?.toInt() ?: which.usual

    val maxHr get() = MaxHr(stats.map { it.record }, today)
    val bikeLthr get() = BikeLthr(stats.map { it.record })

    /** All injuries, newest first (UI-9). */
    val injuries get() = marks.filter { it.record.kind == "injury" }.sortedByDescending { it.first }

    /** Every logged swim in open water, newest first (UI-9). */
    val openWaterSwims get() = workouts.filter { it.log != null && it.isOpenWater }.asReversed()

    /** Every value of one kind, oldest first. */
    fun history(stat: Stat) = stats.filter { it.record.stat == stat }

    /**
     * Seconds per meter, to turn a distance into time (CUST-7): the easy run pace, or the pool pace as the plan finds
     * it (P55). Null for a run without a pace, and for every other sport.
     */
    fun secondsPerMeter(sport: LoggedSport): Double? = when (sport) {
        LoggedSport.RUN -> history(Stat.RUN_PACE).lastOrNull()?.record?.value?.let { it / DisplayUnit.MILES.toStored(1.0) }
        LoggedSport.SWIM -> {
            val first = workouts.filter { it.sport == sport && it.log != null && !it.isOpenWater && (it.log.distanceM ?: 0.0) > 0 && it.log.durationEstimated != true }.minByOrNull { it.day }?.log
            history(Stat.POOL_PACE).lastOrNull()?.record?.value?.let { it / DisplayUnit.YARDS.toStored(100.0) }
                ?: first?.let { it.durationS / checkNotNull(it.distanceM) }
                ?: (USUAL_POOL_PACE_S / DisplayUnit.YARDS.toStored(100.0))
        }
        else -> null
    }

    /**
     * The target swim pace for the distance of the next A race (P2). Only a reference, because RPE decides. Null if
     * either is missing.
     */
    val raceSwimPace: UserStat? get() {
        val target = history(Stat.TARGET_SWIM).lastOrNull()?.record?.value ?: return null
        val meters = Race.comingARaces(races.map { it.record }, today).minByOrNull { it.day }?.swimM?.takeIf { it > 0 } ?: return null
        return UserStat(Stat.POOL_PACE.wire, today.toString(), target / DisplayUnit.YARDS.fromStored(meters) * 100)
    }

    /** In the order they are done. */
    fun exercisesOf(workout: StrengthWorkout) =
        exercises.filter { it.record.position(workout) != null }.sortedWith(compareBy({ it.record.position(workout) }, { it.id }))

    companion object {
        /** As many days as the times of a race (RACE-1). */
        private const val TEST_SHOWN_DAYS = 3L

        /** The weeks of training before a beginner's first test (P55). */
        private const val BEGINNER_FIRST_TEST_WEEKS = 4L
        private const val LEVEL_SHOWN_WEEKS = 4L

        fun of(entries: List<LogEntry>, rides: List<RideSummary>, metrics: Map<String, RideMetricRow>, today: LocalDate, zone: ZoneId, plan: SeasonPlan? = null) =
            of(entries, dayWorkouts(entries, rides, metrics.mapNotNull { (id, it) -> it.stress?.let { stress -> id to stress } }.toMap(), today, zone, plan), metrics, today, plan)

        private fun of(entries: List<LogEntry>, workouts: List<DayWorkout>, metrics: Map<String, RideMetricRow>, today: LocalDate, plan: SeasonPlan?) = LogUi(
            today = today,
            workouts = workouts,
            plan = plan,
            removed = removedWorkouts(entries, today, plan),
            changes = planChanges(entries),
            marks = entries.only<InjuryIllness>().map { Mark(it.id, it.record) },
            checks = entries.only(),
            weights = entries.only(),
            sleep = entries.only(),
            readiness = entries.only(),
            exercises = entries.only(),
            stats = entries.only(),
            phases = entries.only(),
            races = entries.only(),
            series = SeriesPlanner(entries, workouts, plan, today, ::enteredDistance),
            equipment = entries.only<Equipment>().sortedBy { it.id },
            metrics = metrics,
            loaded = true,
        )
    }
}

/** A permanent change to an exercise, or a new one with an ID that is not known yet. */
data class ExerciseChange(val id: String, val exercise: Exercise)

/** Saving exercises or answering a review needs the server if there is one, so it can take a moment or fail (STR-2, ADJ-6). */
data class ServerSaving(val busy: Boolean = false, val message: String? = null)

class LogActions(
    val add: (LogRecord) -> Unit = {},
    /** Saves what differs between the record and the one that was shown. */
    val correct: (id: String, record: LogRecord, shown: LogRecord) -> Unit = { _, _, _ -> },
    /** Call this only after the user confirmed it (LOG-9). */
    val delete: (String) -> Unit = {},
    /** With the ID of a planned workout or a whole brick. */
    val changePlan: (id: String, change: PlanChange) -> Unit = { _, _ -> },
    /** Several records at once (CAL-31). */
    val saveAll: (List<RecordWork>) -> Unit = {},
    /** Saves a new record and removes the one with this ID. */
    val replace: (id: String, record: LogRecord) -> Unit = { _, _ -> },
    /** A permanent change, so it needs the server if there is one. Calls [saved] once it is saved there. */
    val saveExercises: (List<ExerciseChange>, saved: () -> Unit) -> Unit = { _, _ -> },
    /** Needs the server too. */
    val answerReview: (reviewId: String, List<ReviewAnswer>) -> Unit = { _, _ -> },
    /** Hides a card on Home on this device. */
    val dismiss: (String) -> Unit = {},
    /** What may explain a stall, or null to take that back. */
    val explainStall: (reviewId: String, causes: List<String>?) -> Unit = { _, _ -> },
    /** Answers an equipment check with `good`, `replaced` or `discarded` (GEAR-6). */
    val answerCheck: (reviewId: String, equipmentId: String, answer: String) -> Unit = { _, _, _ -> },
    /** Applies new rules (LIB-7), with the ID of the [NewRules] on the screen. */
    val useNewRules: (id: String) -> Unit = {},
    /** What Home should not ask for in the morning (WT-1). */
    val chooseMorning: (off: Set<Reading>) -> Unit = {},
)

/** Saved when the card with what the plan needs was hidden. */
const val PLAN_NEEDS = "plan-needs"

/** The same for a note about a workout of the first weeks. */
fun settledKey(id: String) = "settled-$id"

fun levelKey(id: String) = "level-$id"

/** The user stat with the level that was reached by training (CAL-30). */
const val LEVEL_UP = "level_up"

/** Everything logged and everything to do today. */
class LogViewModel(app: Application) : AndroidViewModel(app) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dao = RideDatabase.get(app).own()
    private val planner = PlanWorker.planner(app)
    private val log = LogStore(dao)
    private val rides = RideStore(dao)
    private val settings = Settings(app)

    private val engine by lazy { SyncWorker.newEngine(app) }

    private val mutableSaving = MutableStateFlow(ServerSaving())
    val saving: StateFlow<ServerSaving> = mutableSaving

    private val mutableAnswering = MutableStateFlow(ServerSaving())
    val answering: StateFlow<ServerSaving> = mutableAnswering

    private val planFailed = MutableStateFlow(false)

    private val mutableUi = MutableStateFlow(LogUi(LocalDate.now()))
    val ui: StateFlow<LogUi> = mutableUi

    init {
        scope.launch {
            // A value from the server, or from this device if there never was one (SYS-24).
            fun <T> made(server: (SyncStateRow) -> T, here: (OwnShownRow) -> T): Flow<T?> =
                combine(dao.watchState(), dao.watchOwn()) { state, own -> if (state != null) server(state) else own?.let(here) }.distinctUntilChanged()
            val estimate = made({ it.estimateJson }, { it.estimateJson }).map(RaceEstimate::read)
            val reviews = made({ it.reviewsJson }, { it.reviewsJson }).map { Review.read(it).orEmpty() }
            val fromServer = combine(estimate, reviews, dao.watchPlan().distinctUntilChanged().map { SeasonPlan.read(it?.json) }, ::Triple)
            val months = made({ it.monthsJson }, { it.monthsJson }).map { MonthReview.read(it).orEmpty() }
            val wear = made({ it.equipmentJson }, { it.equipmentJson }).map { found -> Wear.read(found).orEmpty().associateBy { it.id } }
            combine(log.entries, rides.history, rides.metrics, days(), fromServer) { entries, history, metrics, today, (newest, all, plan) ->
                LogUi.of(entries, history, metrics, today, ZoneId.systemDefault(), plan).copy(estimate = newest, reviews = all)
            }.combine(months) { all, found -> all.copy(months = found) }.combine(wear) { all, found -> all.copy(wear = found) }.combine(settings.dismissed) { all, dismissed -> all.copy(dismissed = dismissed) }
                .combine(settings.asksMorning) { all, asks -> all.copy(asksMorning = asks) }
                .combine(settings.morningOff) { all, off -> all.copy(morningOff = Reading.entries.filter { it.name in off }.toSet()) }
                .combine(dao.watchState().map { it == null }.distinctUntilChanged()) { all, alone -> all.copy(plansItself = alone) }
                .combine(planFailed) { all, failed -> all.copy(planFailed = failed) }
                .combine(made({ null }, { it.newRulesJson })) { all, found -> all.copy(newRules = readNewRules(found)) }.flowOn(Dispatchers.Default).collect { mutableUi.value = it }
        }
        // Adds what a weekly workout still lacks, for example after the plan got a week more (CAL-31). Not during a
        // ride.
        scope.launch(Dispatchers.Default) {
            combine(ui, RideService.active.map { it == null }.distinctUntilChanged()) { shown, isFree -> shown.series.takeIf { isFree && shown.loaded && it.isNeeded } }
                .filterNotNull().distinctUntilChanged().conflate().collect { series ->
                    val work = series.due(log.deletedIds())
                    if (work.isNotEmpty()) saveAll(work)
                }
        }
        scope.launch(Dispatchers.Default) { PlanAdvice.prepare() }
        // Again after every change, because samples from the other device can arrive later.
        scope.launch(Dispatchers.Default) { rides.history.collect(rides::calculateMetrics) }
        // Updates the plan of this device (SYS-24): at the start, after every change, on a new day and after a ride.
        // With a server it does nothing.
        scope.launch(Dispatchers.Default) {
            // Also right after the user disconnected the server.
            val isAlone = dao.watchState().map { it == null }.distinctUntilChanged().onEach { if (it) PlanWorker.regularly(app) }
            combine(log.entries.distinctUntilChanged(), rides.history.distinctUntilChanged(), days(), RideService.active.map { it == null }.distinctUntilChanged(), isAlone) { _, _, _, _, _ -> }
                .conflate().collect { planFailed.value = !planner.update() }
        }
    }

    /** Today, and the new day soon after midnight, also if the device slept through it. */
    private fun days(): Flow<LocalDate> = flow {
        while (true) {
            emit(LocalDate.now())
            delay(CLOCK_CHECK_MS)
        }
    }.distinctUntilChanged()

    /** A custom workout is never for a past day (CUST-5), also if the page was opened before midnight. */
    fun add(record: LogRecord) = change {
        log.add(if (record is CustomWorkout) record.copy(day = maxOf(record.day, LocalDate.now().toString())) else record)
    }

    fun correct(id: String, record: LogRecord, shown: LogRecord) = change { log.correct(id, record, shown) }

    fun delete(id: String) = change { log.delete(id) }

    fun replace(id: String, record: LogRecord) = change { log.replace(id, record) }

    fun changePlan(id: String, planChange: PlanChange) = change { log.changePlan(id, planChange) }

    fun saveAll(work: List<RecordWork>) = change { log.saveAll(work) }

    fun dismiss(key: String) {
        scope.launch { settings.dismiss(key) }
    }

    fun chooseMorning(off: Set<Reading>) {
        scope.launch { settings.setMorningOff(off.map { it.name }.toSet()) }
    }

    fun saveExercises(changes: List<ExerciseChange>, saved: () -> Unit) = saving(mutableSaving, saved) {
        if (planner.isInCharge()) {
            changes.forEach { log.saveExercise(it.id, it.exercise) }
        } else {
            engine.saveOnServer { changes.mapNotNull { dao.permanentChange(it.id, it.exercise) } }
        }
    }

    fun answerReview(reviewId: String, answers: List<ReviewAnswer>) = saving(mutableAnswering) {
        if (planner.isInCharge()) planner.answerReview(reviewId, answers) else engine.answerReview(reviewId, answers)
    }

    fun explainStall(reviewId: String, causes: List<String>?) = saving(mutableAnswering) {
        if (planner.isInCharge()) planner.explainStall(reviewId, causes) else engine.explainStall(reviewId, causes)
    }

    fun answerCheck(reviewId: String, equipmentId: String, answer: String) = saving(mutableAnswering) {
        if (planner.isInCharge()) planner.answerCheck(reviewId, equipmentId, answer) else engine.answerCheck(reviewId, equipmentId, answer)
    }

    fun useNewRules(id: String) = saving(mutableAnswering) { planner.useNewRules(id) }

    private fun saving(state: MutableStateFlow<ServerSaving>, saved: () -> Unit = {}, action: suspend () -> Unit) {
        if (state.value.busy) return
        state.value = ServerSaving(busy = true)
        scope.launch {
            val message = try {
                withContext(Dispatchers.IO) { action() }
                null
            } catch (e: SyncException) {
                "Not saved. ${e.problem.text()}"
            } catch (e: Refusal) {
                "Not saved. ${e.message}"
            }
            state.value = ServerSaving(message = message)
            if (message == null) saved()
        }
    }

    override fun onCleared() = scope.cancel()

    private fun change(action: suspend () -> Unit) {
        scope.launch {
            action()
            SyncWorker.soon(getApplication())
        }
    }

    /** Null also if an earlier version of the app wrote it in another way. It is then written again. */
    private fun readNewRules(json: String?): NewRules? = try {
        json?.let { Json.decodeFromString<NewRules>(it) }
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val CLOCK_CHECK_MS = 10_000L
    }
}
