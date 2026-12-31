package app.opeka.mobile.ride

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import app.opeka.core.ride.RideEngine
import app.opeka.core.uuidV7
import app.opeka.core.workout.ByFeel
import app.opeka.core.workout.FirstTest
import app.opeka.core.workout.Workout
import app.opeka.mobile.MainActivity
import app.opeka.mobile.R
import app.opeka.mobile.ble.AndroidGattLink
import app.opeka.mobile.ble.FtmsTrainer
import app.opeka.mobile.ble.SavedTrainer
import app.opeka.mobile.ble.TrainerScanner
import app.opeka.mobile.data.FtpStore
import app.opeka.mobile.data.LogStore
import app.opeka.mobile.data.RecordType
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.RideStore
import app.opeka.mobile.data.rideOrNull
import app.opeka.mobile.data.SeasonPlan
import app.opeka.mobile.data.Settings
import app.opeka.mobile.sync.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Owns the ride, so closing or rotating the screen changes nothing (RIDE-7).
 *
 * If Android kills the app, the service does not start again by itself. The next time the app opens, it
 * offers to resume the ride.
 */
class RideService : Service() {
    class ActiveRide(val engine: RideEngine, val trainer: FtmsTrainer)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var busy = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android requires this for every start, even one that is then ignored.
        startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (!busy) {
            busy = true
            scope.launch {
                val ride = intent?.let { prepare(it) }
                if (ride != null) run(ride)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away must not end a ride, but there is no reason to keep waiting for one to start.
        val engine = active.value?.engine ?: return
        if (!engine.state.value.started) engine.end()
    }

    override fun onDestroy() {
        mutableActive.value = null
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    /** Null if something needed is missing. The screen checks all of it first, so there is nothing to explain. */
    private suspend fun prepare(intent: Intent): ActiveRide? {
        val settings = Settings(this)
        val dao = RideDatabase.get(this).sync()
        val store = RideStore(dao)
        val saved = settings.trainer.first() ?: return null
        val trainer = newTrainer(this, saved, scope) ?: return null

        val rideId = intent.getStringExtra(EXTRA_RIDE_ID)
        val engine = if (rideId != null) {
            val point = store.resumePoint(rideId) ?: return null
            RideEngine(trainer, point, store, scope, SystemClock::elapsedRealtime, System::currentTimeMillis)
        } else {
            val workoutId = intent.getStringExtra(EXTRA_WORKOUT_ID) ?: return null
            val custom = LogStore(dao).custom(workoutId)
            val planned = if (custom == null) SeasonPlan.read(dao.plan()?.json)?.workouts?.find { it.id == workoutId } else null
            val workout = custom?.rideOrNull() ?: planned?.rideOrNull() ?: return null
            val copy = custom?.let { RecordType.write(it).toString() } ?: checkNotNull(planned).toJson()
            val ftp = FtpStore(settings, dao).state.first().watts
            val test = FirstTest.entries.find { it.name == intent.getStringExtra(EXTRA_FIRST_TEST) }
            val ridden = withoutFtp(workout, ftp, test) ?: return null
            // An interrupted ride has to be resumed or finished first.
            if (store.unfinished.first() != null) return null
            RideEngine(trainer, ridden, ridden.referenceWatts ?: checkNotNull(ftp), store.logFor(workoutId, copy), scope, SystemClock::elapsedRealtime, System::currentTimeMillis)
        }
        return ActiveRide(engine, trainer)
    }

    private suspend fun run(ride: ActiveRide) {
        // No time limit: a ride has no fixed length. onDestroy releases it.
        @Suppress("WakelockTimeout")
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "opeka:ride")
            .also { it.acquire() }
        ride.engine.begin()
        mutableActive.value = ride
        ride.engine.awaitFinished()
        mutableActive.value = null
        // Also after a ride that never started: a sync may have been waiting for this.
        SyncWorker.soon(this)
    }

    /** Says only that a ride is open: it can show on the lock screen, and other apps may read it (SYS-15, SYS-21). */
    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Ride in progress", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ride)
            .setContentTitle("Ride in progress")
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_WORKOUT)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val EXTRA_WORKOUT_ID = "workout_id"
        private const val EXTRA_FIRST_TEST = "first_test"
        private const val EXTRA_RIDE_ID = "ride_id"
        private const val CHANNEL_ID = "ride"
        private const val NOTIFICATION_ID = 1

        private val mutableActive = MutableStateFlow<ActiveRide?>(null)

        /** The ride being run, from connecting until it is saved. */
        val active: StateFlow<ActiveRide?> = mutableActive

        /** Tests replace this to run without Bluetooth. */
        @VisibleForTesting
        internal var newTrainer: (Context, SavedTrainer, CoroutineScope) -> FtmsTrainer? = ::bluetoothTrainer

        /** For an indoor ride of today, planned or added by the user. */
        fun startIntent(context: Context, workoutId: String, firstTest: FirstTest? = null): Intent =
            Intent(context, RideService::class.java).putExtra(EXTRA_WORKOUT_ID, workoutId).putExtra(EXTRA_FIRST_TEST, firstTest?.name)

        /**
         * What to ride if there is no FTP (RIDE-12, TEST-8). Null for a ramp test without a choice of the first test.
         */
        internal fun withoutFtp(workout: Workout, ftp: Int?, test: FirstTest?): Workout? = when {
            ftp != null || workout.referenceWatts != null -> workout
            workout.isTest -> test?.workout(uuidV7().toString())
            else -> ByFeel.of(workout, uuidV7().toString())
        }

        fun resumeIntent(context: Context, rideId: String): Intent =
            Intent(context, RideService::class.java).putExtra(EXTRA_RIDE_ID, rideId)

        internal fun bluetoothTrainer(context: Context, saved: SavedTrainer, scope: CoroutineScope): FtmsTrainer? {
            val device = TrainerScanner(context).find(saved) ?: return null
            return FtmsTrainer(scope, SystemClock::elapsedRealtime) {
                AndroidGattLink(context.applicationContext, device)
            }
        }
    }
}
