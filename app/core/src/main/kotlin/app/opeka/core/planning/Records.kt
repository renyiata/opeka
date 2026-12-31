package app.opeka.core.planning

import app.opeka.core.strength.WorkoutExercise
import java.time.LocalDate
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Everything here is kept or sent with names_like_this. */
@OptIn(ExperimentalSerializationApi::class)
internal val WIRE = Json(Library.JSON) {
    ignoreUnknownKeys = true
    allowStructuredMapKeys = true
}

/** What the user entered, with the names of the server's records.py. Only what planning and the reviews need. */
sealed interface Entry {
    val id: String
    val deleted: Boolean
}

@Serializable
data class WorkoutEntry(
    override val id: String,
    val sport: String,
    val localDate: String? = null,
    val startedAt: String? = null,
    val status: String,
    val endReason: String? = null,
    val rpe: Int? = null,
    val rpeReason: String? = null,
    val rpeConfirmed: Boolean? = null,
    val avgHr: Int? = null,
    val notes: String? = null,
    val durationS: Long? = null,
    /** The planned time, which nobody corrected (LOG-2). It is no pace. */
    val durationEstimated: Boolean? = null,
    val distanceM: Double? = null,
    val water: String? = null,
    val shoeId: String? = null,
    val setsJson: String? = null,
    val carbsG: Int? = null,
    val fluidsMl: Int? = null,
    val sodiumMg: Int? = null,
    val planId: String? = null,
    val planJson: String? = null,
    val workoutJson: String? = null,
    val ftpUsed: Int? = null,
    val workoutMs: Long? = null,
    override val deleted: Boolean = false,
    /** The last intensity of the ride, in %. Null if it never changed. */
    val lastIntensity: Double? = null,
) : Entry {
    val day: LocalDate by lazy { LocalDate.parse(localDate) }
    val seconds: Double get() = workoutMs?.let { it / 1000.0 } ?: (durationS ?: 0).toDouble()
    val plain get() = plainSport(sport)

    /** A ride by feel or a first test, so [ftpUsed] is only the reference of its percentages (P55). */
    val isWithoutFtp get() = "\"reference_watts\"" in workoutJson.orEmpty()

    /** The ride ended below its planned intensity. A ride by feel has none. */
    val wasLowered get() = !isWithoutFtp && lastIntensity != null && lastIntensity < 100

    /** Seconds per mile. */
    val pace: Double? get() = distanceM?.takeIf { it > 0 && seconds > 0 && durationEstimated != true }?.let { seconds / (it / METERS_PER_MILE) }

    /** What was planned, as it was then. */
    val copy: JsonObject by lazy { jsonObjectOf(planJson) }

    /** The same, or the template of a workout the user added. */
    val content: JsonObject by lazy { jsonObjectOf(copy.text("template_json")).ifEmpty { copy }.let(::JsonObject) }

    val steps: JsonObject by lazy { jsonObjectOf(workoutJson) }
    val exercises: List<WorkoutExercise> by lazy { setsJson?.let { Json.decodeFromString<List<WorkoutExercise>>(it) }.orEmpty() }
}

@Serializable
data class CustomEntry(override val id: String, val replacesId: String? = null, override val deleted: Boolean = false) : Entry

@Serializable
data class HealthEntry(
    override val id: String,
    val kind: String,
    val startDate: String,
    val endDate: String? = null,
    val location: String? = null,
    val side: String? = null,
    val severity: Int? = null,
    val notes: String? = null,
    val fever: Boolean? = null,
    val clearedOn: String? = null,
    override val deleted: Boolean = false,
) : Entry

@Serializable
data class CheckEntry(override val id: String, val injuryId: String, val localDate: String, val severity: Int, override val deleted: Boolean = false) : Entry

@Serializable
data class ExerciseEntry(
    override val id: String,
    val name: String,
    val kind: String,
    val sets: Int,
    val reps: Int? = null,
    val holdS: Int? = null,
    val weight: Double? = null,
    val weightUnit: String? = null,
    val step: Double? = null,
    val upperAPosition: Int? = null,
    val upperBPosition: Int? = null,
    val lowerPosition: Int? = null,
    override val deleted: Boolean = false,
) : Entry {
    /** What a change changes: the weight, the seconds of a hold, or the reps. */
    val amount: Double? get() = when (kind) {
        "weight" -> weight
        "timed" -> holdS?.toDouble()
        else -> reps?.toDouble()
    }

    val amountField get() = when (kind) {
        "weight" -> "weight"
        "timed" -> "hold_s"
        else -> "reps"
    }
}

@Serializable
data class WeightEntry(override val id: String, val localDate: String, val weight: Double, val weightUnit: String, override val deleted: Boolean = false) : Entry {
    val kilograms get() = kilograms(weight, weightUnit)
}

/** Sleep score or Training Readiness. */
@Serializable
data class ScoreEntry(override val id: String, val localDate: String, val score: Double, override val deleted: Boolean = false) : Entry

