package app.opeka.mobile.data

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

/**
 * There is no way to erase anything. Only an active ride can be recorded to. Once it is finished, only its answers can
 * change, and every earlier version of them is kept. Deleting a ride only marks it (LOG-9). Inserts ignore rows that
 * already exist, because the engine repeats a save if it doesn't know the result.
 */
@Dao
interface RideDao {
    @Transaction
    suspend fun start(workout: WorkoutRow, ride: RideRow) {
        addWorkout(workout)
        // After the first connection every new ride is sent without asking.
        addRide(if (syncState() == null) ride else ride.copy(upload = RideRow.YES))
    }

    /** Saves everything or nothing (RIDE-7). */
    @Transaction
    suspend fun save(rideId: String, engineState: String, sample: SampleRow?, events: List<EventRow>) {
        check(setEngineState(rideId, engineState) == 1) { "The ride is not active" }
        if (sample != null) addSample(sample)
        addEvents(events)
    }

    /** Ends the ride and queues it for the server in one step. Does nothing if it has already ended. */
    @Transaction
    suspend fun finishAndQueue(rideId: String, status: String, endedAt: String, reason: String?) {
        if (finish(rideId, status, endedAt, reason) == 1) queueWhole(rideId)
    }

    /** Takes only the answers from [change]. Does nothing if they stay the same or the ride is not finished. */
    @Transaction
    suspend fun correctAndQueue(rideId: String, now: String, change: (RideRow) -> RideRow) {
        val before = ride(rideId)?.takeIf { it.status != RideRow.ACTIVE } ?: return
        val wanted = change(before)
        if (Outbox.answers(wanted) == Outbox.answers(before)) return
        keepEarlier(EarlierVersionRow(recordId = rideId, fieldsJson = JsonObject(Outbox.answers(before)).toString(), replacedAt = now))
        setAnswers(wanted)
        if (before.upload == RideRow.YES) queue(OutboxRow(recordId = rideId, bodyJson = Outbox.edit(before, wanted)))
    }

    /** Changes the answers of a finished ride, and nothing else about it. */
    suspend fun setAnswers(ride: RideRow) = setAnswers(
        rideId = ride.id,
        rpe = ride.rpe,
        avgHr = ride.avgHr,
        maxHr = ride.maxHr,
        notes = ride.notes,
        endReason = ride.endReason,
        rpeReason = ride.rpeReason,
        rpeConfirmed = ride.rpeConfirmed,
        carbsG = ride.carbsG,
        fluidsMl = ride.fluidsMl,
        sodiumMg = ride.sodiumMg,
        fuelNotes = ride.fuelNotes,
        deleted = ride.deleted,
        reasonNeeded = ride.reasonNeeded,
    )

    @Query(
        "UPDATE ride SET rpe = :rpe, avg_hr = :avgHr, max_hr = :maxHr, notes = :notes, end_reason = :endReason, " +
            "rpe_reason = :rpeReason, rpe_confirmed = :rpeConfirmed, carbs_g = :carbsG, fluids_ml = :fluidsMl, " +
            "sodium_mg = :sodiumMg, fuel_notes = :fuelNotes, deleted = :deleted, reason_needed = :reasonNeeded " +
            "WHERE id = :rideId AND status != 'active'",
    )
    suspend fun setAnswers(
        rideId: String,
        rpe: Int?,
        avgHr: Int?,
        maxHr: Int?,
        notes: String?,
        endReason: String?,
        rpeReason: String?,
        rpeConfirmed: Boolean?,
        carbsG: Int?,
        fluidsMl: Int?,
        sodiumMg: Int?,
        fuelNotes: String?,
        deleted: Boolean,
        reasonNeeded: Boolean?,
    )

    @Insert
    suspend fun keepEarlier(version: EarlierVersionRow)

    @Query("SELECT * FROM earlier_version WHERE record_id = :recordId ORDER BY seq")
    suspend fun earlierVersions(recordId: String): List<EarlierVersionRow>

