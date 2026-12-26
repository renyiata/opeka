package app.opeka.mobile.sync

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.ride.EndReason
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.StrengthSet
import app.opeka.core.strength.WeightUnit
import app.opeka.core.strength.WorkoutExercise
import app.opeka.core.uuidV7
import app.opeka.mobile.data.BodyWeight
import app.opeka.mobile.data.CustomWorkout
import app.opeka.mobile.data.Equipment
import app.opeka.mobile.data.Exercise
import app.opeka.mobile.data.InjuryCheck
import app.opeka.mobile.data.InjuryIllness
import app.opeka.mobile.data.LogStore
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.OwnPlanner
import app.opeka.mobile.data.PlanChange
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.Review
import app.opeka.mobile.data.ReviewAnswer
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Settings
import app.opeka.mobile.data.SleepScore
import app.opeka.mobile.data.TrainingReadiness
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.WeightPhase
import app.opeka.mobile.sync.SyncEngine.Outcome
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The app and the real server together. Runs only if OPEKA_TEST_SERVER is set, as in GitHub Actions:
 * .github/scripts/test-sync.sh starts a throwaway server and sets it.
 */
@RunWith(AndroidJUnit4::class)
class RealServerTest {
    private val address = System.getenv("OPEKA_TEST_SERVER").orEmpty()
    private val password = System.getenv("OPEKA_TEST_PASSWORD").orEmpty()
    private val api = ServerApi()
    private val phone = TestDevice("real-phone", api)
    private val tablet = TestDevice("real-tablet", api)

    @Before
    fun setUp() = assumeTrue(address.isNotEmpty())

    @After
    fun tearDown() = runBlocking {
        phone.close()
        tablet.close()
        Settings(ApplicationProvider.getApplicationContext()).clear()
    }

    private suspend fun TestDevice.syncs() = assertEquals(Outcome.DONE, engine.sync())

    /** UI-9: every kind of value, also those with a text or a unit. */
    private fun invented(stat: Stat) = when (stat.type) {
        Stat.Type.DATE -> UserStat(stat.wire, "2027-01-05", text = "2000-01-31")
        Stat.Type.CHOICE -> UserStat(stat.wire, "2027-01-05", text = stat.choices.first().first)
        Stat.Type.NOTE -> UserStat(stat.wire, "2027-01-05", text = "invented")
        Stat.Type.WEIGHT -> UserStat(stat.wire, "2027-01-05", 100.5, WeightUnit.LB)
        else -> UserStat(stat.wire, "2027-01-05", 100.0)
    }

