package app.opeka.mobile.data

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction

/** What only a change of the server does (SYS-22, SYS-24). Used only by [app.opeka.mobile.sync.ServerChange]. */
@Dao
interface ServerChangeDao : SyncDao {
    /**
     * Rides and changes that a server may not have. It counts what is being ridden, was never sent or not confirmed,
     * and what the user chose not to upload.
     */
    @Query(
        "SELECT (SELECT count(*) FROM outbox) + (SELECT count(*) FROM ride WHERE upload != 'yes' OR status = 'active' OR " +
            "(samples_sent = 0 AND EXISTS (SELECT 1 FROM ride_sample WHERE ride_id = ride.id)))",
    )
    suspend fun unconfirmed(): Int

    /**
     * Removes this device's copy of everything and uses another server instead. Call this only after
     * [app.opeka.mobile.sync.RideOnlySwitch.check] was safe and the user agreed. False if something was added since.
     * Then nothing changed.
     */
    @Transaction
    suspend fun replaceWith(serverId: String): Boolean {
        if (unconfirmed() > 0) return false
        dropAllSamples()
        dropAllEvents()
        dropAllMetrics()
        dropAllWorlds()
        dropAllEarlier()
        dropAllRides()
        dropAllWorkouts()
        dropAllLogs()
        dropPlan()
        forgetServer()
        connect(SyncStateRow(serverId = serverId))
        return true
    }

    /**
     * The device plans on its own from now on. The log and everything that waits to be sent stay. The plan and reviews
     * from before the server are dropped, because they stopped when it was connected.
     */
    @Transaction
    suspend fun forgetServer() {
        clearConflicts()
        dropOwnParts()
        dropOwnShown()
        dropState()
    }

    // Used only by the transactions above.

    @Query("DELETE FROM ride_sample")
    suspend fun dropAllSamples()

    @Query("DELETE FROM ride_event")
    suspend fun dropAllEvents()

    @Query("DELETE FROM ride_metric")
    suspend fun dropAllMetrics()

    @Query("DELETE FROM ride_world")
    suspend fun dropAllWorlds()

    @Query("DELETE FROM earlier_version")
    suspend fun dropAllEarlier()

    @Query("DELETE FROM ride")
    suspend fun dropAllRides()

    @Query("DELETE FROM workout_def")
    suspend fun dropAllWorkouts()

    @Query("DELETE FROM log_record")
    suspend fun dropAllLogs()

    @Query("DELETE FROM season_plan")
    suspend fun dropPlan()

    @Query("DELETE FROM own_part")
    suspend fun dropOwnParts()

    @Query("DELETE FROM own_shown")
    suspend fun dropOwnShown()

    @Query("DELETE FROM sync_state")
    suspend fun dropState()
}
