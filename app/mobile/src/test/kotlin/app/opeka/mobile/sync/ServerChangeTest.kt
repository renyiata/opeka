package app.opeka.mobile.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.strength.WeightUnit
import app.opeka.mobile.data.BodyWeight
import app.opeka.mobile.data.LogRow
import app.opeka.mobile.data.Settings
import app.opeka.mobile.sync.RideOnlySwitch.Check
import app.opeka.mobile.sync.RideOnlySwitch.Obstacle
import app.opeka.mobile.sync.SyncEngine.Outcome
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Changing the server, disconnecting and erasing (SYS-22, SYS-24). Two servers, and one device with a ride and a weight. */
@RunWith(AndroidJUnit4::class)
class ServerChangeTest {
    private val old = FakeServer()
    private val new = FakeServer().apply {
        id = "server-2"
        token = "token-2"
    }
    private val api = ServerApi(
        MockEngine { request -> with(if (request.url.host == "new.test") new else old) { answer(request) } },
    )
    private val device = TestDevice("change-test", api)
    private lateinit var ride: String

    @Before
    fun setUp() = runBlocking {
        assertNull(logIn(OLD))
        ride = device.ride()
        device.dao.addAndQueue(LogRow.of("weight", BodyWeight("2027-01-05", 100.1, WeightUnit.LB)))
        assertEquals(Outcome.DONE, device.engine.sync())
        old.requests.clear()
    }

    @After
    fun tearDown() = runBlocking {
        device.close()
        Settings(ApplicationProvider.getApplicationContext<Context>()).clear()
    }

    private suspend fun logIn(address: String) = device.engine.login(address, "the right password", "Test device")

    private suspend fun other() = checkNotNull(logIn(NEW))

    private suspend fun address() = device.server.current()?.address

    private suspend fun mine() = device.dao.allRideIds().toSet() + device.dao.allLogRecords().map { it.id }

    /** As if the new server were a restored copy of the old one, with a new ID. */
    private fun restore() {
        new.rides += old.rides
        new.types += old.types
        new.samples += old.samples
    }

    private fun FakeServer.wasSentTo() = requests.any { it.startsWith("PUT") || it == "POST /sync/push" }

    // SYS-22
    @Test
    fun `another server gets nothing before the user decided`() = runBlocking {
        val other = other()
        assertEquals(listOf(0, 0), listOf(other.records, other.shared))
        assertFalse(other.maybeSomeoneElses)
        assertEquals(listOf("POST /login", "GET /sync/pull"), new.requests)
        assertEquals(OLD, address())
        assertEquals("server-1", device.dao.syncState()!!.serverId)
        // The app was closed at the question, and later syncs as before.
        assertEquals(Outcome.DONE, device.engine.sync())
        assertFalse(new.wasSentTo())
    }

    // SYS-22
    @Test
    fun `staying with the server so far ends the login at the other one`() = runBlocking {
        device.change.cancel(other())
        assertEquals(listOf(0, 1), listOf(old.logouts, new.logouts))
        assertEquals(OLD, address())
        assertEquals(Outcome.DONE, device.engine.sync())
    }

    // SYS-22
    @Test
    fun `a server that fails while it is looked at changes nothing`() = runBlocking {
        new.refusePull = true
        assertTrue(runCatching { other() }.exceptionOrNull() is SyncException)
        assertEquals("the login there ends", 1, new.logouts)
        assertEquals(OLD, address())
        assertEquals("server-1", device.dao.syncState()!!.serverId)
    }

    // SYS-22
    @Test
    fun `the same server under a new address asks nothing`() = runBlocking {
        new.id = "server-1"
        restore()
        assertNull(logIn(NEW))
        assertEquals(NEW, address())
        assertEquals(Outcome.DONE, device.engine.sync())
    }

    // SYS-22
    @Test
    fun `a device without data asks nothing`() = runBlocking {
        val before = mine()
        assertEquals(setOf(ride, "weight"), before)
        assertNull(device.change.replaceWith(other()))
        assertEquals(emptySet<String>(), mine())
        new.token = "token-2"
        old.token = "token-1"
        assertNull(logIn(OLD))
        assertEquals("server-1", device.dao.syncState()!!.serverId)
        device.engine.sync()
        assertEquals("everything comes back from the server", before, mine())
    }

