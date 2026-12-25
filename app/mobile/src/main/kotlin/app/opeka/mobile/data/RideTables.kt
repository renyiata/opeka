package app.opeka.mobile.data

import androidx.room3.ColumnInfo
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.json.JsonObject

/** The tables in docs/architecture.md section 3. Null means missing, never zero. */
@Entity(tableName = "workout_def", primaryKeys = ["id", "version"])
data class WorkoutRow(
    val id: String,
    val version: Int,
    val json: String,
    val source: String,
)

@Entity(
    tableName = "ride",
    foreignKeys = [
        ForeignKey(
            entity = WorkoutRow::class,
            parentColumns = ["id", "version"],
            childColumns = ["workout_id", "workout_version"],
        ),
    ],
    indices = [Index("workout_id", "workout_version"), Index("status")],
)
data class RideRow(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "workout_id") val workoutId: String,
    @ColumnInfo(name = "workout_version") val workoutVersion: Int,
    @ColumnInfo(name = "ftp_used") val ftpUsed: Int,
    /** UTC, ISO 8601. */
    @ColumnInfo(name = "started_at") val startedAt: String,
    @ColumnInfo(name = "ended_at") val endedAt: String? = null,
    val status: String,
    @ColumnInfo(name = "end_reason") val endReason: String? = null,
    val rpe: Int? = null,
    @ColumnInfo(name = "avg_hr") val avgHr: Int? = null,
    val notes: String? = null,
    /** What is needed to resume the ride. */
    @ColumnInfo(name = "engine_state") val engineState: String,
    /** Whether it goes to the server. Rides from before the first connection start as [ASK]. */
    @ColumnInfo(defaultValue = ASK) val upload: String = ASK,
    /** The newest version pulled from the server, or null if there is none. */
    @ColumnInfo(name = "revision_id") val revisionId: String? = null,
    @ColumnInfo(name = "samples_sent", defaultValue = "0") val samplesSent: Boolean = false,
    /** The checksum of the samples the server holds. */
    @ColumnInfo(name = "samples_sha256") val samplesSha256: String? = null,
    // Only for a ride from another device, which may arrive before its samples.
    @ColumnInfo(name = "workout_json") val workoutJson: String? = null,
    @ColumnInfo(name = "workout_ms") val workoutMs: Long? = null,
    @ColumnInfo(name = "sample_count") val sampleCount: Int? = null,
    /** The day it was started, where I was. Null for rides from before database version 3. */
    @ColumnInfo(name = "local_date") val localDate: String? = null,
    @ColumnInfo(name = "rpe_reason") val rpeReason: String? = null,
    @ColumnInfo(name = "rpe_confirmed") val rpeConfirmed: Boolean? = null,
    @ColumnInfo(name = "carbs_g") val carbsG: Int? = null,
    @ColumnInfo(name = "fluids_ml") val fluidsMl: Int? = null,
    @ColumnInfo(name = "sodium_mg") val sodiumMg: Int? = null,
    @ColumnInfo(name = "fuel_notes") val fuelNotes: String? = null,
    /** I deleted it (LOG-9). It is no longer shown or counted, but its data stays. */
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
    /** The planned or custom workout it was ridden for, and a copy of that (SYS-5). */
    @ColumnInfo(name = "plan_id") val planId: String? = null,
    @ColumnInfo(name = "plan_json") val planJson: String? = null,
    @ColumnInfo(name = "max_hr") val maxHr: Int? = null,
    /** Ridden on the ride-only tablet, which doesn't ask why it was cut short or felt unusual (SYS-21). */
    @ColumnInfo(name = "reason_needed") val reasonNeeded: Boolean? = null,
) {
    companion object {
        const val ASK = "ask"
        const val YES = "yes"

        /** I declined, and that is final: such a ride is never offered or sent. */
        const val NEVER = "never"

        const val ACTIVE = "active"
        const val COMPLETED = "completed"
        const val PARTIAL = "partial"
    }
}

@Entity(
    tableName = "ride_sample",
    primaryKeys = ["ride_id", "seq"],
    foreignKeys = [ForeignKey(entity = RideRow::class, parentColumns = ["id"], childColumns = ["ride_id"])],
)
data class SampleRow(
    @ColumnInfo(name = "ride_id") val rideId: String,
    val seq: Long,
    @ColumnInfo(name = "t_ms") val tMs: Long,
    @ColumnInfo(name = "workout_ms") val workoutMs: Long,
    @ColumnInfo(name = "target_w") val targetW: Int?,
    @ColumnInfo(name = "power_w") val powerW: Int?,
    @ColumnInfo(name = "cadence_rpm") val cadenceRpm: Double?,
    @ColumnInfo(name = "speed_mps") val speedMps: Double?,
    val state: String,
)

@Entity(
    tableName = "ride_event",
    foreignKeys = [ForeignKey(entity = RideRow::class, parentColumns = ["id"], childColumns = ["ride_id"])],
    indices = [Index("ride_id")],
)
data class EventRow(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "ride_id") val rideId: String,
    @ColumnInfo(name = "t_ms") val tMs: Long,
    val type: String,
    @ColumnInfo(name = "data_json") val dataJson: String,
)

/**
 * What is calculated from a ride's samples, so that the samples aren't read again at every start. Only a copy: it can
 * always be calculated again and is never sent.
 */