@Serializable
data class ChangeEntry(override val id: String, val localDate: String? = null, val removed: Boolean = false, override val deleted: Boolean = false) : Entry

@Serializable
data class StatEntry(
    override val id: String,
    val name: String,
    val localDate: String,
    val value: Double? = null,
    val weightUnit: String? = null,
    val text: String? = null,
    override val deleted: Boolean = false,
) : Entry {
    val day: LocalDate get() = LocalDate.parse(localDate)
}

@Serializable
data class PhaseEntry(
    override val id: String,
    val kind: String,
    val startDate: String,
    val endDate: String,
    val weeklyChange: Double? = null,
    val weightUnit: String? = null,
    override val deleted: Boolean = false,
) : Entry

@Serializable
data class RaceEntry(
    override val id: String,
    val name: String,
    val localDate: String,
    val priority: String,
    val swimM: Double? = null,
    val bikeM: Double? = null,
    val runM: Double? = null,
    val climbM: Double? = null,
    val swimS: Int? = null,
    @SerialName("t1_s") val t1S: Int? = null,
    val bikeS: Int? = null,
    @SerialName("t2_s") val t2S: Int? = null,
    val runS: Int? = null,
    /** The user didn't start, so there is nothing to recover from (CAL-17). */
    val notStarted: Boolean? = null,
    override val deleted: Boolean = false,
) : Entry {
    val day: LocalDate get() = LocalDate.parse(localDate)

    fun timeOf(sport: String) = when (sport) {
        "swim" -> swimS
        "bike" -> bikeS
        else -> runS
    }
}

@Serializable
data class PartEntry(
    override val id: String,
    val kind: String,
    val name: String = "",
    val lifespanM: Double? = null,
    val startM: Double = 0.0,
    val startDate: String? = null,
    val brakeType: String? = null,
    val checkedM: Double? = null,
    override val deleted: Boolean = false,
) : Entry

/** What the samples of one ride say about its power. */
class RidePower(
    /** While riding, not in pauses. Null without power. */
    val average: Double?,
    /** Seconds at each power above 0. */
    val seconds: Map<Int, Int>,
) {
    companion object {
        /** [samples]: the power and state of each second. */
        fun of(samples: List<Pair<Int?, String>>) = RidePower(
            samples.mapNotNull { (power, state) -> power?.takeIf { state == "riding" }?.toDouble() }.averageOrNull(),
            samples.mapNotNull { it.first?.takeIf { power -> power > 0 } }.groupingBy { it }.eachCount(),
        )
    }
}

/** A change that a review made to a record: only the fields that differ, or all of a new one. */
data class RecordChange(val id: String, val type: String, val fields: JsonObject, val isNew: Boolean)

/** All records of the user. A review can change exercises, user stats, weight phases and equipment. */
class Records(private val power: (rideId: String) -> RidePower?) {
    private val fields = LinkedHashMap<String, JsonObject>()
    private val types = HashMap<String, String>()
    private val entries = LinkedHashMap<String, Entry>()
    private val powers = HashMap<String, RidePower?>()
    val changes = mutableListOf<RecordChange>()

    /** Newest state of one record. [lastIntensity] is only for a ride. */
    fun put(type: String, id: String, all: JsonObject, lastIntensity: Double? = null) {
        val known = if (lastIntensity == null) all else JsonObject(all + ("last_intensity" to JsonPrimitive(lastIntensity)))
        fields[id] = known
        types[id] = type
        entries[id] = read(type, JsonObject(known + ("id" to JsonPrimitive(id)))) ?: return
    }

    fun edit(id: String, changed: JsonObject) = put(types.getValue(id), id, JsonObject(fields.getValue(id) + changed))

    /** Saves a change that a review made. */
    internal fun save(type: String, id: String, changed: JsonObject) {
        val isNew = id !in fields
        if (isNew) put(type, id, changed) else edit(id, changed)
        changes += RecordChange(id, type, changed, isNew)
    }

    fun power(rideId: String) = powers.getOrPut(rideId) { power.invoke(rideId) }

    private inline fun <reified T : Entry> all(type: String? = null): List<T> =
        entries.values.mapNotNull { one -> (one as? T)?.takeIf { !it.deleted && (type == null || types[it.id] == type) } }

    val workouts get() = all<WorkoutEntry>()
    val customs get() = all<CustomEntry>()
    val health get() = all<HealthEntry>()
    val checks get() = all<CheckEntry>()
    val exercises get() = all<ExerciseEntry>()
    val weights get() = all<WeightEntry>()
    val readiness get() = all<ScoreEntry>(READINESS)
    val sleep get() = all<ScoreEntry>(SLEEP)
    val planChanges get() = all<ChangeEntry>()
    val stats get() = all<StatEntry>()
    val phases get() = all<PhaseEntry>()
    val races get() = all<RaceEntry>()
    val parts get() = all<PartEntry>()

    /** Finds deleted records too. */
    internal inline fun <reified T : Entry> find(id: String?): T? = entry(id) as? T