    // SYS-22
    @Test
    fun `moving sends everything to the other server and gets what it has`() = runBlocking {
        // Someone else's entry: none of this device's are there.
        new.types["theirs"] = old.types.getValue("weight")
        new.rides["theirs"] = old.rides.getValue("weight")
        val other = other()
        assertEquals(listOf(1, 0), listOf(other.records, other.shared))
        assertTrue(other.maybeSomeoneElses)
        device.engine.move(other)
        assertEquals(NEW, address())
        assertEquals(Outcome.DONE, device.engine.sync())
        assertEquals(setOf("theirs", ride, "weight"), new.rides.keys)
        assertEquals(setOf(ride), new.samples.keys)
        assertEquals(setOf("theirs", ride, "weight"), mine())
        assertEquals("the old server keeps its copy", setOf(ride, "weight"), old.rides.keys)
        assertEquals("only the login there ends", listOf(1, 0), listOf(old.logouts, new.logouts))
    }

    // SYS-22
    @Test
    fun `moving works without the server so far`() = runBlocking {
        val waiting = device.ride()
        old.offline = true
        device.engine.move(other())
        assertEquals(Outcome.DONE, device.engine.sync())
        assertEquals(setOf(ride, waiting, "weight"), new.rides.keys)
    }

    // SYS-22
    @Test
    fun `a move that stopped halfway is completed by the next sync`() = runBlocking {
        val other = other()
        // Only the first of the two steps of a move.
        device.server.save(other.server)
        assertEquals(Outcome.DONE, device.engine.sync())
        assertEquals("server-2", device.dao.syncState()!!.serverId)
        assertEquals(setOf(ride, "weight"), new.rides.keys)
    }

    // SYS-22
    @Test
    fun `a restored server is recognized as the user's own`() = runBlocking {
        restore()
        val other = other()
        assertEquals(listOf(2, 2), listOf(other.records, other.shared))
        assertFalse(other.maybeSomeoneElses)
        device.engine.move(other)
        assertEquals(Outcome.DONE, device.engine.sync())
        assertEquals(setOf(ride, "weight"), mine())
        assertEquals(setOf(ride, "weight"), new.rides.keys)
    }

    // SYS-22
    @Test
    fun `using what is on the other server needs a safe copy on the server so far`() = runBlocking {
        new.types["theirs"] = old.types.getValue("weight")
        new.rides["theirs"] = old.rides.getValue("weight")
        val other = other()

        val open = device.ride(finish = false)
        assertEquals(Obstacle.UNFINISHED_RIDE, device.change.replaceWith(other)!!.obstacle)
        device.finish(open)
        old.offline = true
        assertTrue(runCatching { device.change.replaceWith(other) }.exceptionOrNull() is SyncException)
        old.offline = false
        old.rejectWith = "invalid"
        assertNotNull(device.change.replaceWith(other))
        assertEquals("nothing is gone", setOf(ride, open, "weight"), mine())
        assertEquals(OLD, address())
        assertEquals(listOf(0, 0), listOf(old.backups, old.logouts))
    }

    // SYS-22
    @Test
    fun `using what is on the other server leaves only that`() = runBlocking {
        new.types["theirs"] = old.types.getValue("weight")
        new.rides["theirs"] = old.rides.getValue("weight")
        assertNull(device.change.replaceWith(other()))
        assertEquals("a backup, and the end of the login", listOf(1, 1), listOf(old.backups, old.logouts))
        assertEquals(NEW, address())
        assertEquals(Outcome.DONE, device.engine.sync())
        assertEquals(setOf("theirs"), mine())
        assertFalse("nothing of this device was sent there", new.wasSentTo())
        assertEquals(setOf(ride, "weight"), old.rides.keys)
    }

