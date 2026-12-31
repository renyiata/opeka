package app.opeka.mobile.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.strength.WeightUnit
import app.opeka.mobile.data.BodyWeight
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.RideWorldRow
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Settings
import app.opeka.mobile.sync.RideOnlySwitch.Check
import app.opeka.mobile.sync.RideOnlySwitch.Obstacle
import app.opeka.mobile.sync.SyncEngine.Outcome
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

private const val ADDRESS = "https://opeka.test"

/** The ride-only device (SYS-18 to SYS-21). */
@RunWith(AndroidJUnit4::class)
class RideOnlyTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    // What the server for a ride-only device does.
    private var storedSha: String? = null
    private var backedUp = false
    private var deleted: Boolean? = null
    private var keepsSamples = true
    private var status = HttpStatusCode.OK
    private var offline = false
    private val requests = mutableListOf<String>()
    private var body = ""
    private var serverId = "s"
    private val upcoming get() = """{"server_id":"$serverId","ftp":140,"rides":[{"id":"plan-1","local_date":"2027-01-06","part":null,
        "name":"Test ride","minutes":45,"rpe":3.5,"test":false,"test_values":{},"ride":{"schema":1}}]}"""
    private val rideServer = MockEngine { request ->
        val path = request.url.encodedPath.removePrefix("/api/v1")
        requests += "${request.method.value} ${path.replace(Regex("[0-9a-f-]{36}"), "ID")}"
        if (offline) throw IOException("No route to host")
        when {
            path == "/enroll" -> respond("""{"token":"ride-token","server_id":"$serverId"}""")
            path == "/logout" -> respond("", HttpStatusCode.NoContent)
            path == "/ride/upcoming" -> respond(upcoming)
            path.endsWith("/samples") -> {
                if (keepsSamples) storedSha = request.headers["X-Content-SHA256"]
                respond("", if (keepsSamples) HttpStatusCode.NoContent else HttpStatusCode.Conflict)
            }
            else -> {
                body = request.body.toByteArray().decodeToString()
                respond("""{"server_id":"$serverId","samples_sha256":${storedSha?.let { "\"$it\"" }},"backed_up":$backedUp${deleted?.let { ""","deleted":$it""" }.orEmpty()}}""", status)
            }
        }
    }
    private val tablet = TestDevice("ride-only-test", ServerApi(rideServer))

    private val fake = FakeServer()
    private val full = TestDevice("full-test", ServerApi(fake.engine))

    @After
    fun tearDown() = runBlocking {
        tablet.close()
        full.close()
        RideDatabase.closeShared()
        Settings(context).clear()
    }

    private suspend fun enrolled() = tablet.rideOnly.enroll(ChosenServer(ADDRESS), "12345678", "Test tablet")

    // SYS-20
    @Test
    fun `a ride stays until the server has all of it in a backup`() = runBlocking {
        enrolled()
        val id = tablet.ride()
        assertEquals(Outcome.DONE, tablet.rideOnly.sync())
        assertEquals("sent, but not backed up", 5, tablet.dao.samples(id).size)
        assertEquals(0, tablet.dao.unsynced().first())
        backedUp = true
        assertEquals(Outcome.DONE, tablet.rideOnly.sync())
        assertNull(tablet.dao.ride(id))
        assertEquals(0, tablet.dao.samples(id).size + tablet.dao.events(id).size)
    }

    // LOG-9, SYS-20: its workout is open again, and nothing is lost before the backup
    @Test
    fun `a ride I deleted on the phone no longer counts here`() = runBlocking {
        enrolled()
        val id = tablet.ride()
        assertEquals("a server that doesn't say", Outcome.DONE, tablet.rideOnly.sync())
        assertEquals(1, tablet.store.history.first().size)
        deleted = true
        assertEquals(Outcome.DONE, tablet.rideOnly.sync())
        assertEquals(0, tablet.store.history.first().size)
        assertEquals("the data stays", 5, tablet.dao.samples(id).size)
        backedUp = true
        assertEquals(Outcome.DONE, tablet.rideOnly.sync())
        assertNull(tablet.dao.ride(id))
    }

    // SYS-20: the finish screen may still be open
    @Test
    fun `a ride that just ended is not removed yet`() = runBlocking {
        enrolled()
        val id = tablet.ride()
        backedUp = true
        tablet.now = java.time.Instant.parse(tablet.dao.ride(id)!!.endedAt).plusSeconds(60)
        assertEquals(Outcome.DONE, tablet.rideOnly.sync())
        assertNotNull(tablet.dao.ride(id))
    }

    // SYS-20: 409 means that the server has something else
    @Test
    fun `a ride is never removed on a wrong or missing checksum or a refusal`() = runBlocking {
        enrolled()
        val id = tablet.ride()
        backedUp = true
        keepsSamples = false
        assertEquals("missing", Outcome.NEEDS_ME, tablet.rideOnly.sync())
        storedSha = "0".repeat(64)
        assertEquals("different", Outcome.NEEDS_ME, tablet.rideOnly.sync())
        storedSha = null
        keepsSamples = true
        for (refusal in listOf(409, 422, 404)) {
            status = HttpStatusCode.fromValue(refusal)
            assertEquals(Outcome.NEEDS_ME, tablet.rideOnly.sync())
        }
        status = HttpStatusCode.InternalServerError
        assertEquals(Outcome.TRY_LATER, tablet.rideOnly.sync())
        offline = true
        assertEquals(Outcome.TRY_LATER, tablet.rideOnly.sync())
        assertEquals(5, tablet.dao.samples(id).size)
        assertEquals(1, tablet.dao.unsynced().first())
    }

    // SYS-20
    @Test
    fun `an unfinished ride is neither sent nor removed`() = runBlocking {
        enrolled()
        backedUp = true
        val id = tablet.ride(finish = false)
        assertEquals(Outcome.DONE, tablet.rideOnly.sync())
        assertFalse(requests.any { it.startsWith("PUT") })
        assertEquals("active", tablet.dao.ride(id)!!.status)
        tablet.rideIsOpen = true
        assertEquals(Outcome.POSTPONED, tablet.rideOnly.sync())
    }

    // SYS-20: an answer given while the ride was being sent
    @Test
    fun `an answer that was not sent yet keeps the ride`() = runBlocking {
        enrolled()
        val id = tablet.ride()
        val sent = tablet.dao.ride(id)!!
        tablet.store.answer(id, RideAnswers(rpe = 5))
        val database = RideDatabase.open(context, "ride-only-test.db")
        database.rideOnly().removeConfirmed(sent)
        assertEquals(5, database.rideOnly().ride(id)!!.rpe)
        database.close()
    }

    // SYS-20, VIEW-13
    @Test
    fun `the saved world goes with its ride`() = runBlocking {
        enrolled()
        val id = tablet.ride()
        val database = RideDatabase.open(context, "ride-only-test.db")
        val dao = database.rideOnly()
        dao.saveWorld(RideWorldRow(id, "simple", "dawn", "clear", 7, 1))
        dao.saveWorld(RideWorldRow("another", "simple", "dawn", "clear", 7, 1))
        dao.removeConfirmed(dao.ride(id)!!)
        assertEquals(null, dao.ride(id))
        assertEquals(null, dao.world(id))
        assertEquals(7, dao.world("another")!!.seed)
        database.close()
    }

    // SYS-18, SYS-21
    @Test
    fun `it sends no notes, reasons or plan and asks for nothing else`() = runBlocking {
        enrolled()
        val id = tablet.ride()
        tablet.store.answer(id, RideAnswers(rpe = 10, avgHr = 111))
        tablet.rideOnly.sync()
        val sent = Json.parseToJsonElement(body).jsonObject
        assertEquals(JsonPrimitive(10), sent["rpe"])
        assertEquals("RPE-5", JsonPrimitive(true), sent["unusual_rpe"])
        for (private in listOf("notes", "end_reason", "rpe_reason", "plan_json", "carbs_g", "deleted")) assertFalse(private, private in sent)
        assertEquals(
            setOf("POST /enroll", "PUT /ride/rides/ID", "PUT /ride/rides/ID/samples", "GET /ride/upcoming"),
            requests.toSet(),
        )
    }

    // RIDE-8, SYS-18
    @Test
    fun `upcoming rides and the FTP are kept for offline use`() = runBlocking {
        enrolled()
        tablet.rideOnly.sync()
        offline = true
        tablet.rideOnly.sync()
        val ride = SeasonPlan.read(tablet.dao.plan()?.json)!!.workouts.single()
        assertEquals(listOf("plan-1", "2027-01-06", "Test ride"), listOf(ride.id, ride.day, ride.name))
        assertEquals(listOf("user_stat"), tablet.dao.allLogRecords().map { it.type })
    }

    private suspend fun fullDevice() {
        full.engine.login(ADDRESS, "the right password", "Test tablet")
        full.log.add(BodyWeight("2027-01-05", 100.1, WeightUnit.LB))
    }

    // SYS-20
    @Test
    fun `rides that wait go to another server only after the user agreed`() = runBlocking {
        enrolled()
        val id = tablet.ride()
        serverId = "another"
        val other = checkNotNull(tablet.rideOnly.enroll(ChosenServer("https://another.test"), "12345678", "Test tablet"))
        assertEquals(1, other.rides)
        assertEquals("the earlier server is still the one in use", ADDRESS, tablet.server.current()!!.address)
        assertFalse(requests.any { it.startsWith("PUT") })
        tablet.rideOnly.cancel(other)
        assertEquals("POST /logout", requests.last())
        assertEquals(listOf(id), tablet.dao.allRideIds())

        tablet.rideOnly.use(other)
        assertEquals("https://another.test", tablet.server.current()!!.address)
        assertEquals("another", tablet.dao.syncState()!!.serverId)
        tablet.rideOnly.sync()
        assertTrue(requests.any { it.startsWith("PUT") })
    }

    // SYS-20, SYS-24
    @Test
    fun `a ride-only device is safe to erase once no ride is left on it`() = runBlocking {
        enrolled()
        assertEquals(Check.Safe(0, 0), tablet.rideOnly.check())
        tablet.ride()
        assertEquals(Check.Blocked(Obstacle.NOT_BACKED_UP, 1), tablet.rideOnly.check())
        keepsSamples = false
        storedSha = null
        assertEquals("not all of it was sent", Check.Blocked(Obstacle.UNSENT, 1), tablet.rideOnly.check())
        keepsSamples = true
        offline = true
        assertTrue(runCatching { tablet.rideOnly.check() }.exceptionOrNull() is SyncException)
        offline = false
        backedUp = true
        assertEquals(Check.Safe(0, 0), tablet.rideOnly.check())
        // It is still here for an hour, but erasing it loses nothing.
        storedSha = null
        val fresh = tablet.ride()
        tablet.now = java.time.Instant.parse(tablet.dao.ride(fresh)!!.endedAt).plusSeconds(60)
        assertEquals(Check.Safe(1, 0), tablet.rideOnly.check())
        assertNotNull(tablet.dao.ride(fresh))
        tablet.ride(finish = false)
        assertEquals(Check.Blocked(Obstacle.UNFINISHED_RIDE), tablet.rideOnly.check())
    }

    // SYS-20
    @Test
    fun `the switch is safe only when everything is the same on the server`() = runBlocking {
        fullDevice()
        val id = full.ride()
        assertEquals(Check.Safe(1, 1), full.switch.check())
        assertEquals(1, fake.backups)

        fake.samples[id] = fake.samples.getValue(id).let { java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { zip -> zip.write("other".encodeToByteArray()) } }.toByteArray() }
        assertEquals(Check.Blocked(Obstacle.DIFFERENT, 1), full.switch.check())
        assertEquals("no backup for something unsafe", 1, fake.backups)
        fake.rides.remove(id)
        assertEquals(Check.Blocked(Obstacle.DIFFERENT, 1), full.switch.check())
    }

    // SYS-20
    @Test
    fun `unfinished, declined and rejected data stops the switch`() = runBlocking {
        val declined = full.ride()
        assertEquals("never logged in", Check.Blocked(Obstacle.NOT_CONNECTED), full.switch.check())
        fullDevice()
        full.dao.decideEarlierRides(upload = false)
        assertEquals(Check.Blocked(Obstacle.DECLINED, 1), full.switch.check())
        full.switch.uploadDeclined()
        assertEquals(Check.Safe(1, 1), full.switch.check())
        assertTrue(declined in fake.rides)

        val open = full.ride(finish = false)
        assertEquals(Check.Blocked(Obstacle.UNFINISHED_RIDE), full.switch.check())
        full.finish(open)
        fake.rejectWith = "invalid"
        assertTrue(full.switch.check() is Check.Blocked)
        assertEquals(Obstacle.UNSENT, full.switch.enroll(ChosenServer(ADDRESS), "12345678", "Test tablet")!!.obstacle)
        assertFalse(RideDatabase.isRideOnly(context))
    }

    // SYS-18, SYS-20
    @Test
    fun `the old data goes only after the code was accepted and the app starts again`() = runBlocking {
        Settings(context).setOldFtp(140)
        // As the app itself opens it.
        RideDatabase.get(context).sync().addAndQueue(app.opeka.mobile.data.LogRow.of("old", BodyWeight("2027-01-05", 100.1, WeightUnit.LB)))
        RideDatabase.closeShared()
        val old = context.getDatabasePath(RideDatabase.FILE_NAME)
        full.engine.login(ADDRESS, "the right password", "Test tablet")
        val problem = runCatching { full.switch.enroll(ChosenServer(ADDRESS), "00000000", "Test tablet") }.exceptionOrNull() as SyncException
        assertEquals(SyncProblem.WRONG_CODE, problem.problem)
        assertFalse(RideDatabase.isRideOnly(context))

        assertNull(full.switch.enroll(ChosenServer(ADDRESS), "12345678", "Test tablet"))
        assertEquals("ride-token", full.server.current()!!.token)
        assertTrue(RideDatabase.isRideOnly(context))
        assertTrue("not before the next start", old.exists())
        assertNull(Settings(context).oldFtpWatts.first())
        val fresh = RideDatabase.get(context).sync()
        assertFalse(old.exists())
        assertEquals(0, fresh.allLogRecords().size)
        assertNotNull(fresh.syncState())
    }

    @Test
    fun `a new device can be enrolled without a password`() = runBlocking {
        assertEquals(Check.Safe(0, 0), full.switch.check())
        assertEquals("nothing to back up", 0, fake.backups)
        assertNull(full.switch.enroll(ChosenServer(ADDRESS), "12345678", "Test tablet"))
        assertFalse(fake.requests.any { "login" in it })
    }
}
