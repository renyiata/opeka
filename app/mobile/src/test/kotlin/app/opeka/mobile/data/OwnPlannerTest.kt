package app.opeka.mobile.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.planning.ActiveLibrary
import app.opeka.core.planning.Library
import app.opeka.core.planning.NewRules
import app.opeka.core.planning.Refusal
import app.opeka.core.planning.Shown
import app.opeka.core.ride.NewRide
import app.opeka.core.ride.RideEnd
import app.opeka.core.ride.RideEvent
import app.opeka.core.ride.RideSample
import app.opeka.core.ride.RideSnapshot
import app.opeka.core.ride.RideStatus
import app.opeka.core.ride.RideUpdate
import app.opeka.core.ride.WorkoutPosition
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.StrengthSet
import app.opeka.core.strength.WeightUnit
import app.opeka.core.strength.WorkoutExercise
import app.opeka.core.uuidV7
import app.opeka.core.workout.SampleWorkouts
import app.opeka.mobile.sync.FakeCipher
import app.opeka.mobile.sync.FakeServer
import app.opeka.mobile.sync.ServerApi
import app.opeka.mobile.sync.ServerSettings
import app.opeka.mobile.sync.SyncEngine
import app.opeka.mobile.ui.LEVELS
import app.opeka.mobile.ui.kind
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Plans without a server (SYS-24). CoachTest in core tests that the plans and reviews are right. */
@RunWith(AndroidJUnit4::class)
class OwnPlannerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    // The app's own file, so that it can be asked whether it is empty.
    private val database = RideDatabase.get(context)
    private val dao = database.own()
    private val monday = LocalDate.parse("2027-02-08")
    private var today = monday.minusDays(3)
    private var rideIsOpen = false
    private var library = ActiveLibrary.bundled()
    private val log = LogStore(dao) { today }
    private val rides = RideStore(dao) { ZoneOffset.UTC }
    private val press = Exercise("Press", ExerciseKind.WEIGHT, sets = 3, reps = 10, weight = 40.0, weightUnit = WeightUnit.LB, upperA = 1, upperB = 1)

    @After
    fun tearDown() {
        RideDatabase.closeShared()
        context.deleteDatabase(RideDatabase.FILE_NAME)
        runBlocking { Settings(context).clear() }
    }

    /** As after a new start of the app. */
    private fun planner() = OwnPlanner(dao, { rideIsOpen }, { today }, { "Europe/Berlin" }, { library })

    private suspend fun plan() = SeasonPlan.read(dao.plan()?.json)

    private suspend fun shown() = checkNotNull(dao.watchOwn().first())

    private suspend fun reviews() = checkNotNull(Review.read(shown().reviewsJson))

    private suspend fun newRules() = shown().newRulesJson?.let { Json.decodeFromString<NewRules>(it) }

    private suspend fun enter(level: String = "beginner", trained: String = "level") {
        listOf(Stat.WEEKDAY_MORNING, Stat.WEEKDAY_EVENING, Stat.WEEKEND_MORNING, Stat.WEEKEND_EVENING).forEach { log.add(UserStat(it.wire, today.toString(), 7200.0)) }
        log.add(UserStat(Stat.LEVEL.wire, today.toString(), text = level))
        log.add(UserStat(Stat.FIRST_WEEK.wire, today.toString(), text = trained))
        log.add(UserStat(Stat.TRAINING_FOR.wire, today.toString(), text = "sprint"))
    }

    /** Everything planned in the week from [monday], as planned but with this [rpe]. */
    private suspend fun train(monday: LocalDate, rpe: Int?) {
        val week = checkNotNull(plan()).workouts.filter { LocalDate.parse(it.day) in monday..monday.plusDays(6) }
        for (one in week.filter { it.sport == LoggedSport.RUN || it.sport == LoggedSport.SWIM }) {
            log.add(LoggedWorkout(one.sport, one.day, one.minutes * 60L, rpe = rpe ?: one.rpe!!.toInt(), planId = one.id, planJson = Json.encodeToString(one)))
        }
    }

    // UI-14, SYS-23: a backup can still be restored
    @Test
    fun `nothing is planned or changed until everything is entered`() = runBlocking {
        planner().update()
        assertNull(dao.plan())
        assertTrue(RideDatabase.isEmpty(context))
        assertEquals(emptyList<Review>(), reviews())
        enter()
        planner().update()
        val plan = checkNotNull(plan())
        assertEquals(monday.toString(), plan.started)
        assertTrue(plan.workouts.size > 40)
        assertTrue(plan.templates.isNotEmpty())
        assertEquals("a server's plan always replaces it", "", dao.plan()!!.tag)
        assertEquals("nothing of it is a record of mine", 7, dao.allLogRecords().size)
    }

    // UI-14: the first start shows the same days as the plan
    @Test
    fun `the first week is the one that the first start showed`() = runBlocking {
        for ((level, trained) in LEVELS.flatMap { listOf(it.wire to "level", it.wire to "beginner") }) {
            withContext(Dispatchers.IO) { database.clearAllTables() }
            enter(level, trained)
            planner().update()
            val week = checkNotNull(plan()).workouts.filter { LocalDate.parse(it.day) < monday.plusWeeks(1) }.groupBy({ LocalDate.parse(it.day).dayOfWeek }, { it.sport.kind })
            val shown = LEVELS.first { it.wire == level }.let { one -> one.smallStart?.takeIf { trained == "beginner" } ?: one.days }.mapValues { (_, sports) -> sports.map { it.kind } }
            assertEquals("$level, $trained", shown.toSortedMap(), week.toSortedMap())
        }
    }

    // SYS-5, ADJ-6, STR-14
    @Test
    fun `it reviews a week and takes my answers`() = runBlocking {
        enter()
        val exercise = log.add(press)
        planner().update()
        val before = checkNotNull(plan())
        today = monday.plusDays(6)
        train(monday, rpe = 9)
        planner().update()
        today = monday.plusWeeks(1)
        planner().update()

        val review = reviews().first()
        val item = review.items.first { it.status == "waiting" }
        planner().answerReview(review.id, listOf(ReviewAnswer(item.id, "approve")))
        assertEquals("approved", reviews().first().items.first { it.id == item.id }.status)
        val after = checkNotNull(plan())
        fun SeasonPlan.past() = workouts.filter { it.day < today.toString() }
        assertEquals("what is over stays", before.past(), after.past())
        assertNotEquals(before.workouts, after.workouts)
        assertEquals(press, log.entries.first().first { it.id == exercise }.record)

        // The answer survives a new start, and nothing changes without a reason.
        val saved = dao.ownParts()
        planner().update()
        assertEquals(saved, dao.ownParts())
        val refused = runCatching { planner().answerReview("another", listOf(ReviewAnswer(item.id, "approve"))) }.exceptionOrNull()
        assertTrue("$refused", refused is Refusal)
    }

    // STR-14, LOG-3: a review changes an exercise in the same way as the user
    @Test
    fun `what a review changes in my records keeps its history and is queued`() = runBlocking {
        enter("intermediate")
        val id = log.add(press)
        planner().update()
        for (week in 0L..1L) {
            val first = monday.plusWeeks(week)
            today = first.plusDays(6)
            val sets = listOf(WorkoutExercise(id, press.name, press.kind, targetSets = 3, targetReps = 10, targetWeight = 40.0, weightUnit = WeightUnit.LB, sets = List(3) { StrengthSet(10, weight = 40.0, done = true) }))
            log.add(LoggedWorkout(LoggedSport.STRENGTH, first.plusDays(1).toString(), 1800, rpe = 6, setsJson = Json.encodeToString(sets)))
            train(first, null)
            planner().update()
        }
        today = monday.plusWeeks(2)
        planner().update()
        val now = log.entries.first().first { it.id == id }.record as Exercise
        assertTrue("$now", now.weight!! > 40)
        assertTrue(dao.earlierVersions(id).isNotEmpty())
        assertTrue(dao.outboxOf(id).size > 1)
    }

    // LIB-7
    @Test
    fun `the rules of a new version wait for my yes`() = runBlocking {
        enter()
        planner().update()
        val before = checkNotNull(plan())
        val rules = Library.bundled().rules.rules
        val outdoors = rules.outdoors.copy(values = rules.outdoors.values.copy(outdoorLongRideWeeks = emptyList()))
        library = ActiveLibrary("other", library.library.copy(rules = library.library.rules.copy(version = "other", rules = rules.copy(outdoors = outdoors))))
        planner().update()
        assertEquals(before, plan())
        val asked = checkNotNull(newRules())
        assertTrue(asked.days.isNotEmpty())
        assertTrue(asked.days.all { it.before != it.after })
        planner().useNewRules(asked.id)
        assertNotEquals(before.workouts, plan()!!.workouts)
        assertNull(newRules())
    }

    // RIDE-7, TEST-1
    @Test
    fun `a ride counts once it is finished`() = runBlocking {
        enter()
        planner().update()
        val planned = plan()!!.workouts.first { it.sport == LoggedSport.INDOOR_BIKE }
        today = LocalDate.parse(planned.day)
        val id = uuidV7().toString()
        val snapshot = RideSnapshot(WorkoutPosition(0, 0, 600_000, 0, 50.0, 0), 100, RideSnapshot.Pause.NONE)
        val start = today.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        rides.logFor(planned.id, Json.encodeToString(planned)).start(NewRide(id, SampleWorkouts.load().first(), 140, start, snapshot))
        val event = RideEvent(uuidV7().toString(), 0, RideEvent.Type.INTENSITY, mapOf("to_pct" to "95"))
        rides.save(id, RideUpdate(RideSample(0, 0, 1_800_000, 70, 71, 84.5, 7.25, RideStatus.RIDING), listOf(event), snapshot))
        rideIsOpen = true
        val saved = shown()
        planner().update()
        assertEquals("recording comes first", saved, shown())
        assertTrue(runCatching { planner().answerReview("one", emptyList()) }.exceptionOrNull() is Refusal)

        rideIsOpen = false
        assertEquals(emptyList<Any>(), checkNotNull(dao.ownRecords()).rides)
        rides.finish(id, RideEnd(false, start + 1_800_000, null))
        planner().update()
        assertEquals(1, checkNotNull(dao.ownRecords()).rides.size)
        assertEquals(listOf(PowerSecond(71, "riding")), dao.powerOf(id))
        today = monday.plusWeeks(1)
        planner().update()
        assertEquals("30 minutes", 1800, reviews().first().trainingS)
    }

    // LOG-1
    @Test
    fun `a plan that fails changes nothing, and says so`() = runBlocking {
        enter()
        assertTrue(planner().update())
        val (plan, shown) = plan() to shown()
        dao.setOwnPart(OwnPartRow("review", "2027-02-08", "unreadable"))
        assertFalse(planner().update())
        assertEquals("Nothing changed.", runCatching { planner().useNewRules("one") }.exceptionOrNull()?.message?.takeLast(16))
        assertEquals(plan, plan())
        assertEquals(shown, shown())
        log.add(BodyWeight("2027-02-05", 70.0, WeightUnit.KG))
        assertEquals(8, dao.allLogRecords().size)
    }

    // SYS-6: what the user logs in the meantime is never overwritten
    @Test
    fun `a change in between starts it again`() = runBlocking {
        enter()
        val before = checkNotNull(dao.ownRecords())
        log.add(BodyWeight("2027-02-05", 70.0, WeightUnit.KG))
        val nothing = Shown(null, "[]", "[]", "{}", "[]", null)
        assertFalse(dao.saveOwn(before, emptyMap(), emptyList(), nothing))
        assertTrue(dao.saveOwn(checkNotNull(dao.ownRecords()), emptyMap(), emptyList(), nothing))
    }

    // SYS-24
    @Test
    fun `a server that I connect later takes over`() = runBlocking {
        enter()
        planner().update()
        val fake = FakeServer()
        fake.plan = TestPlans.json(TestPlans.run("from-the-server", "2027-02-09"))
        fake.reviews = "[]"
        val engine = SyncEngine(dao, ServerSettings(Settings(context), FakeCipher), ServerApi(fake.engine), { false })
        engine.login("https://opeka.test", "the right password", "Test device")
        assertFalse(planner().isInCharge())
        val saved = dao.ownParts()
        planner().update()
        engine.sync()
        assertEquals(listOf("from-the-server"), plan()!!.workouts.map { it.id })
        assertEquals("everything I entered is sent", 7, fake.rides.size)
        planner().update()
        assertEquals(listOf("from-the-server"), plan()!!.workouts.map { it.id })
        assertEquals(saved, dao.ownParts())
        assertTrue(runCatching { planner().useNewRules("one") }.exceptionOrNull() is Refusal)
        val logged = dao.allLogRecords().map { it.id }.toSet()

        // After disconnecting, this device plans from its log again.
        database.serverChange().forgetServer()
        assertTrue(planner().isInCharge())
        assertTrue(planner().update())
        val own = checkNotNull(plan()).workouts
        assertTrue(own.size > 40 && own.none { it.id == "from-the-server" })
        assertEquals(logged, dao.allLogRecords().map { it.id }.toSet())
    }
}
