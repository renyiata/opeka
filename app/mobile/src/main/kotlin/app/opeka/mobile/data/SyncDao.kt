package app.opeka.mobile.data

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** A ride as the server sent it. */
class PulledRide(val row: RideRow, val events: List<EventRow>)

class PulledPage(
    val rides: List<PulledRide>,
    val logs: List<LogRow>,
    val openConflicts: List<ConflictRow>,
    val settledConflicts: List<String>,
    val cursor: Long,
)

/** A conflict with the ride it is about. This is not a table. */
data class ConflictWithRide(
    @ColumnInfo(name = "conflict_id") val id: String,
    val field: String,
    @ColumnInfo(name = "other_json") val otherJson: String,
    @Embedded val ride: RideRow,
    @ColumnInfo(name = "shown_workout_json") val workoutJson: String,
)

/** A conflict with the log record it is about. This is not a table. */
data class ConflictWithRecord(
    @ColumnInfo(name = "conflict_id") val id: String,
    val field: String,
    @ColumnInfo(name = "other_json") val otherJson: String,
    @Embedded val record: LogRow,
)

/** What sync needs besides [RideDao]. Rides, samples and events are never deleted here either. */
@Dao
interface SyncDao : RideDao {
    /** Remembers the first login. From then on, new rides are sent without asking. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun connect(state: SyncStateRow)

    @Query("SELECT * FROM sync_state")
    fun watchState(): Flow<SyncStateRow?>

    /** Without deleted ones, oldest day first. IDs grow with time, so they give the order within a day. */
    @Query("SELECT * FROM log_record WHERE deleted = 0 ORDER BY day, id")
    fun logRecords(): Flow<List<LogRow>>

    @Query("SELECT * FROM log_record WHERE id = :id")
    suspend fun logRecord(id: String): LogRow?

    /** Works before the first login too: the record is sent once there is a server. */
    @Transaction
    suspend fun addAndQueue(record: LogRow) {
        setLogRecord(record)
        queue(OutboxRow(recordId = record.id, bodyJson = Outbox.put(record)))
    }

    /** [fields] is the whole record. Queues only what changed. */
    @Transaction
    suspend fun correctAndQueue(id: String, fields: JsonObject, now: String = Instant.now().toString()) {
        val before = logRecord(id) ?: return
        val after = LogRow.of(id, before.type, fields, before.revisionId)
        if (after == before) return
        keepEarlier(EarlierVersionRow(recordId = id, fieldsJson = before.fieldsJson, replacedAt = now))
        setLogRecord(after)
        queue(OutboxRow(recordId = id, bodyJson = Outbox.edit(before, fields)))
    }

    /** Creates each record, or changes the one that is there. */
    @Transaction
    suspend fun saveAll(work: List<RecordWork>) = work.forEach { (id, record) ->
        val current = logRecord(id)
        if (current == null) {
            if (!record.deleted) addAndQueue(LogRow.of(id, record))
        } else {
            correctAndQueue(id, JsonObject(Json.parseToJsonElement(current.fieldsJson).jsonObject + RecordType.write(record)))
        }
    }

    @Query("SELECT id FROM log_record WHERE deleted = 1")
    suspend fun deletedLogIds(): List<String>

    /** Erases a discarded part (GEAR-6): its name and values are gone here and, once this is sent, on the server. */
    @Transaction
    suspend fun discard(id: String, part: Equipment) {
        val before = logRecord(id) ?: return
        queue(OutboxRow(recordId = id, bodyJson = Outbox.edit(before, RecordType.write(part.copy(deleted = true)))))
        setLogRecord(LogRow.of(id, part.discarded(), before.revisionId))
        forgetEarlier(id)
    }

    @Query("DELETE FROM earlier_version WHERE record_id = :id")
    suspend fun forgetEarlier(id: String)

    /**
     * What to send for a permanent change to an exercise (STR-2). It is not saved here: it comes back with the next
     * pull. Null if nothing changes, for example because an earlier try did arrive.
     */
    suspend fun permanentChange(id: String, exercise: Exercise): String? {
        val before = logRecord(id) ?: return Outbox.put(LogRow.of(id, exercise))
        val after = RecordType.write(exercise)
        return if (LogRow.of(id, before.type, after, before.revisionId) == before) null else Outbox.edit(before, after)
    }

    /** Rides from before the first connection that still need the user's decision. */
    @Query("SELECT count(*) FROM ride WHERE upload = 'ask'")
    fun undecidedRides(): Flow<Int>

    /** The user's answer about the rides from before the first connection. It is final. */
    @Transaction
    suspend fun decideEarlierRides(upload: Boolean) {
        val undecided = undecidedRideIds()
        setUndecided(if (upload) RideRow.YES else RideRow.NEVER)
        if (upload) undecided.forEach { queueWhole(it) }
    }

    /** Every ride on this device, also deleted and unfinished ones. */
    @Query("SELECT id FROM ride ORDER BY started_at")
    suspend fun allRideIds(): List<String>

    /** Rides that the user chose to keep only on this device. */
    @Query("SELECT count(*) FROM ride WHERE upload = 'never'")
    suspend fun declinedRides(): Int

