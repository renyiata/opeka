package app.opeka.mobile.sync

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.Settings
import app.opeka.mobile.ui.SyncUi
import app.opeka.mobile.ui.SyncViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class SyncWorkerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val fake = FakeServer()
    private val api = ServerApi(fake.engine)

    @Before
    fun setUp() {
        SyncWorker.newEngine = {
            SyncEngine(RideDatabase.get(app).sync(), ServerSettings(Settings(app), FakeCipher), api, { false })
        }
    }

    @After
    fun tearDown() {
        SyncWorker.newEngine = SyncWorker.Companion::defaultEngine
        RideDatabase.closeShared()
        runBlocking { Settings(app).clear() }
    }

    private suspend fun work() = TestListenableWorkerBuilder<SyncWorker>(app).build().doWork()

    private fun SyncViewModel.waitFor(what: String, condition: (SyncUi) -> Boolean): SyncUi {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            ui.value.takeIf { !it.busy && condition(it) }?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("Never happened: $what. ${ui.value}")
    }

    // SYS-3
    @Test
    fun `an unreachable server is tried again later`() = runBlocking {
        assertEquals("not connected yet", ListenableWorker.Result.success(), work())
        SyncWorker.newEngine(app).login("https://opeka.test", "the right password", "Test device")
        assertEquals(ListenableWorker.Result.success(), work())
        fake.offline = true
        assertEquals(ListenableWorker.Result.retry(), work())
        fake.offline = false
        fake.token = "token-2"
        assertEquals("only a new login helps", ListenableWorker.Result.success(), work())
    }

    // SYS-3
    @Test
    fun `syncing waits for a network and repeats every 6 hours`() {
        val manager = WorkManager.getInstance(app)
        repeat(2) {
            SyncWorker.soon(app)
            SyncWorker.regularly(app)
        }
        val waiting = listOf("sync", "sync-regularly")
            .flatMap { manager.getWorkInfosForUniqueWork(it).get() }
            .filter { !it.state.isFinished }
        assertEquals(2, waiting.size)
        assertTrue(waiting.all { it.constraints.requiredNetworkType == NetworkType.CONNECTED })
        assertEquals(TimeUnit.HOURS.toMillis(6), waiting.firstNotNullOf { it.periodicityInfo }.repeatIntervalMillis)
    }

    // SYS-24
    @Test
    fun `without a server the plan needs no network, and with one it ends`() = runBlocking {
        val manager = WorkManager.getInstance(app)
        repeat(2) { PlanWorker.regularly(app) }
        fun waiting() = manager.getWorkInfosForUniqueWork(PlanWorker.NAME).get().filter { !it.state.isFinished }
        assertEquals(NetworkType.NOT_REQUIRED, waiting().single().constraints.requiredNetworkType)
        suspend fun plan() = TestListenableWorkerBuilder<PlanWorker>(app).build().doWork()
        assertEquals(ListenableWorker.Result.success(), plan())
        assertEquals(1, waiting().size)
        SyncWorker.newEngine(app).login("https://opeka.test", "the right password", "Test device")
        assertEquals(ListenableWorker.Result.success(), plan())
        assertEquals(0, waiting().size)
    }

    // SYS-10
    @Test
    fun `the screen follows the login and the first sync`() {
        val model = SyncViewModel(app)
        model.login("nowhere")
        assertEquals("no server yet", null, model.waitFor("nothing") { true }.address)
        model.connect("http://opeka.test")
        assertTrue("SYS-14", "HTTPS" in model.waitFor("the refusal") { it.message != null }.message!!)
        model.findRoot = { address -> null.also { assertEquals("https://opeka.test", address) } }
        model.connect("Opeka.test/")
        assertEquals("https://opeka.test", model.waitFor("the server") { it.chosen != null }.chosen!!.address)
        model.login("wrong")
        assertEquals(null, model.waitFor("wrong password") { it.message == "Wrong password." }.address)
        model.login("the right password")
        val ui = model.waitFor("the first sync") { it.lastSyncAt != null }
        assertEquals("SYS-22", "https://opeka.test", ui.address)
        assertEquals(null, ui.chosen)
        assertEquals(0, ui.unsynced)
    }
}
