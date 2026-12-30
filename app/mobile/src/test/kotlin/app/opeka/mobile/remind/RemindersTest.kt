package app.opeka.mobile.remind

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.opeka.mobile.data.CustomWorkout
import app.opeka.mobile.data.InjuryIllness
import app.opeka.mobile.data.LogEntry
import app.opeka.mobile.data.LogStore
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Settings
import app.opeka.mobile.data.TestPlans
import app.opeka.mobile.ui.LogUi
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** UI-19. Every value is invented. */
@RunWith(AndroidJUnit4::class)
class RemindersTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.parse("2027-01-05")
    private val run = CustomWorkout(LoggedSport.RUN, "Easy", today.toString(), 1800, targetRpe = 4.0)

    @Before
    fun allow() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    @After
    fun tearDown() {
        RideDatabase.closeShared()
        app.deleteDatabase(RideDatabase.FILE_NAME)
        runBlocking { Settings(app).clear() }
    }

    private fun at(hour: Int, minute: Int = 0): ZonedDateTime = today.atTime(hour, minute).atZone(zone)

    private fun show(hour: Int) = runBlocking { Reminders.show(app, at(hour)) }

    private fun shown() = notifications.allNotifications.map { "${it.extras.getCharSequence("android.title")}|${it.extras.getCharSequence("android.text")}" }

    private fun left(vararg records: CustomWorkout, plan: SeasonPlan? = null) =
        LogUi.of(records.mapIndexed { at, one -> LogEntry("$at", one) }, emptyList(), emptyMap(), today, zone, plan).left

    @Test
    fun `the next one is at 8 or at 18 by the clock on the wall`() {
        assertEquals(at(8), Reminders.next(at(7, 59)))
        assertEquals(at(18), Reminders.next(at(8)))
        assertEquals(at(8).plusDays(1), Reminders.next(at(18)))
        val change = LocalDate.parse("2027-03-27").atTime(20, 0).atZone(zone)
        assertEquals("8:00 also after the clocks change", 8, Reminders.next(change).hour)
    }

    @Test
    fun `it says what the workout is and what it is for`() {
        val left = left(plan = TestPlans.of(TestPlans.run("a", today.toString())))
        val planned = checkNotNull(left.single().single().planned)
        val one = checkNotNull(Reminders.of(left, today, isEvening = false))
        assertTrue(one.title, one.title.startsWith("Today: ${planned.name}, "))
        assertTrue(one.text, one.text.startsWith(checkNotNull(planned.purpose)))
        assertNull(Reminders.of(emptyList(), today, isEvening = false))
    }

    @Test
    fun `two workouts are named together, and nothing is ever called unfinished`() {
        val both = left(run, run.copy(sport = LoggedSport.SWIM, name = "Long swim"))
        val evening = checkNotNull(Reminders.of(both, today, isEvening = true))
        assertEquals("This evening: run, then swim", evening.title)
        for (day in 0L..20L) for (isEvening in listOf(false, true)) {
            val text = checkNotNull(Reminders.of(both, today.plusDays(day), isEvening)).let { it.title + it.text }.lowercase()
            for (word in listOf("still", "yet", "miss", "finish", "forg", "late", "should", "only")) assertTrue("$word in $text", word !in text)
        }
    }

    @Test
    fun `it comes in the morning, and in the evening only if something is left`() {
        val log = LogStore(RideDatabase.get(app).own()) { today }
        show(8)
        assertEquals("no workout", emptyList<String>(), shown())
        runBlocking { log.add(run) }
        show(8)
        assertEquals(1, shown().size)
        assertTrue(shown().single(), shown().single().startsWith("Today: Easy, 30 min|"))
        show(18)
        assertTrue("the evening replaces it", shown().single().startsWith("This evening: "))
        Reminders.clear(app)
        val id = runBlocking { log.entries.first().single().id }
        runBlocking { log.add(LoggedWorkout(LoggedSport.RUN, today.toString(), 1800, planId = id)) }
        show(18)
        assertEquals("done", emptyList<String>(), shown())
    }

    @Test
    fun `there is none if I turned it off, am ill or did not allow it`() {
        val log = LogStore(RideDatabase.get(app).own()) { today }
        runBlocking { log.add(run); Settings(app).setReminders(false) }
        show(8)
        runBlocking { Settings(app).setReminders(true) }
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        show(8)
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
        runBlocking { log.add(InjuryIllness("illness", today.toString())) }
        show(8)
        assertEquals(emptyList<String>(), shown())
    }

    // SYS-21
    @Test
    fun `a ride-only device never reminds`() {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        runBlocking { RideDatabase.becomeRideOnly(app, "server-1") }
        ReminderReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        show(8)
        assertEquals(0, alarms.scheduledAlarms.size)
        assertEquals(emptyList<String>(), shown())
    }

    @Test
    fun `a restart sets the alarm again, once`() {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        repeat(2) { ReminderReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED)) }
        assertEquals(1, alarms.scheduledAlarms.size)
    }

    // SYS-15
    @Test
    fun `a private lock screen shows no workout`() {
        runBlocking { LogStore(RideDatabase.get(app).own()) { today }.add(run) }
        show(8)
        val public = notifications.allNotifications.single().publicVersion
        assertEquals("Workout today", public.extras.getCharSequence("android.title").toString())
        assertNull(public.extras.getCharSequence("android.text"))
    }
}