    // LOG-1, LOG-3, LOG-4, LOG-9, CUST-1: the server accepts every kind of record as the app writes it
    @Test
    fun `log records, corrections and deletions travel between two devices`() = runBlocking {
        suspend fun turn(device: TestDevice, action: suspend TestDevice.() -> Unit = {}) {
            device.action()
            device.engine.login(address, password, "Test device")
            device.syncs()
        }
        val lift = Exercise("Invented", ExerciseKind.WEIGHT, sets = 2, reps = 8, weight = 100.5, weightUnit = WeightUnit.LB, step = 10.0)
        val hold = Exercise("Invented hold", ExerciseKind.TIMED, perSide = true, sets = 1, holdS = 30)
        val (liftId, holdId) = List(2) { uuidV7().toString() }
        val swim = LoggedWorkout(LoggedSport.SWIM, "2027-01-04", 1800, rpe = 4, distanceM = 1371.6, water = "pool")
        val strength = CustomWorkout(LoggedSport.STRENGTH, "CUSTOM - Strength", "2027-01-05", 1080, targetRpe = 52 / 7.0)
        val ride = CustomWorkout(LoggedSport.INDOOR_BIKE, "CUSTOM - Ride", "2027-01-05", 1800, workoutJson = "{}", replacesId = uuidV7().toString())
        val records = listOf(
            swim,
            strength,
            ride,
            // A test from a template has no effort of its own (CUST-2).
            CustomWorkout(LoggedSport.RUN, "Test", "2027-01-05", 3600, templateJson = """{"test":true}"""),
            InjuryIllness("injury", "2027-01-05", location = "knee", side = "left", severity = 3, notes = "invented"),
            InjuryIllness("illness", "2027-01-05", notes = "invented"),
            InjuryIllness("illness", "2027-01-03", endDay = "2027-01-04", fever = true, clearedOn = "2027-01-05", notClearedOn = "2027-01-04"),
            InjuryCheck(uuidV7().toString(), "2027-01-05", 3, walking = false),
            InjuryIllness("travel", "2027-02-01", endDay = "2027-02-05"),
            BodyWeight("2027-01-05", 100.1, WeightUnit.LB),
            SleepScore("2027-01-05", 50),
            TrainingReadiness("2027-01-05", 60),
            WeightPhase("gain", "2027-01-05", "2027-02-05", 0.1, WeightUnit.LB),
            WeightPhase("hold", "2027-02-06", "2027-03-05"),
            Race("Invented", "2027-05-01", Race.B, 1000.0, 40_000.5, 10_000.0, 0.0),
            Race("Over", "2026-05-01", Race.C, swimS = 1200, t1S = 100, bikeS = 4000, t2S = 60, runS = 3000),
            UserStat(Stat.WEEKDAY_EVENING.wire, "2027-01-05", 0.0),
            PlanChange("Easy run", newDay = "2027-01-07", part = "evening"),
            PlanChange("Swim", removed = true),
            LoggedWorkout(LoggedSport.RUN, "2027-01-05", 1800, durationEstimated = true, distanceM = 5000.0, shoeId = uuidV7().toString()),
            Equipment(Equipment.SHOE, "Invented shoe", lifespanM = 640_000.0, startM = 1000.5),
            Equipment(Equipment.CHAIN, "Invented chain", startM = 0.0, startDay = "2027-01-05", checkedM = 5.5),
            Equipment(Equipment.TIRES, "Invented tires", startDay = "2027-01-05"),
            Equipment(Equipment.BRAKES, "Invented brakes", brakeType = "disc"),
            *Stat.entries.map { invented(it) }.toTypedArray(),
            LoggedWorkout(
                LoggedSport.STRENGTH, "2027-01-05", 1800,
                setsJson = Json.encodeToString(listOf(lift.toDo(liftId), hold.toDo(holdId, insteadOf = liftId).copy(skipped = true, sets = emptyList()))),
            ),
        )
        lateinit var ids: List<String>
        turn(phone) { ids = records.map { log.add(it) } }
        assertEquals(0, phone.dao.unsynced().first())
        assertTrue("SYS-2: even without a plan yet", SeasonPlan.read(phone.dao.plan()?.json) != null)
        turn(tablet)
        val mine = tablet.log.entries.first().filter { it.id in ids }.associate { it.id to it.record }
        assertEquals(ids.zip(records).toMap(), mine)

        lateinit var recorded: String
        turn(tablet) {
            recorded = ride()
            log.correct(ids[0], swim.copy(rpe = 6, carbsG = 20), swim)
            log.delete(ids[1])
        }
        turn(tablet) { store.delete(recorded) }
        // GEAR-6: the server erases it, and both devices follow
        val shoe = ids[records.indexOfFirst { (it as? Equipment)?.kind == Equipment.SHOE }]
        turn(tablet) { log.delete(shoe) }
        // STR-2
        turn(tablet) { engine.saveOnServer { listOfNotNull(dao.permanentChange(liftId, lift.copy(weight = 105.0, lower = 0))) } }
        turn(phone)
        assertTrue("Invented" !in phone.dao.logRecord(shoe)!!.fieldsJson)
        val after = phone.log.entries.first().associate { it.id to it.record }
        assertEquals(swim.copy(rpe = 6, carbsG = 20), after[ids[0]])
        assertTrue(ids[1] !in after)
        assertEquals(lift.copy(weight = 105.0, lower = 0), after[liftId])
        assertEquals(hold, after[holdId])
        assertTrue(phone.dao.ride(recorded)!!.deleted)
        assertTrue(phone.store.history.first().none { it.id == recorded })
        // SYS-20: every kind of record is recognized as the same
        phone.engine.login(address, password, "Test device")
        val check = phone.switch.check()
        assertTrue("$check", check is RideOnlySwitch.Check.Safe)
    }