    @PublishedApi
    internal fun entry(id: String?): Entry? = entries[id]

    fun fieldsOf(id: String): JsonObject? = fields[id]

    /** Returns a function that restores the current state if a step fails. */
    internal fun snapshot(): () -> Unit {
        val (oldFields, oldTypes, oldEntries) = Triple(LinkedHashMap(fields), HashMap(types), LinkedHashMap(entries))
        val count = changes.size
        return {
            fields.clear()
            fields.putAll(oldFields)
            types.clear()
            types.putAll(oldTypes)
            entries.clear()
            entries.putAll(oldEntries)
            while (changes.size > count) changes.removeAt(changes.lastIndex)
        }
    }

    // --- What several reviews ask ---

    /** Oldest first, without the day [end]. */
    internal fun logged(first: LocalDate, end: LocalDate): List<WorkoutEntry> =
        workouts.filter { it.localDate != null && it.localDate >= first.toString() && it.localDate < end.toString() }
            .sortedWith(compareBy({ it.localDate }, { it.startedAt.orEmpty() }, { it.id }))

    /** Oldest first, with the later entry of a day (UI-9). */
    internal fun history(name: String, until: LocalDate, without: Set<String> = emptySet()): List<StatEntry> {
        val byDay = LinkedHashMap<String, StatEntry>()
        stats.filter { it.name == name && it.localDate <= until.toString() && it.id !in without }
            .sortedWith(compareBy({ it.localDate }, { it.id })).forEach { byDay[it.localDate] = it }
        return byDay.values.toList()
    }

    /** In kg, by day, without the day [end]. The later one of a day counts. */
    internal fun weightsIn(first: LocalDate, end: LocalDate): Map<LocalDate, Double> =
        weights.filter { it.localDate >= first.toString() && it.localDate < end.toString() }.sortedBy { it.id }
            .associate { LocalDate.parse(it.localDate) to it.kilograms }

    /** The scores by day. The later one of a day counts. */
    internal fun scoresIn(type: String, first: LocalDate, end: LocalDate): Map<LocalDate, Double> =
        all<ScoreEntry>(type).filter { it.localDate >= first.toString() && it.localDate < end.toString() }.sortedBy { it.id }
            .associate { LocalDate.parse(it.localDate) to it.score }

    companion object {
        const val WORKOUT = "completed_workout"
        const val EXERCISE = "exercise"
        const val READINESS = "training_readiness"
        const val SLEEP = "sleep_score"
        const val STAT = "user_stat"
        const val PHASE = "weight_phase"
        const val PART = "equipment"

        /** Null for a type that planning doesn't need. */
        private fun read(type: String, fields: JsonObject): Entry? = when (type) {
            WORKOUT -> WIRE.decodeFromJsonElement<WorkoutEntry>(fields)
            "custom_workout" -> WIRE.decodeFromJsonElement<CustomEntry>(fields)
            "injury_illness" -> WIRE.decodeFromJsonElement<HealthEntry>(fields)
            "injury_check" -> WIRE.decodeFromJsonElement<CheckEntry>(fields)
            EXERCISE -> WIRE.decodeFromJsonElement<ExerciseEntry>(fields)
            "body_weight" -> WIRE.decodeFromJsonElement<WeightEntry>(fields)
            SLEEP, READINESS -> WIRE.decodeFromJsonElement<ScoreEntry>(fields)
            "plan_change" -> WIRE.decodeFromJsonElement<ChangeEntry>(fields)
            STAT -> WIRE.decodeFromJsonElement<StatEntry>(fields)
            PHASE -> WIRE.decodeFromJsonElement<PhaseEntry>(fields)
            "race" -> WIRE.decodeFromJsonElement<RaceEntry>(fields)
            PART -> WIRE.decodeFromJsonElement<PartEntry>(fields)
            else -> null
        }
    }
}

internal const val METERS_PER_MILE = 1609.344
internal const val METERS_PER_YARD = 0.9144
private const val KG_PER_LB = 0.45359237

internal fun kilograms(value: Double, unit: String?) = value * (if (unit == "lb") KG_PER_LB else 1.0)

internal fun plainSport(sport: String) = if (sport == "indoor_bike" || sport == "outdoor_bike") "bike" else sport

/** Empty if it isn't one. */
internal fun jsonObjectOf(text: String?): JsonObject = try {
    Json.parseToJsonElement(text.orEmpty()) as? JsonObject
} catch (_: SerializationException) {
    null
} ?: JsonObject(emptyMap())

internal fun JsonObject.text(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.number(name: String): Double? = (get(name) as? JsonPrimitive)?.takeIf { !it.isString }?.jsonPrimitive?.doubleOrNull

/** Whether the field is there and not false or empty. */
internal fun JsonObject.has(name: String): Boolean = when (val one = get(name)) {
    null, JsonNull -> false
    is JsonPrimitive -> one.content.isNotEmpty() && one.content != "false"
    is JsonObject -> one.isNotEmpty()
    is JsonArray -> one.isNotEmpty()
}