@Entity(
    tableName = "ride_metric",
    foreignKeys = [ForeignKey(entity = RideRow::class, parentColumns = ["id"], childColumns = ["ride_id"])],
)
data class RideMetricRow(
    @PrimaryKey @ColumnInfo(name = "ride_id") val rideId: String,
    /** The [FORMULA] it was calculated with. */
    val formula: Int,
    /** Everything is null for a ride without enough power readings. */
    val stress: Double?,
    @ColumnInfo(name = "normalized_w") val normalizedW: Double?,
    /** The best average power over 1, 5 and 20 minutes (LOAD-5). */
    @ColumnInfo(name = "best_1_w") val best1W: Double?,
    @ColumnInfo(name = "best_5_w") val best5W: Double?,
    @ColumnInfo(name = "best_20_w") val best20W: Double?,
) {
    companion object {
        /** Raise it when a formula changes. Then everything is calculated again. */
        const val FORMULA = 1
    }
}

/** The world of the 3D view, so Resume shows the same one (VIEW-13). It stays on this device. */
@Entity(tableName = "ride_world")
data class RideWorldRow(
    @PrimaryKey @ColumnInfo(name = "ride_id") val rideId: String,
    val theme: String,
    val time: String,
    val weather: String,
    val seed: Int,
    /** Of the RouteGenerator that made its road. */
    @ColumnInfo(name = "generator_version") val generatorVersion: Int,
)

/** A [LogRecord]. Its fields are kept as the server knows them, so all types share one way to sync. */
@Entity(tableName = "log_record", indices = [Index("day")])
data class LogRow(
    @PrimaryKey val id: String,
    /** A [RecordType.wire]. */
    val type: String,
    val day: String,
    val deleted: Boolean,
    @ColumnInfo(name = "fields_json") val fieldsJson: String,
    /** The newest version pulled from the server, or null if there is none. */
    @ColumnInfo(name = "revision_id") val revisionId: String? = null,
) {
    companion object {
        fun of(id: String, record: LogRecord, revisionId: String? = null) =
            LogRow(id, record.type.wire, record.day, record.deleted, RecordType.write(record).toString(), revisionId)

        fun of(id: String, type: String, fields: JsonObject, revisionId: String?) =
            of(id, checkNotNull(RecordType.of(type)).read(fields), revisionId)
    }
}

/** What a record or a ride's answers were before I corrected them on this device (LOG-3). Removed only for discarded equipment (GEAR-6). */
@Entity(tableName = "earlier_version", indices = [Index("record_id")])
data class EarlierVersionRow(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    @ColumnInfo(name = "record_id") val recordId: String,
    @ColumnInfo(name = "fields_json") val fieldsJson: String,
    /** UTC, ISO 8601. */
    @ColumnInfo(name = "replaced_at") val replacedAt: String,
)

/** A change that the server has not confirmed yet, exactly as it is sent each time (SYS-4). */
@Entity(tableName = "outbox", indices = [Index("ride_id")])
data class OutboxRow(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    /** A ride or a [LogRow]. The column has its name from when there were only rides. */
    @ColumnInfo(name = "ride_id") val recordId: String,
    @ColumnInfo(name = "body_json") val bodyJson: String,
    /** Why the server rejected it. It is kept and sent again. */
    val problem: String? = null,
)

/** One row, made by the first login and never removed. */
@Entity(tableName = "sync_state")
data class SyncStateRow(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "server_id") val serverId: String,
    val cursor: Long = 0,
    @ColumnInfo(name = "last_sync_at") val lastSyncAt: String? = null,
    /** Why the last try failed: a [SyncProblem] name. */
    val problem: String? = null,
    /** The newest [RaceEstimate] from the server, as it came. */
    @ColumnInfo(name = "estimate_json") val estimateJson: String? = null,
    /** Every weekly [Review] from the server, as they came. */
    @ColumnInfo(name = "reviews_json") val reviewsJson: String? = null,
    /** Every [MonthReview] from the server, as they came. */
    @ColumnInfo(name = "months_json") val monthsJson: String? = null,
    /** The [Wear] of my equipment from the server, as it came. */
    @ColumnInfo(name = "equipment_json") val equipmentJson: String? = null,
)

/** The newest [SeasonPlan], as it came. One row. The server has every version. */
@Entity(tableName = "season_plan")
data class PlanRow(
    @PrimaryKey val id: Int = 1,
    /** What the server calls this content, so it is sent only when it changed. */
    val tag: String,
    val json: String,
)

/** A conflict I still have to settle (SYS-6). No foreign key: it may arrive before its record. */
@Entity(tableName = "conflict")
data class ConflictRow(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "ride_id") val recordId: String,
    val field: String,
    /** The value that was not applied, as JSON. */
    @ColumnInfo(name = "other_json") val otherJson: String,
)

/** A ride with the workout it followed and how far the workout clock got. Not a table. */
data class RideWithWorkout(
    @Embedded val ride: RideRow,
    @ColumnInfo(name = "shown_workout_json") val workoutJson: String,
    /** Null if the ride has no samples. */
    @ColumnInfo(name = "shown_workout_ms") val workoutMs: Long?,
)

/**
 * SYS-24: a part of what this device decided for my plan and my reviews while it has no server, as
 * [app.opeka.core.planning.SavedState] writes it. Not a record of mine: those are in [LogRow].
 */
@Entity(tableName = "own_part", primaryKeys = ["kind", "id"])
data class OwnPartRow(val kind: String, val id: String, val json: String)

/** SYS-24: what the app shows of it. Like the columns of [SyncStateRow], which count as soon as there is a server. */
@Entity(tableName = "own_shown")
data class OwnShownRow(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "estimate_json") val estimateJson: String,
    @ColumnInfo(name = "reviews_json") val reviewsJson: String,
    @ColumnInfo(name = "months_json") val monthsJson: String,
    @ColumnInfo(name = "equipment_json") val equipmentJson: String,
    /** LIB-7: what the rules of a new version of the app would change. Null if nothing waits for my yes. */
    @ColumnInfo(name = "new_rules_json") val newRulesJson: String? = null,
)
