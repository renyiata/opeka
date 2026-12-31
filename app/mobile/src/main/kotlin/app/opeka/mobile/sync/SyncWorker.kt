package app.opeka.mobile.sync

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.VisibleForTesting
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.Settings
import app.opeka.mobile.ride.RideService
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Syncs in the background (SYS-3). It carries no data itself, so nothing personal reaches WorkManager's files. */
class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = when (syncNow(applicationContext)) {
        SyncEngine.Outcome.TRY_LATER -> Result.retry()
        // Postponed: the ride service asks again when the ride is over.
        else -> Result.success()
    }

    companion object {
        private const val SOON = "sync"
        private const val REGULARLY = "sync-regularly"
        private val api by lazy { ServerApi() }
        private val online = Constraints(requiredNetworkType = NetworkType.CONNECTED)

        /** Tests replace this to run without a server. */
        @VisibleForTesting
        internal var newEngine: (Context) -> SyncEngine = ::defaultEngine

        @VisibleForTesting
        internal var newRideOnlySync: (Context) -> RideOnlySync = ::defaultRideOnlySync

        /** The way this device syncs: everything, or only its rides (SYS-18). */
        suspend fun syncNow(context: Context): SyncEngine.Outcome =
            if (RideDatabase.isRideOnly(context)) newRideOnlySync(context).sync() else newEngine(context).sync()

        fun defaultRideOnlySync(context: Context) = RideOnlySync(
            RideDatabase.get(context).rideOnly(),
            ServerSettings(Settings(context), KeystoreCipher),
            api,
            rideIsOpen = { RideService.active.value != null },
        )

        fun defaultSwitch(context: Context) = RideOnlySwitch(
            context,
            RideDatabase.get(context).sync(),
            ServerSettings(Settings(context), KeystoreCipher),
            api,
            newEngine(context),
            rideIsOpen = { RideService.active.value != null },
        )

        fun defaultEngine(context: Context) = SyncEngine(
            RideDatabase.get(context).sync(),
            ServerSettings(Settings(context), KeystoreCipher),
            api,
            rideIsOpen = { RideService.active.value != null },
            mayUseNetwork = {
                context.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED
            },
            timeZone = { ZoneId.systemDefault().id },
        )

        fun defaultServerChange(context: Context): ServerChange {
            val app = context.applicationContext
            return ServerChange(
                RideDatabase.get(app).serverChange(),
                ServerSettings(Settings(app), KeystoreCipher),
                api,
                newEngine(app),
                rideIsOpen = { RideService.active.value != null },
                check = { if (RideDatabase.isRideOnly(app)) newRideOnlySync(app).check() else defaultSwitch(app).check() },
                // Android removes every file, setting and key of the app, and ends it.
                eraseAll = { app.getSystemService(ActivityManager::class.java).clearApplicationUserData() },
            )
        }

        /** There is no server any more. */
        fun stop(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(SOON)
            WorkManager.getInstance(context).cancelUniqueWork(REGULARLY)
        }

        /** Syncs as soon as there is a network. Replaces a waiting try, which would only delay this one. */
        fun soon(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                SOON,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SyncWorker>()
                    .setConstraints(online)
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.MINUTES)
                    .build(),
            )
        }

        fun regularly(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                REGULARLY,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(online).build(),
            )
        }
    }
}