    // SYS-4, SYS-6
    @Test
    fun `rides, samples, answers and conflicts travel between two devices`() = runBlocking {
        // The devices share one settings file, so each logs in again before its turn.
        suspend fun turn(device: TestDevice, action: suspend TestDevice.() -> Unit = {}) {
            device.action()
            device.engine.login(address, password, "Test device")
            device.syncs()
        }
        turn(phone)
        val id = phone.ride()
        turn(phone)
        assertEquals(0, phone.dao.unsynced().first())
        turn(tablet)
        assertEquals(phone.dao.samples(id), tablet.dao.samples(id))
        assertEquals(phone.dao.events(id), tablet.dao.events(id))
        assertEquals(phone.dao.ride(id)!!.revisionId, tablet.dao.ride(id)!!.revisionId)

        // Different fields merge; the same field with different values is a conflict.
        turn(phone) { store.answer(id, RideAnswers(rpe = 5)) }
        turn(tablet) { store.answer(id, RideAnswers(rpe = 7, notes = "invented: é, \"quoted\"")) }
        val ride = tablet.dao.ride(id)!!
        assertEquals(5, ride.rpe)
        assertEquals("invented: é, \"quoted\"", ride.notes)
        val conflict = tablet.dao.conflicts().first().single { it.ride.id == id }
        assertEquals("7", conflict.otherJson)
        assertTrue(tablet.engine.settle(conflict.id, keepOther = true, checkNotNull(ride.revisionId)))
        assertEquals(7, tablet.dao.ride(id)!!.rpe)
        turn(phone)
        assertEquals(7, phone.dao.ride(id)!!.rpe)
        assertEquals(0, phone.dao.conflicts().first().count { it.ride.id == id })
    }

    // SYS-18 to SYS-21
    @Test
    fun `a ride-only tablet sends its rides and gets nothing else`() = runBlocking {
        phone.engine.login(address, password, "Test phone")
        phone.log.add(UserStat(Stat.FTP.wire, "2027-01-05", 140.0))
        phone.log.add(BodyWeight("2027-01-05", 100.1, WeightUnit.LB))
        phone.syncs()
        val asPhone = checkNotNull(phone.server.current())

        val code = api.newCode(asPhone).code
        // The tablet has settings of its own. With the phone's, enrolling would end the phone's login.
        Settings(ApplicationProvider.getApplicationContext()).clear()
        tablet.rideOnly.enroll(ChosenServer(address), code, "Test tablet")
        val id = tablet.ride()
        tablet.store.answer(id, RideAnswers(rpe = 10, avgHr = 111))
        assertEquals(Outcome.DONE, tablet.rideOnly.sync())
        assertEquals("only the FTP", listOf("user_stat"), tablet.dao.allLogRecords().map { it.type })
        assertEquals(0, tablet.dao.unsynced().first())
        val samples = tablet.dao.samples(id)
        assertEquals("not in a backup yet", 5, samples.size)
        val asTablet = checkNotNull(tablet.server.current())
        for (refused in listOf<suspend () -> Unit>({ api.pull(asTablet, 0) }, { api.newCode(asTablet) }, { api.backUp(asTablet) })) {
            assertEquals(SyncProblem.SERVER, runCatching { refused() }.exceptionOrNull().let { it as SyncException }.problem)
        }

        // The backup's time has whole seconds, and it must be later than the ride.
        Thread.sleep(1_100)
        api.backUp(asPhone)
        assertEquals(Outcome.DONE, tablet.rideOnly.sync())
        assertEquals(emptyList<String>(), tablet.dao.allRideIds())
        assertTrue(tablet.dao.samples(id).isEmpty())

        phone.server.save(asPhone)
        phone.syncs()
        val ride = phone.dao.ride(id)!!
        assertEquals(listOf<Any?>(10, 111, true, null), listOf(ride.rpe, ride.avgHr, ride.reasonNeeded, ride.endReason))
        assertEquals(samples, phone.dao.samples(id))
        phone.store.answer(id, RideAnswers(rpe = 10, reason = EndReason.TIME), RideAnswers(rpe = 10))
        phone.syncs()
        assertEquals(false, phone.dao.ride(id)!!.reasonNeeded)
        assertEquals("time", phone.dao.ride(id)!!.endReason)
        // REV-9: the route is there, and nothing was planned yet that could be reviewed.
        assertEquals("[]", phone.dao.syncState()!!.reviewsJson)
        assertEquals("[]", phone.dao.syncState()!!.monthsJson)
    }