    /**
     * Uploads them after all. Only when the user asks for it, because this device is about to become ride-only
     * (SYS-20).
     */
    @Transaction
    suspend fun uploadDeclined() {
        val declined = declinedRideIds() + undecidedRideIds()
        setUndecided(RideRow.YES)
        setDeclined(RideRow.YES)
        declined.forEach { queueWhole(it) }
    }

    /** Finished rides and log records that still have something to send (SYS-10). */
    @Query(
        "SELECT (SELECT count(*) FROM ride WHERE upload = 'yes' AND status != 'active' AND (" +
            "EXISTS (SELECT 1 FROM outbox WHERE ride_id = ride.id) OR (samples_sent = 0 AND " +
            "EXISTS (SELECT 1 FROM ride_sample WHERE ride_id = ride.id)))) + " +
            "(SELECT count(*) FROM log_record WHERE EXISTS (SELECT 1 FROM outbox WHERE ride_id = log_record.id))",
    )
    fun unsynced(): Flow<Int>

    @Query("SELECT * FROM outbox WHERE seq > :after ORDER BY seq LIMIT :limit")
    suspend fun outbox(after: Long, limit: Int): List<OutboxRow>

    /** Call this only after the server confirmed the entry. */
    @Query("DELETE FROM outbox WHERE seq = :seq")
    suspend fun confirmed(seq: Long)

    @Query("UPDATE outbox SET problem = :reason WHERE seq = :seq")
    suspend fun rejected(seq: Long, reason: String)

    @Query("SELECT count(*) FROM outbox WHERE problem IS NOT NULL")
    suspend fun rejectedCount(): Int

    /** Rides the server has, with samples it may not have. */
    @Query(
        "SELECT id FROM ride WHERE upload = 'yes' AND status != 'active' AND samples_sent = 0 " +
            "AND EXISTS (SELECT 1 FROM ride_sample WHERE ride_id = ride.id) " +
            "AND NOT EXISTS (SELECT 1 FROM outbox WHERE ride_id = ride.id AND problem IS NOT NULL) ORDER BY started_at",
    )
    suspend fun samplesToSend(): List<String>

    @Query("UPDATE ride SET samples_sent = 1 WHERE id = :rideId")
    suspend fun samplesSent(rideId: String)

    /** Rides from the other device whose samples are on the server but not here yet. */
    @Query(
        "SELECT * FROM ride WHERE samples_sha256 IS NOT NULL AND deleted = 0 AND status != 'active' " +
            "AND NOT EXISTS (SELECT 1 FROM ride_sample WHERE ride_id = ride.id) ORDER BY started_at DESC",
    )
    suspend fun samplesToFetch(): List<RideRow>

    @Transaction
    suspend fun saveFetchedSamples(rideId: String, samples: List<SampleRow>) {
        samples.forEach { addSample(it) }
        samplesSent(rideId)
    }

    /** Saves a page and its cursor together, so a stop in between loses or repeats nothing. */
    @Transaction
    suspend fun savePage(page: PulledPage) {
        page.rides.forEach { pulled ->
            val mine = ride(pulled.row.id)
            if (mine == null) {
                addWorkout(WorkoutRow(pulled.row.workoutId, pulled.row.workoutVersion, checkNotNull(pulled.row.workoutJson), "synced"))
                addRide(pulled.row)
                addEvents(pulled.events)
            } else {
                updateAnswers(mine, pulled.row)
            }
        }
        page.logs.forEach { takeOver(it) }
        page.openConflicts.forEach { addConflict(it) }
        page.settledConflicts.forEach { removeConflict(it) }
        setCursor(page.cursor)
    }

    /** Takes over the server's answers, except where a newer one from here is still waiting to be sent. */
    private suspend fun updateAnswers(mine: RideRow, theirs: RideRow) {
        val waiting = waitingFields(mine.id)
        fun <T> newest(field: String, value: (RideRow) -> T) = value(if (field in waiting) mine else theirs)
        setAnswers(
            mine.copy(
                rpe = newest("rpe") { it.rpe },
                avgHr = newest("avg_hr") { it.avgHr },
                maxHr = newest("max_hr") { it.maxHr },
                notes = newest("notes") { it.notes },
                endReason = newest("end_reason") { it.endReason },
                rpeReason = newest("rpe_reason") { it.rpeReason },
                rpeConfirmed = newest("rpe_confirmed") { it.rpeConfirmed },
                carbsG = newest("carbs_g") { it.carbsG },
                fluidsMl = newest("fluids_ml") { it.fluidsMl },
                sodiumMg = newest("sodium_mg") { it.sodiumMg },
                fuelNotes = newest("fuel_notes") { it.fuelNotes },
                deleted = newest("deleted") { it.deleted },
                reasonNeeded = newest("reason_needed") { it.reasonNeeded },
            ),
        )
        setPulled(mine.id, theirs.revisionId, theirs.samplesSha256)
    }