    // SYS-22
    @Test
    fun `what was added after the check stops the change`() = runBlocking {
        val other = other()
        val late = device.changeWith {
            Check.Safe(1, 1).also { device.dao.addAndQueue(LogRow.of("late", BodyWeight("2027-01-05", 100.2, WeightUnit.LB))) }
        }
        assertEquals(Check.Blocked(Obstacle.UNSENT, 1), late.replaceWith(other))
        assertEquals(setOf(ride, "weight", "late"), mine())
        assertEquals(OLD, address())
        assertEquals(Check.Blocked(Obstacle.UNSENT, 1), late.erase(isChecked = true))
        assertFalse(device.isErased)
    }

    // SYS-22
    @Test
    fun `a replacement that stopped halfway gets everything back`() = runBlocking {
        val other = other()
        // Only the first of the two steps: the database is empty, and the old server is still saved.
        assertEquals(Check.Safe(1, 1), device.switch.check())
        assertTrue(device.changes.replaceWith(other.serverId))
        assertEquals(emptySet<String>(), mine())
        assertEquals(Outcome.DONE, device.engine.sync())
        assertEquals(setOf(ride, "weight"), mine())
        assertEquals("server-1", device.dao.syncState()!!.serverId)
        assertFalse(new.wasSentTo())
    }

    // SYS-24
    @Test
    fun `disconnecting keeps everything and ends the login`() = runBlocking {
        old.rejectWith = "invalid"
        val waiting = device.ride()
        assertTrue(device.change.disconnect())
        assertNull(address())
        assertNull(device.dao.syncState())
        assertEquals(1, old.logouts)
        assertEquals(setOf(ride, waiting, "weight"), mine())

        // The same server again: no question, and what waited is sent.
        old.rejectWith = null
        old.token = "token-1"
        assertNull(logIn(OLD))
        assertEquals(Outcome.DONE, device.engine.sync())
        assertTrue(waiting in old.rides && waiting in old.samples)
        assertEquals(setOf(ride, waiting, "weight"), mine())
    }

    // SYS-22, SYS-24
    @Test
    fun `another server is noticed after disconnecting too`() = runBlocking {
        old.offline = true
        assertTrue("also without the server", device.change.disconnect())
        old.offline = false
        val other = other()
        assertNull("still without a server", address())
        assertNull(device.dao.syncState())
        device.engine.move(other)
        assertEquals(Outcome.DONE, device.engine.sync())
        assertEquals(setOf(ride, "weight"), new.rides.keys)
        assertEquals(setOf(ride), new.samples.keys)
    }

    // SYS-24
    @Test
    fun `a disconnect that stopped halfway can be done again`() = runBlocking {
        device.server.setLastId("server-1")
        device.changes.forgetServer()
        assertEquals(OLD, address())
        assertTrue(device.change.disconnect())
        assertNull(address())
        assertEquals("server-1", device.server.lastId())
        assertEquals(setOf(ride, "weight"), mine())
    }

    // SYS-24
    @Test
    fun `nothing changes during a ride`() = runBlocking {
        device.rideIsOpen = true
        assertFalse(device.change.disconnect())
        assertEquals(Check.Blocked(Obstacle.UNFINISHED_RIDE), device.change.erase(isChecked = false))
        assertEquals(OLD, address())
        assertFalse(device.isErased)
    }

    // SYS-24
    @Test
    fun `erasing ends the login, also when the server can't be reached`() = runBlocking {
        assertNull(device.change.erase(isChecked = true))
        assertTrue(device.isErased)
        assertEquals(1, old.logouts)
        device.isErased = false
        old.offline = true
        device.ride()
        assertNotNull("not safe any more", device.change.erase(isChecked = true))
        assertFalse(device.isErased)
        assertNull("after the second confirmation", device.change.erase(isChecked = false))
        assertTrue(device.isErased)
    }

    // SYS-24
    @Test
    fun `a server from before the logout route revokes the device`() = runBlocking {
        old.hasLogout = false
        assertTrue(api.logOut(device.server.current()!!))
        assertEquals(1, old.logouts)
        assertTrue("DELETE /devices/this-one" in old.requests)
    }

    private companion object {
        const val OLD = "https://old.test"
        const val NEW = "https://new.test"
    }
}