    // SYS-20
    @Test
    fun `a full device is found to be the same on the server`() = runBlocking {
        tablet.engine.login(address, password, "Test tablet")
        val declined = tablet.ride()
        tablet.log.add(BodyWeight("2027-01-05", 100.1, WeightUnit.LB))
        tablet.store.answer(declined, RideAnswers(rpe = 5, notes = "invented: é"))
        val found = tablet.switch.check()
        assertTrue("$found", found is RideOnlySwitch.Check.Safe)
    }

    // SYS-24: weeks of planning and reviews without a server, then a server
    @Test
    fun `the server accepts all that a device did by itself`() = runBlocking {
        val monday = LocalDate.parse("2027-01-11")
        var today = monday.minusDays(3)
        val log = LogStore(phone.own) { today }
        val planner = OwnPlanner(phone.own, { false }, { today }, { "Europe/Berlin" })
        listOf(Stat.WEEKDAY_MORNING, Stat.WEEKDAY_EVENING, Stat.WEEKEND_MORNING, Stat.WEEKEND_EVENING).forEach { log.add(UserStat(it.wire, today.toString(), 7200.0)) }
        log.add(UserStat(Stat.LEVEL.wire, today.toString(), text = "intermediate"))
        log.add(UserStat(Stat.FIRST_WEEK.wire, today.toString(), text = "level"))
        log.add(UserStat(Stat.TRAINING_FOR.wire, today.toString(), text = "sprint"))
        val press = log.add(Exercise("Own press", ExerciseKind.WEIGHT, sets = 3, reps = 10, weight = 40.0, weightUnit = WeightUnit.LB, upperA = 1, upperB = 1))
        val shoe = log.add(Equipment(Equipment.SHOE, "Own shoe", lifespanM = 20_000.0))
        planner.update()
        for (week in 0L..3L) {
            val first = monday.plusWeeks(week)
            today = first.plusDays(6)
            val planned = checkNotNull(SeasonPlan.read(phone.dao.plan()?.json)).workouts.filter { it.day >= first.toString() && it.day <= today.toString() }
            for (one in planned.filter { it.sport == LoggedSport.RUN || it.sport == LoggedSport.SWIM }) {
                val isRun = one.sport == LoggedSport.RUN
                log.add(LoggedWorkout(one.sport, one.day, one.minutes * 60L, rpe = 9, distanceM = one.minutes * 150.0, shoeId = shoe.takeIf { isRun }, planId = one.id, planJson = Json.encodeToString(one)))
            }
            val sets = listOf(WorkoutExercise(press, "Own press", ExerciseKind.WEIGHT, targetSets = 3, targetReps = 10, targetWeight = 40.0, weightUnit = WeightUnit.LB, sets = List(3) { StrengthSet(10, weight = 40.0, done = true) }))
            log.add(LoggedWorkout(LoggedSport.STRENGTH, first.plusDays(1).toString(), 1800, rpe = 6, setsJson = Json.encodeToString(sets)))
            today = first.plusWeeks(1)
            planner.update()
            val review = checkNotNull(Review.read(phone.own.watchOwn().first()?.reviewsJson)).first()
            planner.answerReview(review.id, review.waiting(today).map { ReviewAnswer(it.id, "approve") })
            review.toCheck(today).forEach { planner.answerCheck(review.id, it.id, "good") }
        }
        suspend fun mine() = phone.log.entries.first().associate { it.id to it.record }
        val before = mine()
        assertTrue("a review changed it", (before.getValue(press) as Exercise).weight != 40.0)
        assertTrue("I answered a review about it", (before.getValue(shoe) as Equipment).checkedM != null)

        phone.engine.login(address, password, "Test phone")
        phone.syncs()
        assertEquals(0, phone.dao.rejectedCount())
        assertEquals(0, phone.dao.unsynced().first())
        assertEquals("the plan is now the server's", true, phone.dao.plan()?.tag?.isNotEmpty())
        tablet.engine.login(address, password, "Test tablet")
        tablet.syncs()
        val there = tablet.log.entries.first().associate { it.id to it.record }
        assertEquals(before, there.filterKeys { it in before })
    }
}