    private suspend fun takeOver(theirs: LogRow) {
        val waiting = waitingFields(theirs.id)
        val mine = logRecord(theirs.id)?.let { Json.parseToJsonElement(it.fieldsJson).jsonObject }.orEmpty()
        val fields = Json.parseToJsonElement(theirs.fieldsJson).jsonObject + mine.filterKeys { it in waiting }
        setLogRecord(LogRow.of(theirs.id, theirs.type, JsonObject(fields), theirs.revisionId))
        if (theirs.type == RecordType.EQUIPMENT.wire && theirs.deleted) forgetEarlier(theirs.id)
    }

    private suspend fun waitingFields(recordId: String) =
        outboxOf(recordId).flatMap { Outbox.changedFields(it.bodyJson) }.toSet()

    /** The user chose another server. The device may have been disconnected before. */
    @Transaction
    suspend fun moveTo(serverId: String) {
        connect(SyncStateRow(serverId = serverId))
        startOver(serverId)
    }

    /**
     * The server was restored, or is a different one, so it may lack anything sent before. Queues every ride
     * and log record again as it is now, which includes all changes that were still waiting.
     */
    @Transaction
    suspend fun startOver(serverId: String) {
        clearOutbox()
        clearConflicts()
        forgetServerSamples()
        setServer(serverId)
        sentRideIds().forEach { queueWhole(it) }
        allLogRecords().forEach { queue(OutboxRow(recordId = it.id, bodyJson = Outbox.put(it))) }
    }

    @Query("UPDATE sync_state SET last_sync_at = :at, problem = :problem")
    suspend fun synced(at: String, problem: String?)

    @Query("UPDATE sync_state SET estimate_json = :json")
    suspend fun saveEstimate(json: String)

    @Query("UPDATE sync_state SET reviews_json = :json")
    suspend fun saveReviews(json: String)

    @Query("UPDATE sync_state SET equipment_json = :json")
    suspend fun saveWear(json: String)

    @Query("UPDATE sync_state SET months_json = :json")
    suspend fun saveMonths(json: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePlan(plan: PlanRow)

    @Query("SELECT * FROM season_plan")
    fun watchPlan(): Flow<PlanRow?>

    @Query("SELECT * FROM season_plan")
    suspend fun plan(): PlanRow?

    @Query("UPDATE sync_state SET problem = :problem")
    suspend fun failed(problem: String)

    @Query(
        "SELECT conflict.id AS conflict_id, conflict.field, conflict.other_json, ride.*, " +
            "COALESCE(ride.workout_json, workout_def.json) AS shown_workout_json FROM conflict " +
            "JOIN ride ON ride.id = conflict.ride_id " +
            "JOIN workout_def ON workout_def.id = ride.workout_id AND workout_def.version = ride.workout_version " +
            "ORDER BY conflict.id",
    )
    fun conflicts(): Flow<List<ConflictWithRide>>

    /** Conflicts about log records. */
    @Query(
        "SELECT conflict.id AS conflict_id, conflict.field, conflict.other_json, log_record.* FROM conflict " +
            "JOIN log_record ON log_record.id = conflict.ride_id ORDER BY conflict.id",
    )
    fun logConflicts(): Flow<List<ConflictWithRecord>>

    // Used only by the transactions above.

    /** Includes deleted records. */
    @Query("SELECT * FROM log_record ORDER BY id")
    suspend fun allLogRecords(): List<LogRow>

    /** The earlier version must be in the history or on the server. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setLogRecord(record: LogRow)

    @Query("SELECT id FROM ride WHERE upload = 'ask' ORDER BY started_at")
    suspend fun undecidedRideIds(): List<String>

    @Query("SELECT id FROM ride WHERE upload = 'never' ORDER BY started_at")
    suspend fun declinedRideIds(): List<String>

    @Query("UPDATE ride SET upload = :upload WHERE upload = 'never'")
    suspend fun setDeclined(upload: String)

    @Query("UPDATE ride SET upload = :upload WHERE upload = 'ask'")
    suspend fun setUndecided(upload: String)

    @Query("SELECT id FROM ride WHERE upload = 'yes' ORDER BY started_at")
    suspend fun sentRideIds(): List<String>

    @Query("SELECT * FROM outbox WHERE ride_id = :rideId")
    suspend fun outboxOf(rideId: String): List<OutboxRow>

    @Query("UPDATE ride SET revision_id = :revisionId, samples_sha256 = :samplesSha256 WHERE id = :rideId AND status != 'active'")
    suspend fun setPulled(rideId: String, revisionId: String?, samplesSha256: String?)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addConflict(conflict: ConflictRow)

    @Query("DELETE FROM conflict WHERE id = :id")
    suspend fun removeConflict(id: String)

    @Query("UPDATE sync_state SET cursor = :cursor")
    suspend fun setCursor(cursor: Long)

    @Query("DELETE FROM outbox")
    suspend fun clearOutbox()

    @Query("DELETE FROM conflict")
    suspend fun clearConflicts()

    @Query("UPDATE ride SET samples_sent = 0, samples_sha256 = NULL")
    suspend fun forgetServerSamples()

    @Query("UPDATE sync_state SET server_id = :serverId, cursor = 0")
    suspend fun setServer(serverId: String)
}
