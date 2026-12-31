package app.opeka.mobile.data

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import app.opeka.mobile.sync.Upcoming
import java.time.LocalDate

/**
 * What only a ride-only device does (SYS-20): it removes its copy of a ride that is safe on the server. Everywhere
 * else a ride is never erased, which is why this isn't part of [RideDao] or [SyncDao].
 */
@Dao
interface RideOnlyDao : SyncDao {
    @Query("SELECT id FROM ride WHERE status != 'active' ORDER BY started_at")
    suspend fun finishedRideIds(): List<String>

    /** The server has all of [sent]. False if an answer changed meanwhile, which then still has to be sent. */
    @Transaction
    suspend fun confirmSent(sent: RideRow): Boolean {
        if (ride(sent.id) != sent || sent.status == RideRow.ACTIVE) return false
        dropOutbox(sent.id)
        samplesSent(sent.id)
        return true
    }

    @Query("UPDATE ride SET deleted = 1 WHERE id = :rideId AND status != 'active'")
    suspend fun hideDeleted(rideId: String)

    /** Call this only after the server confirmed the record and the checksum, and has both in a verified backup. */
    @Transaction
    suspend fun removeConfirmed(sent: RideRow) {
        if (!confirmSent(sent)) return
        dropSamples(sent.id)
        dropEvents(sent.id)
        dropMetrics(sent.id)
        dropWorld(sent.id)
        dropEarlier(sent.id)
        dropRide(sent.id)
        dropUnusedWorkouts()
    }

    /** Replaces what was there before. The rest of the app reads it like the plan and FTP of a full device. */
    @Transaction
    suspend fun saveUpcoming(upcoming: Upcoming, today: LocalDate) {
        val rides = upcoming.rides.map {
            PlannedWorkout(
                id = it.id,
                day = it.day,
                part = it.part ?: "evening",
                sport = LoggedSport.INDOOR_BIKE,
                name = it.name,
                minutes = it.minutes,
                rpe = it.rpe,
                test = it.test,
                testValues = it.testValues,
                ride = it.ride,
            )
        }
        savePlan(PlanRow(tag = "", json = SeasonPlan(rides).toJson()))
        upcoming.ftp?.let { setLogRecord(LogRow.of(FTP_ID, UserStat(Stat.FTP.wire, today.toString(), it.toDouble()))) }
    }

    // Used only by the transactions above.

    @Query("DELETE FROM outbox WHERE ride_id = :rideId")
    suspend fun dropOutbox(rideId: String)

    @Query("DELETE FROM ride_sample WHERE ride_id = :rideId")
    suspend fun dropSamples(rideId: String)

    @Query("DELETE FROM ride_event WHERE ride_id = :rideId")
    suspend fun dropEvents(rideId: String)

    @Query("DELETE FROM ride_metric WHERE ride_id = :rideId")
    suspend fun dropMetrics(rideId: String)

    @Query("DELETE FROM ride_world WHERE ride_id = :rideId")
    suspend fun dropWorld(rideId: String)

    @Query("DELETE FROM earlier_version WHERE record_id = :rideId")
    suspend fun dropEarlier(rideId: String)

    @Query("DELETE FROM ride WHERE id = :rideId AND status != 'active'")
    suspend fun dropRide(rideId: String)

    @Query("DELETE FROM workout_def WHERE NOT EXISTS (SELECT 1 FROM ride WHERE workout_id = workout_def.id AND workout_version = workout_def.version)")
    suspend fun dropUnusedWorkouts()

    private companion object {
        const val FTP_ID = "ftp"
    }
}
