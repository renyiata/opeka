package app.opeka.mobile.data

import app.opeka.core.uuidV7
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Outbox entries as the server expects them: docs/architecture.md section 4, "What a push contains". */
object Outbox {
    /** The only fields of a recorded ride that can change. */
    fun answers(ride: RideRow): Map<String, JsonElement> = listOfNotNull(
        "rpe" to JsonPrimitive(ride.rpe),
        "avg_hr" to JsonPrimitive(ride.avgHr),
        "max_hr" to JsonPrimitive(ride.maxHr),
        "notes" to JsonPrimitive(ride.notes),
        "end_reason" to JsonPrimitive(ride.endReason),
        "rpe_reason" to JsonPrimitive(ride.rpeReason),
        "rpe_confirmed" to JsonPrimitive(ride.rpeConfirmed),
        "carbs_g" to JsonPrimitive(ride.carbsG),
        "fluids_ml" to JsonPrimitive(ride.fluidsMl),
        "sodium_mg" to JsonPrimitive(ride.sodiumMg),
        "fuel_notes" to JsonPrimitive(ride.fuelNotes),
        "deleted" to JsonPrimitive(ride.deleted),
        // Servers before 0.20 don't know it, and only rides from a ride-only device have it.
        ride.reasonNeeded?.let { "reason_needed" to JsonPrimitive(it) },
    ).toMap()

    /** The whole ride: new, or sent again after a restore. */
    fun put(found: RideWithWorkout, events: List<EventRow>, sampleCount: Int): String {
        val ride = found.ride
        return entry(RecordType.WORKOUT.wire, ride.id, ride.revisionId, "put", whole(found, sampleCount), events)
    }

    /** The ride as the server knows it. */
    fun whole(found: RideWithWorkout, sampleCount: Int?): JsonObject {
        val ride = found.ride
        return buildJsonObject {
            put("source", "recorded")
            put("sport", "indoor_bike")
            put("started_at", ride.startedAt)
            put("ended_at", ride.endedAt)
            put("status", ride.status)
            answers(ride).forEach { (name, value) -> put(name, value) }
            put("local_date", ride.localDate)
            put("plan_id", ride.planId)
            put("plan_json", ride.planJson)
            put("workout_id", ride.workoutId)
            put("workout_version", ride.workoutVersion)
            put("workout_json", found.workoutJson)
            put("ftp_used", ride.ftpUsed)
            put("workout_ms", found.workoutMs)
            put("sample_count", sampleCount)
        }
    }

    /** What a ride-only device sends: what was recorded, RPE and heart rates (SYS-18). */
    fun rideOnly(found: RideWithWorkout, events: List<EventRow>, sampleCount: Int, unusualRpe: Boolean): JsonObject = buildJsonObject {
        val ride = found.ride
        put("started_at", ride.startedAt)
        put("ended_at", ride.endedAt)
        put("local_date", ride.localDate)
        put("status", ride.status)
        put("plan_id", ride.planId)
        put("workout_id", ride.workoutId)
        put("workout_version", ride.workoutVersion)
        put("workout_json", found.workoutJson)
        put("ftp_used", ride.ftpUsed)
        put("workout_ms", found.workoutMs)
        put("sample_count", sampleCount)
        put("rpe", ride.rpe)
        put("avg_hr", ride.avgHr)
        put("max_hr", ride.maxHr)
        put("unusual_rpe", unusualRpe)
        addEvents(events)
    }

    /** Only what changed. */
    fun edit(before: RideRow, after: RideRow): String {
        val fields = changed(answers(before), answers(after))
        return entry(RecordType.WORKOUT.wire, before.id, before.revisionId, "edit", fields)
    }

    fun put(record: LogRow): String =
        entry(record.type, record.id, record.revisionId, "put", Json.parseToJsonElement(record.fieldsJson).jsonObject)

    fun edit(before: LogRow, after: JsonObject): String {
        val fields = changed(Json.parseToJsonElement(before.fieldsJson).jsonObject, after)
        return entry(before.type, before.id, before.revisionId, "edit", fields)
    }

    private fun changed(before: Map<String, JsonElement>, after: Map<String, JsonElement>) =
        JsonObject(after.filter { (name, value) -> before[name] != value })

    /** The fields this entry will change on the server. Until then a pull must not replace them here. */
    fun changedFields(bodyJson: String): Set<String> =
        Json.parseToJsonElement(bodyJson).jsonObject.getValue("fields").jsonObject.keys

    private fun entry(
        type: String,
        recordId: String,
        revisionId: String?,
        action: String,
        fields: JsonObject,
        events: List<EventRow> = emptyList(),
    ) =
        buildJsonObject {
            put("mutation_id", uuidV7().toString())
            put("type", type)
            put("record_id", recordId)
            put("action", action)
            put("base_revision", revisionId?.let(::JsonPrimitive) ?: JsonNull)
            put("fields", fields)
            addEvents(events)
        }.toString()

    private fun JsonObjectBuilder.addEvents(events: List<EventRow>) {
        putJsonArray("events") {
            events.forEach {
                addJsonObject {
                    put("id", it.id)
                    put("t_ms", it.tMs)
                    put("type", it.type)
                    put("data_json", it.dataJson)
                }
            }
        }
    }
}