    /** Queues the ride as it is now, if it may be sent. */
    @Transaction
    suspend fun queueWhole(rideId: String) {
        val found = rideNow(rideId) ?: return
        if (found.ride.upload != RideRow.YES || found.ride.status == RideRow.ACTIVE) return
        val count = found.ride.sampleCount ?: sampleCount(rideId)
        queue(OutboxRow(recordId = rideId, bodyJson = Outbox.put(found, events(rideId), count)))
    }

    /** Returns 0 if the ride has already ended, and then changes nothing. */
    @Query(
        "UPDATE ride SET status = :status, ended_at = :endedAt, end_reason = :reason " +
            "WHERE id = :rideId AND status = 'active'",
    )
    suspend fun finish(rideId: String, status: String, endedAt: String, reason: String?): Int

    /** Finished rides that were not deleted, newest first. */
    @Query("$RIDE_WITH_WORKOUT WHERE ride.status != 'active' AND ride.deleted = 0 ORDER BY ride.started_at DESC")
    fun finishedRides(): Flow<List<RideWithWorkout>>

    @Query("$RIDE_WITH_WORKOUT WHERE ride.id = :rideId")
    fun rideWithWorkout(rideId: String): Flow<RideWithWorkout?>

    @Query("SELECT * FROM ride WHERE status = 'active' ORDER BY started_at LIMIT 1")
    fun activeRide(): Flow<RideRow?>

    @Query("SELECT * FROM ride WHERE id = :rideId")
    suspend fun ride(rideId: String): RideRow?

    @Query("SELECT * FROM workout_def WHERE id = :id AND version = :version")
    suspend fun workout(id: String, version: Int): WorkoutRow?

    @Query("SELECT * FROM ride_sample WHERE ride_id = :rideId ORDER BY seq DESC LIMIT 1")
    suspend fun lastSample(rideId: String): SampleRow?

    @Query("SELECT * FROM ride_sample WHERE ride_id = :rideId ORDER BY seq")
    suspend fun samples(rideId: String): List<SampleRow>

    @Query("SELECT * FROM ride_sample WHERE ride_id = :rideId AND seq > :seq ORDER BY seq")
    suspend fun samplesAfter(rideId: String, seq: Long): List<SampleRow>

    @Query("SELECT * FROM ride_event WHERE ride_id = :rideId ORDER BY t_ms, id")
    suspend fun events(rideId: String): List<EventRow>

    @Query("SELECT count(*) FROM ride_sample WHERE ride_id = :rideId")
    suspend fun sampleCount(rideId: String): Int

    @Query("SELECT * FROM ride_metric WHERE formula = ${RideMetricRow.FORMULA}")
    fun metrics(): Flow<List<RideMetricRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setMetric(metric: RideMetricRow)

    @Query("SELECT * FROM ride_world WHERE ride_id = :rideId")
    suspend fun world(rideId: String): RideWorldRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveWorld(world: RideWorldRow)

    /** Null until the first login. */
    @Query("SELECT * FROM sync_state")
    suspend fun syncState(): SyncStateRow?

    // Used only by the transactions above.

    @Query("$RIDE_WITH_WORKOUT WHERE ride.id = :rideId")
    suspend fun rideNow(rideId: String): RideWithWorkout?

    @Insert
    suspend fun queue(entry: OutboxRow)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addWorkout(workout: WorkoutRow)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addRide(ride: RideRow)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addSample(sample: SampleRow)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addEvents(events: List<EventRow>)

    @Query("UPDATE ride SET engine_state = :engineState WHERE id = :rideId AND status = 'active'")
    suspend fun setEngineState(rideId: String, engineState: String): Int
}

internal const val RIDE_WITH_WORKOUT =
    "SELECT ride.*, COALESCE(ride.workout_json, workout_def.json) AS shown_workout_json, " +
        "COALESCE(ride.workout_ms, (SELECT workout_ms FROM ride_sample WHERE ride_id = ride.id " +
        "ORDER BY seq DESC LIMIT 1)) AS shown_workout_ms " +
        "FROM ride JOIN workout_def ON workout_def.id = ride.workout_id AND workout_def.version = ride.workout_version"
