package app.opeka.mobile.remind

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import app.opeka.core.load.durationText
import app.opeka.mobile.MainActivity
import app.opeka.mobile.R
import app.opeka.mobile.data.CUSTOM_PREFIX
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.LogStore
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.RideStore
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Settings
import app.opeka.mobile.ride.RideService
import app.opeka.mobile.ui.LogUi
import app.opeka.mobile.ui.kind
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class Reminder(val title: String, val text: String)

/**
 * Reminders at 8:00 on a day with a workout, and at 18:00 if one is left (UI-19). Never on a ride-only device (SYS-21),
 * and never about anything else.
 */
object Reminders {
    val MORNING: LocalTime = LocalTime.of(8, 0)
    val EVENING: LocalTime = LocalTime.of(18, 0)
    private const val CHANNEL_ID = "workouts"
    private const val NOTIFICATION_ID = 2

    fun next(now: ZonedDateTime): ZonedDateTime =
        listOf(now.with(MORNING), now.with(EVENING)).firstOrNull { it > now } ?: now.plusDays(1).with(MORNING)

    /**
     * The text about the workouts that are [left] today, with the purpose if there is only one. Null if there are none.
     */
    fun of(left: List<List<DayWorkout>>, isEvening: Boolean): Reminder? {
        if (left.isEmpty()) return null
        val names = left.map { session -> session.first().brick?.takeIf { session.size > 1 }?.name ?: session.first().name.removePrefix(CUSTOM_PREFIX) }
        val times = left.map { session -> durationText(session.sumOf { it.seconds }) }
        val whenIsIt = if (isEvening) "This evening" else "Today"
        val only = left.singleOrNull() ?: return Reminder(
            "$whenIsIt: " + left.map { session -> session.map { it.sport.kind.text.lowercase() }.distinct().joinToString(" and ") }.distinct().joinToString(", then "),
            names.zip(times) { name, time -> "$name, $time." }.joinToString("\n"),
        )
        val purpose = only.first().brick?.takeIf { only.size > 1 }?.purpose ?: only.first().content?.purpose
        return Reminder("$whenIsIt: ${names.single()}, ${times.single()}", purpose.orEmpty())
    }

    fun isAllowed(context: Context) = manager(context).areNotificationsEnabled()

    fun androidSettings(context: Context): Intent = Intent(ACTION_APP_NOTIFICATION_SETTINGS).putExtra(EXTRA_APP_PACKAGE, context.packageName)

    /** Replaces the alarm that waits. */
    fun arm(context: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val alarm = PendingIntent.getBroadcast(context, 0, Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.REMIND), PendingIntent.FLAG_IMMUTABLE)
        context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next(now).toInstant().toEpochMilli(), alarm)
    }

    /** Uses only data on this device, so it works offline. */
    suspend fun show(context: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        // During a ride there is nothing to remind the user of.
        if (RideDatabase.isRideOnly(context) || Settings(context).reminders.first() == false || !isAllowed(context) || RideService.active.value != null) return
        val dao = RideDatabase.get(context).own()
        val log = LogUi.of(LogStore(dao).entries.first(), RideStore(dao).history.first(), emptyMap(), now.toLocalDate(), now.zone, SeasonPlan.read(dao.plan()?.json))
        // Nobody should train while ill.
        if (log.health.illnesses.isNotEmpty() || log.marks.any { it.record.kind == "illness" && it.covers(log.today) }) return
        val reminder = of(log.left, isEvening = now.toLocalTime() >= EVENING) ?: return
        manager(context).createNotificationChannel(NotificationChannel(CHANNEL_ID, "Workout reminders", NotificationManager.IMPORTANCE_DEFAULT))
        manager(context).notify(NOTIFICATION_ID, notification(context, reminder, now))
    }

    fun clear(context: Context) = manager(context).cancel(NOTIFICATION_ID)

    private fun notification(context: Context, reminder: Reminder, now: ZonedDateTime): Notification {
        val open = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        fun builder() = Notification.Builder(context, CHANNEL_ID).setSmallIcon(R.drawable.ic_ride).setContentIntent(open).setCategory(Notification.CATEGORY_REMINDER)
        return builder()
            .setContentTitle(reminder.title)
            .setContentText(reminder.text)
            .setStyle(Notification.BigTextStyle().bigText(reminder.text))
            // Shown instead if Android hides private content on the lock screen (SYS-15).
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(builder().setContentTitle("Workout today").build())
            // The text is wrong from tomorrow on.
            .setTimeoutAfter(now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli() - now.toInstant().toEpochMilli())
            .setAutoCancel(true)
            .build()
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}

/** Runs at the time of the reminder, and when Android forgot the alarm or has to move it. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (RideDatabase.isRideOnly(context)) return
        Reminders.arm(context)
        if (intent.action != REMIND) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                Reminders.show(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val REMIND = "app.opeka.REMIND"
    }
}
