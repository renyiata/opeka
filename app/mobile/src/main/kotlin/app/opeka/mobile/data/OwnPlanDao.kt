package app.opeka.mobile.data

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import app.opeka.core.planning.PartKey
import app.opeka.core.planning.RecordChange
import app.opeka.core.planning.Shown
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Everything that planning reads. Equal ones give the same plan. */
data class OwnRecords(val logs: List<LogRow>, val rides: List<RideWithWorkout>, val intensities: List<EventRow>, val parts: List<OwnPartRow>)

/** One second of a ride. This is not a table. */
data class PowerSecond(val power: Int?, val state: String)

/** The plan and the reviews of a device that never connected to a server (SYS-24). */
@Dao
interface OwnPlanDao : SyncDao {
    /** Null once there is a server, whose plan and reviews then count. */
    @Transaction
    suspend fun ownRecords(): OwnRecords? =
        if (syncState() != null) null else OwnRecords(allLogRecords(), finishedRidesNow(), intensities(), ownParts())

    /**
     * Saves the decisions and their changes to the user's records in one step. False if anything changed since [before]
     * was read, for example by a new log. Then nothing is saved.
     */
    @Transaction
    suspend fun saveOwn(before: OwnRecords, parts: Map<PartKey, String?>, changes: List<RecordChange>, shown: Shown): Boolean {
        if (ownRecords() != before) return false
        parts.forEach { (key, json) -> if (json == null) removeOwnPart(key.kind, key.id) else setOwnPart(OwnPartRow(key.kind, key.id, json)) }
        changes.forEach { save(it) }
        // Without a tag, so the plan of a later server replaces it.
        val plan = shown.plan?.let { PlanRow(tag = "", json = it) }
        if (plan != null && plan != plan()) savePlan(plan)
        setOwnShown(OwnShownRow(estimateJson = shown.estimate, reviewsJson = shown.reviews, monthsJson = shown.months, equipmentJson = shown.wear, newRulesJson = shown.newRules))
        return true
    }

    /** Saved like the user's own changes: with their history, and queued for a server that may be connected later. */
    private suspend fun save(change: RecordChange) {
        val current = logRecord(change.id) ?: return addAndQueue(LogRow.of(change.id, change.type, change.fields, null))
        val after = JsonObject(Json.parseToJsonElement(current.fieldsJson).jsonObject + change.fields)
        val record = checkNotNull(RecordType.of(change.type)).read(after)
        if (record is Equipment && record.deleted) {
            discard(change.id, RecordType.EQUIPMENT.read(Json.parseToJsonElement(current.fieldsJson)) as Equipment)
        } else {
            correctAndQueue(change.id, RecordType.write(record))
        }
    }

    @Query("SELECT * FROM own_shown")
    fun watchOwn(): Flow<OwnShownRow?>

    @Query("SELECT power_w AS power, state FROM ride_sample WHERE ride_id = :rideId ORDER BY seq")
    suspend fun powerOf(rideId: String): List<PowerSecond>

    // Used only by the transactions above.

    @Query("$RIDE_WITH_WORKOUT WHERE ride.status != 'active' AND ride.deleted = 0 ORDER BY ride.id")
    suspend fun finishedRidesNow(): List<RideWithWorkout>

    @Query("SELECT * FROM ride_event WHERE type = 'intensity' ORDER BY ride_id, t_ms, id")
    suspend fun intensities(): List<EventRow>

    @Query("SELECT * FROM own_part ORDER BY kind, id")
    suspend fun ownParts(): List<OwnPartRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setOwnPart(part: OwnPartRow)

    @Query("DELETE FROM own_part WHERE kind = :kind AND id = :id")
    suspend fun removeOwnPart(kind: String, id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setOwnShown(shown: OwnShownRow)
}
