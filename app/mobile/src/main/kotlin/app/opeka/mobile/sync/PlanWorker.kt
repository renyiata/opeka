package app.opeka.mobile.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.opeka.mobile.data.OwnPlanner
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.ride.RideService
import java.util.concurrent.TimeUnit

/**
 * Makes the weekly review even if the app isn't opened, as the server does after midnight (SYS-24). It needs no
 * network. Once there is a server, it ends itself.
 */
class PlanWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val planner = planner(applicationContext)
        if (planner.isInCharge()) planner.update() else WorkManager.getInstance(applicationContext).cancelUniqueWork(NAME)
        return Result.success()
    }

    companion object {
        const val NAME = "plan"

        fun planner(context: Context) = OwnPlanner(RideDatabase.get(context).own(), rideIsOpen = { RideService.active.value != null })

        /** The app that calls this is open and already plans, so the first run is later. */
        fun regularly(context: Context) {
            val work = PeriodicWorkRequestBuilder<PlanWorker>(6, TimeUnit.HOURS).setInitialDelay(6, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}
