package app.opeka.mobile.ride

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.core.ride.RideStatus
import app.opeka.core.route.TimeOfDay
import app.opeka.core.route.Weather
import app.opeka.core.route.WorldLook
import app.opeka.core.route.WorldTheme
import app.opeka.core.workout.ByFeel
import app.opeka.core.workout.FirstTest
import app.opeka.core.workout.SampleWorkouts
import app.opeka.mobile.ble.FakeGattLink
import app.opeka.mobile.ble.Ftms
import app.opeka.mobile.ble.FtmsTrainer
import app.opeka.mobile.ble.SavedTrainer
import app.opeka.mobile.ble.hex
import app.opeka.mobile.data.LogStore
import app.opeka.mobile.data.PlanRow
import app.opeka.mobile.data.PlannedWorkout
import app.opeka.mobile.data.RecordType
import app.opeka.mobile.data.FtpStore
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.RideRow
import app.opeka.mobile.data.Settings
import app.opeka.mobile.data.TestPlans
import app.opeka.mobile.ui.FinishedRide
import app.opeka.mobile.ui.RideViewModel
import app.opeka.mobile.ui.customOf
import app.opeka.mobile.world.WorldViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class RideServiceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dao get() = RideDatabase.get(context).rides()
    private val links = mutableListOf<FakeGattLink>()
    private val worlds = mutableListOf<WorldViewModel>()
    private val running = mutableListOf<ServiceController<RideService>>()

    // 25 km/h, 85 rpm, 133 W
    private val pedaling = hex("44 00 C4 09 AA 00 85 00")

    @Before
    fun setUp() {
        runBlocking {
            FtpStore(Settings(context), RideDatabase.get(context).sync()).save(140)
            Settings(context).setTrainer(SavedTrainer("00:00:5E:00:53:01", 0, "Test trainer"))
        }
        RideService.newTrainer = { _, _, scope ->
            FtmsTrainer(scope, SystemClock::elapsedRealtime) { FakeGattLink().also { links += it } }
        }
    }

    @After
    fun tearDown() {
        worlds.forEach { ViewModelStore().apply { put("world", it) }.clear() }
        running.toList().forEach(::kill)
        RideService.newTrainer = RideService.Companion::bluetoothTrainer
        RideDatabase.closeShared()
        runBlocking { Settings(context).clear() }
    }

    private fun launch(intent: Intent): ServiceController<RideService> =
        Robolectric.buildService(RideService::class.java, intent).create().startCommand(0, 1).also { running += it }

    /** Ends the service without ending the ride, as when Android kills the app. */
    private fun kill(service: ServiceController<RideService>) {
        if (running.remove(service)) service.destroy()
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Settings and the database answer from other threads, so give them real time too. */
    private fun waitFor(what: String, condition: () -> Boolean) {
        repeat(500) {
            if (condition()) return
            pass(10)
            Thread.sleep(10)
        }
        throw AssertionError("Never happened: $what")
    }

    private fun pedal(seconds: Int) = repeat(seconds) {
        links.last().notify(Ftms.BIKE_DATA, pedaling)
        pass(1_000)
    }

    private val state get() = RideService.active.value?.engine?.state?.value

    private fun activeRide(): RideRow? = runBlocking { dao.activeRide().first() }

    private fun startRide(): ServiceController<RideService> {
        val service = launch(startIntent("endurance-45"))
        waitFor("the trainer is ready") { state?.status == RideStatus.READY }
        pedal(20)
        waitFor("samples are saved") { activeRide()?.let { samples(it.id).size >= 20 } == true }
        return service
    }

    /** Adds a ride from the library to today, as the app does. */
    private fun startIntent(template: String): Intent {
        val custom = customOf(SampleWorkouts.load().single { it.id == template }, LocalDate.now())
        return RideService.startIntent(context, runBlocking { LogStore(RideDatabase.get(context).sync()).add(custom) })
    }

    // CUST-4, SYS-5
    @Test
    fun `a ride remembers the custom workout it was for`() {
        startRide()
        val ride = activeRide()!!
        val custom = runBlocking { LogStore(RideDatabase.get(context).sync()).custom(ride.planId!!) }
        assertEquals("Endurance 45 min", custom!!.name)
        assertEquals(RecordType.write(custom).toString(), ride.planJson)
    }

    // RIDE-12: the plan's targets are percentages of an FTP that I don't have
    @Test
    fun `without an FTP a planned ride goes by feel and still counts as done`() {
        RideDatabase.closeShared()
        context.deleteDatabase(RideDatabase.FILE_NAME)
        val plan = TestPlans.json(TestPlans.ride("0190a1b2-0000-7000-8000-000000000001", LocalDate.now().toString()))
        runBlocking { RideDatabase.get(context).sync().savePlan(PlanRow(tag = "1", json = plan)) }
        launch(RideService.startIntent(context, "0190a1b2-0000-7000-8000-000000000001"))
        waitFor("the trainer is ready") { state?.status == RideStatus.READY }
        pedal(5)
        waitFor("the ride is saved") { activeRide() != null }
        val ride = activeRide()!!
        assertEquals("0190a1b2-0000-7000-8000-000000000001", ride.planId)
        assertEquals(ByFeel.REFERENCE_WATTS, ride.ftpUsed)
        assertTrue(state!!.byFeel)
        assertEquals(50.0, state!!.plannedWatts!!, 0.0)
    }

    // TEST-8, RIDE-12
    @Test
    fun `what is ridden without an FTP`() {
        val normal = SampleWorkouts.load().first { !it.isTest }
        val ramp = FirstTest.GENTLE.workout("t").copy(referenceWatts = null)
        assertEquals("with an FTP nothing changes", normal, RideService.withoutFtp(normal, 140, null))
        assertEquals(ramp, RideService.withoutFtp(ramp, 140, null))
        assertTrue(RideService.withoutFtp(normal, null, null)!!.isByFeel)
        assertNull("the test has to be chosen", RideService.withoutFtp(ramp, null, null))
        assertEquals(200, RideService.withoutFtp(ramp, null, FirstTest.STANDARD)!!.referenceWatts)
    }

    // RIDE-1, SYS-5: also after the plan changed
    @Test
    fun `a planned ride starts from the stored plan and keeps its own copy`() {
        val plan = TestPlans.json(TestPlans.ride("0190a1b2-0000-7000-8000-000000000001", LocalDate.now().toString()))
        runBlocking { RideDatabase.get(context).sync().savePlan(PlanRow(tag = "1", json = plan)) }
        launch(RideService.startIntent(context, "0190a1b2-0000-7000-8000-000000000001"))
        waitFor("the trainer is ready") { state?.status == RideStatus.READY }
        pedal(5)
        waitFor("the ride is saved") { activeRide() != null }
        val ride = activeRide()!!
        assertEquals("row-1", ride.workoutId)
        assertEquals("Tempo", PlannedWorkout.read(ride.planJson!!)!!.name)
    }

    private fun samples(rideId: String) = runBlocking { dao.samples(rideId) }

    // RIDE-7
    @Test
    fun `a ride cut off by Android is resumed with its earlier samples, then saved`() {
        val first = startRide()
        val rideId = activeRide()!!.id
        val before = samples(rideId)
        kill(first)
        assertNull(RideService.active.value)
        assertEquals("nothing ended the ride", rideId, activeRide()!!.id)

        val second = launch(RideService.resumeIntent(context, rideId))
        waitFor("the trainer is back") { links.size == 2 && state?.started == true }
        pedal(20)
        assertEquals(RideStatus.RIDING, state!!.status)
        RideService.active.value!!.engine.end()
        waitFor("the service stops") { shadowOf(second.get()).isStoppedBySelf }

        assertNull(RideService.active.value)
        assertEquals(RideRow.PARTIAL, runBlocking { dao.ride(rideId) }!!.status)
        val after = samples(rideId)
        assertTrue(after.size > before.size)
        assertEquals(before, after.take(before.size))
        assertEquals(after.indices.map { it.toLong() }, after.map { it.seq })
        assertTrue("08 01" in links.last().commands)
        assertTrue(links.last().isClosed)
    }

    private fun wantsWorld() = runBlocking { Settings(context).wantsWorld.first() }

    private fun newWorld() = WorldViewModel(context as Application).also { worlds += it }

    private fun mark(world: WorldViewModel) = CoroutineScope(Dispatchers.Main.immediate).launch { world.mark() }.let { job -> waitFor("3D is noted") { job.isCompleted } }

    // VIEW-1, VIEW-12
    @Test
    @Config(qualifiers = "sw800dp")
    fun `3D is on for a new ride, and the world and its time of day can be chosen until the start`() {
        val world = newWorld()
        launch(startIntent("endurance-45"))
        waitFor("there is a world") { world.ui.value.world != null }
        waitFor("3D is on by itself") { world.ui.value.isOn }
        waitFor("the trainer is ready") { state?.status == RideStatus.READY }
        WorldTheme.entries.forEach { theme ->
            theme.times.forEach { time ->
                theme.weathers.forEach { weather ->
                    world.choose(theme, time, weather)
                    assertEquals(WorldLook(theme, time, weather), world.ui.value.look)
                }
            }
        }
        world.choose(WorldTheme.NEON, TimeOfDay.DUSK, Weather.CLOUDY)
        assertEquals("the neon city has only nights, without clouds", WorldLook(WorldTheme.NEON, TimeOfDay.NIGHT, Weather.CLEAR), world.ui.value.look)
        world.choose(WorldTheme.COAST, TimeOfDay.SUNSET, Weather.SNOW)
        assertEquals("it never snows on the coast", Weather.CLEAR, world.ui.value.look.weather)
        world.choose(WorldTheme.MOUNTAIN, TimeOfDay.DUSK, Weather.CLEAR)
        assertEquals("the mountains have no dusk", TimeOfDay.DAWN, world.ui.value.look.time)
        world.choose(WorldTheme.MOUNTAIN, TimeOfDay.NIGHT, Weather.SNOW)
        assertNull(runBlocking { dao.world(RideService.active.value!!.engine.rideId) })
        pedal(3)
        waitFor("the world is saved") { activeRide()?.let { runBlocking { dao.world(it.id) } } == world.ui.value.world }
        world.choose(WorldTheme.COAST, TimeOfDay.DUSK, Weather.CLEAR)
        assertEquals(WorldLook(WorldTheme.MOUNTAIN, TimeOfDay.NIGHT, Weather.SNOW), world.ui.value.look)
        waitFor("the theme is kept") { runBlocking { Settings(context).lastTheme.first() } == "mountain" }
        waitFor("the choice is kept") { runBlocking { Settings(context).wantsWorld.first() } }
    }

    // VIEW-4, VIEW-13, RIDE-7
    @Test
    @Config(qualifiers = "sw800dp")
    fun `after the app closed during 3D, Resume shows the standard screen and then the same world`() {
        val before = newWorld()
        val first = startRide()
        before.turn(true)
        mark(before)
        val saved = before.ui.value.world!!
        // The process ends, so nothing can tidy up. Only the note on the device is left.
        kill(first)
        waitFor("the end was seen") { before.ui.value.world == null }
        pass(500)
        Thread.sleep(200)
        runBlocking { Settings(context).markWorldShown(true) }

        val after = newWorld()
        waitFor("the crash is noticed") { after.ui.value.notice != null }
        launch(RideService.resumeIntent(context, saved.rideId))
        waitFor("the world is back") { after.ui.value.world != null }
        assertEquals(saved, after.ui.value.world)
        assertFalse(after.ui.value.isOn)
        assertTrue(after.ui.value.notice!!.startsWith("The app closed"))
        after.turn(true)
        assertTrue(after.ui.value.isOn)
        assertNull(after.ui.value.notice)
    }

    // VIEW-4
    @Test
    @Config(qualifiers = "sw800dp")
    fun `a view that stops brings the standard screen back, and the next ride starts in 3D again`() {
        val world = newWorld()
        startRide()
        world.turn(true)
        mark(world)
        val taken = samples(activeRide()!!.id).size
        world.stopped()
        assertFalse(world.ui.value.isOn)
        assertTrue(world.ui.value.notice!!.startsWith("The 3D view stopped"))
        pedal(5)
        assertEquals(RideStatus.RIDING, state!!.status)
        waitFor("samples go on") { samples(activeRide()!!.id).size >= taken + 5 }
        RideService.active.value!!.engine.end()
        waitFor("the ride is over") { RideService.active.value == null && world.ui.value.world == null }
        assertTrue(world.ui.value.wanted)
        assertFalse(world.ui.value.failed)
        assertFalse("a normal end is no crash", runBlocking { Settings(context).turnWorldOffAfterCrash() })
    }

    // VIEW-1
    @Test
    @Config(qualifiers = "sw800dp")
    fun `my switch to the standard view counts for one ride`() {
        val world = newWorld()
        startRide()
        waitFor("3D is on") { world.ui.value.isOn }
        world.turn(false)
        waitFor("the choice is saved") { !wantsWorld() }
        val again = newWorld()
        waitFor("the ride is there") { again.ui.value.world != null }
        assertFalse("reopening the screen keeps it", again.ui.value.isOn)
        RideService.active.value!!.engine.end()
        waitFor("the ride is over") { RideService.active.value == null && world.ui.value.world == null }
        launch(startIntent("endurance-60"))
        waitFor("the next one is in 3D") { world.ui.value.isOn }
    }

    // VIEW-1: the world is saved only at the start
    @Test
    @Config(qualifiers = "sw800dp")
    fun `my switch before the start survives reopening the screen`() {
        val world = newWorld()
        launch(startIntent("endurance-45"))
        waitFor("3D is on") { world.ui.value.isOn }
        assertNull(runBlocking { dao.world(RideService.active.value!!.engine.rideId) })
        world.turn(false)
        waitFor("the choice is saved") { !wantsWorld() }
        val again = newWorld()
        waitFor("the ride is there") { again.ui.value.world != null }
        assertFalse(wantsWorld())
        assertFalse(again.ui.value.isOn)
    }

    // VIEW-4: only the screen was closed
    @Test
    @Config(qualifiers = "sw800dp")
    fun `reopening the screen during a ride is no crash, and the end of the ride clears the note`() {
        val world = newWorld()
        startRide()
        world.turn(true)
        mark(world)
        val again = newWorld()
        waitFor("3D is still on") { again.ui.value.isOn }
        assertEquals(world.ui.value.world, again.ui.value.world)
        assertNull(again.ui.value.notice)
        RideService.active.value!!.engine.end()
        waitFor("the ride is over") { RideService.active.value == null }
        waitFor("the note is gone") { runBlocking { !Settings(context).turnWorldOffAfterCrash() } }
    }

    // VIEW-1
    @Test
    @Config(qualifiers = "sw411dp")
    fun `a phone has no 3D view`() {
        val world = newWorld()
        startRide()
        pass(500)
        assertNull(world.ui.value.world)
        assertNull(runBlocking { dao.world(activeRide()!!.id) })
    }

    // RIDE-7
    @Test
    fun `a new ride does not start while another is unfinished`() {
        kill(startRide())
        val second = launch(startIntent("endurance-60"))
        waitFor("the service stops") { shadowOf(second.get()).isStoppedBySelf }
        assertEquals("endurance-45", activeRide()!!.workoutId)
    }

    // RIDE-7
    @Test
    fun `swiping the app away keeps a ride going but ends the wait for one`() {
        val riding = startRide()
        riding.get().onTaskRemoved(null)
        pedal(2)
        assertEquals(RideStatus.RIDING, state!!.status)
        RideService.active.value!!.engine.end()
        waitFor("the service stops") { shadowOf(riding.get()).isStoppedBySelf }
        kill(riding)

        val waiting = launch(startIntent("endurance-45"))
        waitFor("the trainer is ready") { state?.status == RideStatus.READY }
        waiting.get().onTaskRemoved(null)
        waitFor("the service stops") { shadowOf(waiting.get()).isStoppedBySelf }
        assertNull(activeRide())
    }

    // LOG-6: the finish screen asks about this ride
    @Test
    fun `when a ride ends, the screen moves on to that ride`() {
        val model = RideViewModel(ApplicationProvider.getApplicationContext())
        startRide()
        val rideId = activeRide()!!.id
        waitFor("the ride shows") { model.ui.value.ride?.started == true }
        assertNull(model.ui.value.finished)
        model.onRide { end() }
        waitFor("the ride is over") { model.ui.value.ride == null }
        assertEquals(FinishedRide(rideId), model.ui.value.finished)
        model.leaveFinish()
        assertNull(model.ui.value.finished)
    }

    // SYS-15, SYS-21
    @Test
    fun `the notification shows no health data`() {
        startRide()
        val manager = context.getSystemService(NotificationManager::class.java)
        val shown = shadowOf(manager).allNotifications.single()
        assertNotNull(shown.contentIntent)
        assertEquals("Ride in progress", shown.extras.getString(Notification.EXTRA_TITLE))
        assertNull(shown.extras.getString(Notification.EXTRA_TEXT))
    }
}
