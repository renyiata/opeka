package app.opeka.mobile.sync

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.WeightUnit
import app.opeka.core.uuidV7
import app.opeka.mobile.data.CustomWorkout
import app.opeka.mobile.data.Equipment
import app.opeka.mobile.data.Exercise
import app.opeka.mobile.data.InjuryIllness
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Wear
import app.opeka.mobile.data.dayWorkouts
import app.opeka.mobile.data.LogRow
import app.opeka.mobile.data.LogStore
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.RideRow
import app.opeka.mobile.data.RideSummary
import app.opeka.mobile.data.RaceEstimate
import app.opeka.mobile.data.MonthReview
import app.opeka.mobile.data.Review
import app.opeka.mobile.data.ReviewAnswer
import app.opeka.mobile.data.TestPlans
import app.opeka.mobile.data.Settings
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.sync.SyncEngine.Outcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneId
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class SyncEngineTest {
    private val fake = FakeServer()
    private val api = ServerApi(fake.engine)
    private val phone = TestDevice("phone", api)
    private val tablet = TestDevice("tablet", api)
    private val address = "https://opeka.test"

    @After
    fun tearDown() = runBlocking {
        phone.close()
        tablet.close()
        Settings(ApplicationProvider.getApplicationContext()).clear()
    }

    private suspend fun TestDevice.logIn() = engine.login(address, "the right password", "Test device")

    private suspend fun TestDevice.syncs() = assertEquals(Outcome.DONE, engine.sync())

    private suspend fun TestDevice.unsynced() = dao.unsynced().first()

    // TIME-1: the newest estimate stays readable offline, and an older server has none
    @Test
    fun `the race estimate is kept from the last sync`() = runBlocking {
        phone.logIn()
        phone.syncs()
        assertNull(phone.dao.syncState()!!.estimateJson)
        fake.estimate = """{"race": "Test race", "parts": {"run": {"expected_s": 7200, "poor_s": 8000, "races": 1}}, "new": 1}"""
        phone.syncs()
        fake.offline = true
        phone.engine.sync()
        val kept = RaceEstimate.read(phone.dao.syncState()!!.estimateJson)!!
        assertEquals(RaceEstimate.Part(7200, 8000, 1), kept.parts["run"])
        assertNull(kept.total)
    }

    // CAL-22: only a change is sent, and never to a server that would refuse it
    @Test
    fun `the time zone is sent when it changes`() = runBlocking {
        suspend fun sent() = phone.log.entries.first().mapNotNull { (it.record as? UserStat)?.takeIf { stat -> stat.name == Stat.TIME_ZONE }?.text }
        phone.logIn()
        phone.timeZone = "Europe/Paris"
        fake.version = "0.27.0"
        phone.syncs()
        assertEquals(emptyList<String>(), sent())
        fake.version = "0.28.0"
        repeat(2) { phone.syncs() }
        assertEquals(listOf("Europe/Paris"), sent())
        assertEquals(0, phone.unsynced())
        phone.timeZone = "Australia/Sydney"
        phone.syncs()
        assertEquals(listOf("Europe/Paris", "Australia/Sydney"), sent())
    }

    // SYS-2: the plan stays readable offline, and one this version can't read never replaces it
    @Test
    fun `the plan is kept from the last sync`() = runBlocking {
        phone.logIn()
        phone.syncs()
        assertNull(phone.dao.plan())
        fake.plan = TestPlans.json(TestPlans.run("a", "2027-01-05"))
        phone.syncs()
        val first = phone.dao.plan()
        assertEquals(fake.plan, first!!.json)
        phone.syncs()
        assertEquals(first, phone.dao.plan())
        fake.plan = """{"workouts": 1}"""
        phone.syncs()
        fake.offline = true
        phone.engine.sync()
        assertEquals(first, phone.dao.plan())
    }

    // Section 13, SYS-5: "The plan changes on the server while the phone logs offline; both survive."
    @Test
    fun `a log made offline and a new plan both survive`() = runBlocking {
        phone.logIn()
        tablet.logIn()
        fake.plan = TestPlans.json(TestPlans.run("a", "2027-01-05"), TestPlans.swim("b", "2027-01-06"))
        phone.syncs()
        fake.offline = true
        val old = SeasonPlan.read(phone.dao.plan()!!.json)!!.workouts.first()
        val log = LoggedWorkout(LoggedSport.RUN, "2027-01-05", 1500, rpe = 3, planId = old.id, planJson = old.toJson())
        phone.dao.addAndQueue(LogRow.of("log", log))
        assertEquals(Outcome.TRY_LATER, phone.engine.sync())

        fake.offline = false
        fake.plan = TestPlans.json(TestPlans.ride("a", "2027-01-05"), TestPlans.lift("c", "2027-01-07"))
        for (device in listOf(phone, tablet)) {
            device.syncs()
            val plan = SeasonPlan.read(device.dao.plan()!!.json)
            val entries = LogStore(device.dao).entries.first()
            val days = dayWorkouts(entries, emptyList(), emptyMap(), LocalDate.parse("2027-01-05"), ZoneId.of("UTC"), plan)
            assertEquals(listOf("log" to true, "c" to false), days.map { it.id to it.isDone })
            assertEquals("the log keeps the workout as it was", old.name, days.first().name)
        }
    }

    // Section 13: a ride without Wi-Fi syncs later and appears on the other device
    @Test
    fun `a ride made offline reaches the other device complete`() = runBlocking {
        phone.logIn()
        tablet.logIn()
        fake.offline = true
        val id = phone.ride()
        assertEquals(Outcome.TRY_LATER, phone.engine.sync())
        assertEquals(1, phone.unsynced())
        assertEquals("OFFLINE", phone.dao.syncState()!!.problem)

        fake.offline = false
        phone.syncs()
        assertEquals(0, phone.unsynced())
        assertEquals("2027-01-05T00:00:00Z", phone.dao.syncState()!!.lastSyncAt)
        assertNull(phone.dao.syncState()!!.problem)

        tablet.syncs()
        assertEquals(phone.dao.samples(id), tablet.dao.samples(id))
        assertEquals(phone.dao.events(id), tablet.dao.events(id))
        val (mine, theirs) = listOf(phone, tablet).map { it.store.detail(id).first()!! }
        assertEquals(mine.summary, theirs.summary.copy(samplesFollow = false))
        assertEquals(mine.averagePower, theirs.averagePower)
        assertEquals(0, tablet.unsynced())
    }

    // The decision of 2026-12-22: ask once about earlier rides; declining is final.
    @Test
    fun `declined earlier rides are never offered or sent again`() = runBlocking {
        val old = phone.ride()
        val open = phone.ride(finish = false)
        assertEquals(Outcome.NOT_CONNECTED, phone.engine.sync())
        phone.logIn()
        assertEquals(2, phone.dao.undecidedRides().first())
        phone.dao.decideEarlierRides(upload = false)
        phone.finish(open)
        phone.store.answer(old, RideAnswers(rpe = 5))
        val new = phone.ride()
        phone.syncs()
        assertEquals(setOf(new), fake.rides.keys)

        // Neither a new login nor a restored server brings the question back.
        phone.logIn()
        fake.id = "server-2"
        fake.rides.clear()
        phone.syncs()
        assertEquals(0, phone.dao.undecidedRides().first())
        assertEquals(setOf(new), fake.rides.keys)
        assertEquals(setOf(new), fake.samples.keys)
        assertEquals(3, phone.store.history.first().size)
        assertTrue(phone.store.detail(old).first()!!.summary.onlyHere)
    }

    @Test
    fun `accepted earlier rides are sent, and an unfinished one once it ends`() = runBlocking {
        val old = phone.ride()
        val open = phone.ride(finish = false)
        phone.logIn()
        phone.syncs()
        assertEquals("nothing is sent before I decide", emptySet<String>(), fake.rides.keys)
        phone.dao.decideEarlierRides(upload = true)
        phone.syncs()
        assertEquals(setOf(old), fake.rides.keys)
        phone.finish(open)
        phone.syncs()
        assertEquals(setOf(old, open), fake.samples.keys)
    }

    // SYS-4
    @Test
    fun `after a lost answer the same change is sent again`() = runBlocking {
        phone.logIn()
        val id = phone.ride()
        val queued = phone.dao.outbox(0, 10)
        fake.loseAnswers = true
        assertEquals(Outcome.TRY_LATER, phone.engine.sync())
        assertEquals(queued, phone.dao.outbox(0, 10))
        fake.loseAnswers = false
        phone.syncs()
        assertEquals("the server saw one change", 1, fake.mutations.size)
        phone.syncs()
        assertEquals(1, fake.mutations.size)
        assertEquals(0, phone.unsynced())
        assertEquals(1, phone.store.history.first().count { it.id == id })
    }

    @Test
    fun `an answer is sent as a change of only that field`() = runBlocking {
        phone.logIn()
        val id = phone.ride()
        phone.syncs()
        val revision = phone.dao.ride(id)!!.revisionId
        assertNotNull(revision)
        phone.store.answer(id, RideAnswers(rpe = 7))
        phone.store.answer(id, RideAnswers(rpe = 7))
        phone.syncs()
        val edit = fake.mutations.last()
        assertEquals(2, fake.mutations.size)
        assertEquals("edit", edit.getValue("action").jsonPrimitive.content)
        assertEquals(revision, edit.getValue("base_revision").jsonPrimitive.content)
        assertEquals(mapOf("rpe" to JsonPrimitive(7)), edit.getValue("fields").jsonObject.toMap())
    }

    @Test
    fun `a pull does not replace an answer that is still waiting`() = runBlocking {
        phone.logIn()
        val id = phone.ride()
        phone.syncs()
        phone.store.answer(id, RideAnswers(rpe = 7))
        fake.rejectWith = "invalid"
        fake.change(id, mapOf("rpe" to JsonPrimitive(3), "notes" to JsonPrimitive("from the tablet")))
        assertEquals(Outcome.NEEDS_ME, phone.engine.sync())
        val ride = phone.dao.ride(id)!!
        assertEquals(7, ride.rpe)
        assertEquals("from the tablet", ride.notes)
        assertEquals("a rejected change is kept", "invalid", phone.dao.outbox(0, 10).single().problem)
        assertEquals("REJECTED", phone.dao.syncState()!!.problem)
        fake.rejectWith = null
        phone.syncs()
        assertEquals(0, phone.unsynced())
    }

    // SYS-4
    @Test
    fun `a restored server gets every ride again, with its latest answers`() = runBlocking {
        phone.logIn()
        val first = phone.ride()
        val second = phone.ride()
        phone.syncs()
        phone.store.answer(first, RideAnswers(rpe = 7))
        fake.id = "server-2"
        fake.rides.clear()
        fake.samples.clear()
        phone.syncs()
        assertEquals(setOf(first, second), fake.rides.keys)
        assertEquals(setOf(first, second), fake.samples.keys)
        assertEquals(JsonPrimitive(7), fake.rides.getValue(first)["rpe"])
        assertEquals("server-2", phone.dao.syncState()!!.serverId)
        assertEquals(0, phone.unsynced())
    }

    // SYS-7
    @Test
    fun `a revoked device keeps everything and continues after a new login`() = runBlocking {
        phone.logIn()
        val id = phone.ride()
        fake.token = "token-2"
        assertEquals(Outcome.NEEDS_ME, phone.engine.sync())
        assertEquals("LOGIN", phone.dao.syncState()!!.problem)
        assertEquals(1, phone.unsynced())
        phone.logIn()
        phone.syncs()
        assertEquals(setOf(id), fake.rides.keys)
    }

    @Test
    fun `a wrong password changes nothing`() = runBlocking {
        phone.ride()
        try {
            phone.engine.login(address, "wrong", "Test device")
            fail("The login worked")
        } catch (e: SyncException) {
            assertEquals(SyncProblem.WRONG_PASSWORD, e.problem)
        }
        assertNull(phone.server.current())
        assertNull(phone.dao.syncState())
    }

    // GrapheneOS
    @Test
    fun `a missing network permission is named as the reason`() = runBlocking {
        phone.logIn()
        fake.offline = true
        phone.mayUseNetwork = false
        assertEquals(Outcome.TRY_LATER, phone.engine.sync())
        assertEquals("NO_PERMISSION", phone.dao.syncState()!!.problem)
        try {
            phone.logIn()
            fail("The login worked")
        } catch (e: SyncException) {
            assertEquals(SyncProblem.NO_PERMISSION, e.problem)
        }
    }

    @Test
    fun `an unreadable token asks for a new login`() = runBlocking {
        phone.logIn()
        Settings(ApplicationProvider.getApplicationContext()).setServer(address, FakeCipher.encrypt("unreadable"))
        assertEquals(Outcome.NEEDS_ME, phone.engine.sync())
        assertEquals("LOGIN", phone.dao.syncState()!!.problem)
    }

    // RIDE-7
    @Test
    fun `nothing is sent while a ride is open`() = runBlocking {
        phone.logIn()
        phone.ride()
        phone.rideIsOpen = true
        fake.requests.clear()
        assertEquals(Outcome.POSTPONED, phone.engine.sync())
        assertEquals(emptyList<String>(), fake.requests)
        phone.rideIsOpen = false
        phone.syncs()
    }

    @Test
    fun `samples that are refused do not hold up other rides`() = runBlocking {
        phone.logIn()
        val bad = phone.ride()
        val good = phone.ride()
        fake.refuseSamplesOf = bad
        assertEquals(Outcome.NEEDS_ME, phone.engine.sync())
        assertEquals(setOf(good), fake.samples.keys)
        assertEquals(1, phone.unsynced())
        assertEquals(5, phone.dao.samples(bad).size)
    }

    @Test
    fun `samples that do not match their checksum are not used`() = runBlocking {
        phone.logIn()
        val id = phone.ride()
        phone.syncs()
        val current = Server(address, fake.token)
        assertNull(api.fetchSamples(current, id, "0".repeat(64)))
        fake.samples[id] = "not a gzip file".encodeToByteArray()
        assertNull(api.fetchSamples(current, id, "0".repeat(64)))
    }

    // SYS-6
    @Test
    fun `a conflict is shown until it is settled`() = runBlocking {
        phone.logIn()
        val id = phone.ride()
        phone.syncs()
        val conflict = JsonObject(
            mapOf(
                "record_id" to JsonPrimitive(id),
                "field" to JsonPrimitive("rpe"),
                "other" to JsonPrimitive(7),
                "settled_at" to JsonNull,
            ),
        )
        fake.conflicts["conflict-1"] = conflict
        phone.syncs()
        val shown = phone.dao.conflicts().first().single()
        assertEquals(listOf("conflict-1", "rpe", "7", id), listOf(shown.id, shown.field, shown.otherJson, shown.ride.id))
        fake.conflicts["conflict-1"] = JsonObject(conflict + ("settled_at" to JsonPrimitive("2027-01-05T00:00:00Z")))
        assertFalse("gone on the server", phone.engine.settle("conflict-1", true, "a revision"))
        assertEquals(0, phone.dao.conflicts().first().size)
    }

    @Test
    fun `records this version does not know are left out`() = runBlocking {
        phone.logIn()
        fake.rides["unknown"] = JsonObject(mapOf("source" to JsonPrimitive("manual")))
        fake.types["unknown"] = "added_later"
        phone.syncs()
        assertEquals(emptyList<RideSummary>(), phone.store.history.first())
        assertEquals(emptyList<LogRow>(), phone.dao.allLogRecords())
    }

    // LOG-1, LOG-4, LOG-9, CUST-1, SYS-4
    @Test
    fun `everything logged by hand reaches the other device`() = runBlocking {
        phone.logIn()
        tablet.logIn()
        val swim = phone.log.add(LoggedWorkout(LoggedSport.SWIM, "2027-01-04", 1800, rpe = 4))
        phone.log.add(CustomWorkout(LoggedSport.STRENGTH, "CUSTOM - Strength", "2027-01-05", 1080, targetRpe = 7.5))
        phone.log.add(InjuryIllness("injury", "2027-01-05", location = "knee", side = "left", severity = 3))
        phone.syncs()
        assertEquals(0, phone.unsynced())
        tablet.syncs()
        assertEquals(3, tablet.log.entries.first().size)
        assertEquals(phone.log.entries.first(), tablet.log.entries.first())

        tablet.log.delete(swim)
        tablet.syncs()
        phone.syncs()
        assertEquals(2, phone.log.entries.first().size)
        assertEquals("its data stays", "swim", fake.rides.getValue(swim).getValue("sport").jsonPrimitive.content)
    }

    // LOG-9
    @Test
    fun `a deleted ride disappears on both devices and keeps its samples`() = runBlocking {
        phone.logIn()
        tablet.logIn()
        val id = phone.ride()
        phone.syncs()
        tablet.syncs()
        tablet.store.delete(id)
        assertEquals(mapOf("deleted" to JsonPrimitive(true)), edit(tablet))
        tablet.syncs()
        phone.syncs()
        for (device in listOf(phone, tablet)) {
            assertEquals(emptyList<Any>(), device.store.history.first())
            assertNull(device.store.detail(id).first())
            assertEquals(5, device.dao.samples(id).size)
        }
    }

    private suspend fun edit(device: TestDevice) =
        Json.parseToJsonElement(device.dao.outbox(0, 10).single().bodyJson).jsonObject.getValue("fields").jsonObject.toMap()

    @Test
    fun `a pull does not replace a correction that is still waiting`() = runBlocking {
        phone.logIn()
        val swim = LoggedWorkout(LoggedSport.SWIM, "2027-01-04", 1800, rpe = 4)
        val id = phone.log.add(swim)
        phone.syncs()
        phone.log.correct(id, swim.copy(rpe = 6), swim)
        fake.rejectWith = "invalid"
        fake.change(id, mapOf("rpe" to JsonPrimitive(3), "notes" to JsonPrimitive("from the tablet")))
        assertEquals(Outcome.NEEDS_ME, phone.engine.sync())
        assertEquals(swim.copy(rpe = 6, notes = "from the tablet"), phone.log.entries.first().single().record)
    }

    // SYS-4
    @Test
    fun `a restored server gets every log record again, deleted ones too`() = runBlocking {
        phone.logIn()
        val kept = phone.log.add(LoggedWorkout(LoggedSport.RUN, "2027-01-04", 1800))
        val deleted = phone.log.add(LoggedWorkout(LoggedSport.RUN, "2027-01-04", 60))
        phone.log.delete(deleted)
        phone.syncs()
        fake.id = "server-2"
        fake.rides.clear()
        phone.syncs()
        assertEquals(setOf(kept, deleted), fake.rides.keys)
        assertEquals(JsonPrimitive(true), fake.rides.getValue(deleted)["deleted"])
        assertEquals(1, phone.log.entries.first().size)
    }

    private fun review(status: String) = """[{"id": "r", "monday": "2027-01-11", "open": true, "can_undo": false, "training_s": 3600, "new": 1,
        "items": [{"id": "i", "change": "less", "status": "$status", "title": "Test", "before": "2", "after": "1", "reason": ""}]}]"""

    private suspend fun shownStatus() = Review.read(phone.dao.syncState()!!.reviewsJson)!!.single().items.single().status

    // REV-9: readable offline. ADJ-6: an answer needs the server, and the plan follows it
    @Test
    fun `my answer to a review is saved on the server`() = runBlocking {
        fun problem(value: Double?) = assertThrows(SyncException::class.java) {
            runBlocking { phone.engine.answerReview("r", listOf(ReviewAnswer("i", "approve", value))) }
        }.problem
        phone.logIn()
        phone.syncs()
        assertNull("an older server has none", phone.dao.syncState()!!.reviewsJson)
        fake.reviews = review("waiting")
        phone.syncs()
        fake.offline = true
        assertEquals(SyncProblem.OFFLINE, problem(null))
        assertEquals("waiting", shownStatus())

        fake.offline = false
        fake.reviewsAfter = review("approved")
        fake.requests.clear()
        phone.engine.answerReview("r", listOf(ReviewAnswer("i", "approve", 97.5), ReviewAnswer("j", "reject")))
        assertEquals(
            """r{"answers":[{"item_id":"i","answer":"approve","value":97.5},{"item_id":"j","answer":"reject"}]}""",
            fake.reviewAnswers.single(),
        )
        assertEquals("approved", shownStatus())
        assertTrue(fake.requests.indexOf("GET /plan") > fake.requests.indexOf("POST /reviews/r/answers"))

        // Monday was over: the newest state is shown with the reason.
        fake.reviewsAfter = null
        fake.reviews = review("automatic")
        assertEquals(SyncProblem.REVIEW_CHANGED, problem(null))
        assertEquals("automatic", shownStatus())

        // Never replaced by something this version can't read.
        fake.reviews = """{"new": 1}"""
        phone.syncs()
        assertEquals("automatic", shownStatus())
    }

    // REV-9, PROG-6
    @Test
    fun `monthly reviews are kept, and a stall is explained on the server`() = runBlocking {
        phone.logIn()
        phone.syncs()
        assertNull("an older server has none", phone.dao.syncState()!!.monthsJson)
        fake.reviews = review("waiting")
        fake.months = """[{"month": "2027-01", "done_percent": 90, "new": 1, "sections": [{"title": "Progress", "notes": []}],
            "until": "2027-02-01", "metrics": [{"name": "FTP", "value": "103 W", "kind": "watts", "points": [["2027-01-24", 103.0]]}], "race": null}]"""
        phone.syncs()
        val month = MonthReview.read(phone.dao.syncState()!!.monthsJson)!!.single()
        assertEquals(listOf<Any?>("2027-01-01", 90, "Progress"), listOf(month.firstDay.toString(), month.donePercent, month.sections.single().title))
        assertEquals(MonthReview.Point(LocalDate.parse("2027-01-24"), 103.0), month.metrics.single().points.single())
        fake.months = """{"new": 1}"""
        phone.syncs()
        assertEquals(1, MonthReview.read(phone.dao.syncState()!!.monthsJson)!!.size)

        fake.reviewsAfter = review("approved")
        phone.engine.explainStall("r", listOf("sleep"))
        phone.engine.explainStall("r", null)
        assertEquals(listOf("""r{"causes":["sleep"]}""", """r{"causes":null}"""), fake.reviewAnswers)
        assertTrue("POST /reviews/r/stall" in fake.requests)
    }

    // GEAR-3, GEAR-6
    @Test
    fun `the miles are kept, and an answer to a check goes to the server`() = runBlocking {
        phone.logIn()
        phone.syncs()
        assertNull("an older server has none", phone.dao.syncState()!!.equipmentJson)
        fake.wear = """[{"id": "s", "wear_m": 1609.344, "needs_weight": false, "new": 1}]"""
        phone.syncs()
        fake.wear = """{"new": 1}"""
        phone.syncs()
        assertEquals(listOf(Wear("s", 1609.344)), Wear.read(phone.dao.syncState()!!.equipmentJson))
        fake.reviewsAfter = review("approved")
        phone.engine.answerCheck("r", "s", "good")
        assertEquals(listOf("""r{"equipment_id":"s","answer":"good"}"""), fake.reviewAnswers)
        assertTrue("POST /reviews/r/equipment" in fake.requests)
        fake.reviewsAfter = null
        val refused = assertThrows(SyncException::class.java) { runBlocking { phone.engine.answerCheck("r", "s", "good") } }
        assertEquals(SyncProblem.REVIEW_CHANGED, refused.problem)
    }

    // GEAR-6: discarded on one device, erased on both
    @Test
    fun `a discarded shoe leaves nothing on either device`() = runBlocking {
        phone.logIn()
        tablet.logIn()
        val shoe = Equipment(Equipment.SHOE, "Secret shoe", lifespanM = 1000.0)
        val id = phone.log.add(shoe)
        phone.log.correct(id, shoe.copy(name = "Secret again"), shoe)
        tablet.syncs()
        phone.syncs()
        tablet.syncs()
        tablet.log.correct(id, shoe.copy(name = "Secret here"), shoe.copy(name = "Secret again"))
        assertEquals(1, tablet.dao.earlierVersions(id).size)

        phone.log.delete(id)
        val sent = Json.parseToJsonElement(phone.dao.outbox(0, 10).single().bodyJson).jsonObject.getValue("fields").jsonObject
        assertEquals("the server erases the rest itself", mapOf("deleted" to JsonPrimitive(true)), sent.toMap())
        tablet.syncs()
        phone.syncs()
        fake.change(id, mapOf("name" to JsonPrimitive(""), "lifespan_m" to JsonNull, "deleted" to JsonPrimitive(true)))
        phone.syncs()
        tablet.syncs()
        for (device in listOf(phone, tablet)) {
            assertEquals(emptyList<Any>(), device.log.entries.first())
            assertEquals(emptyList<Any>(), device.dao.earlierVersions(id))
            assertFalse("Secret" in device.dao.logRecord(id)!!.fieldsJson)
        }
    }

    // STR-2: a permanent change needs the server
    @Test
    fun `an exercise is saved only once the server has it, and a second try adds nothing`() = runBlocking {
        phone.logIn()
        val lift = Exercise("Bench press", ExerciseKind.WEIGHT, sets = 1, reps = 8, weight = 100.0, weightUnit = WeightUnit.LB, lower = 0)
        val id = uuidV7().toString()
        suspend fun save(exercise: Exercise) = phone.engine.saveOnServer { listOfNotNull(phone.dao.permanentChange(id, exercise)) }
        fun problem(action: suspend () -> Unit) = assertThrows(SyncException::class.java) { runBlocking { action() } }.problem

        fake.offline = true
        assertEquals(SyncProblem.OFFLINE, problem { save(lift) })
        assertNull(phone.dao.logRecord(id))
        assertEquals("nothing waits in the outbox", 0, phone.dao.outbox(0, 10).size)

        fake.offline = false
        save(lift)
        assertEquals(lift, phone.log.entries.first().single().record)
        val sent = fake.mutations.size
        save(lift)
        assertEquals(sent, fake.mutations.size)
        save(lift.copy(weight = 105.0))
        assertEquals("edit", (fake.mutations.last()["action"] as JsonPrimitive).content)
        assertEquals(lift.copy(weight = 105.0), phone.log.entries.first().single().record)

        fake.rejectWith = "invalid"
        assertEquals(SyncProblem.NOT_ACCEPTED, problem { save(lift) })
        phone.rideIsOpen = true
        assertEquals(SyncProblem.RIDING, problem { save(lift) })
    }
}
