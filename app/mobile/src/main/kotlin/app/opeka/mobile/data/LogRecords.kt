package app.opeka.mobile.data

import app.opeka.core.load.StrengthSets
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.WeightUnit
import app.opeka.core.strength.WorkoutExercise
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * What the user enters by hand, as the server stores it: server/src/opeka/records.py. Null means not answered. Rides
 * from the trainer are not here: they are [RideRow]s.
 */
sealed interface LogRecord {
    val type: RecordType

    /** The day it belongs to, as an ISO date. For travel and a weight phase, the first day. Blank for an exercise and some equipment, which have none. */
    val day: String
    val deleted: Boolean
}

enum class RecordType(val wire: String, private val serializer: KSerializer<out LogRecord>) {
    WORKOUT("completed_workout", LoggedWorkout.serializer()),
    CUSTOM("custom_workout", CustomWorkout.serializer()),
    INJURY("injury_illness", InjuryIllness.serializer()),
    INJURY_CHECK("injury_check", InjuryCheck.serializer()),
    EXERCISE("exercise", Exercise.serializer()),
    WEIGHT("body_weight", BodyWeight.serializer()),
    SLEEP("sleep_score", SleepScore.serializer()),
    READINESS("training_readiness", TrainingReadiness.serializer()),
    STAT("user_stat", UserStat.serializer()),
    PHASE("weight_phase", WeightPhase.serializer()),
    RACE("race", Race.serializer()),
    CHANGE("plan_change", PlanChange.serializer()),
    SERIES("series", WeeklySeries.serializer()),
    EQUIPMENT("equipment", Equipment.serializer()),
    ;

    /** Leaves out fields that this version of the app doesn't know. */
    fun read(fields: JsonElement): LogRecord = JSON.decodeFromJsonElement(serializer, fields)

    companion object {
        fun of(wire: String): RecordType? = entries.find { it.wire == wire }

        /** Every field, also those that are blank. */
        fun write(record: LogRecord): JsonObject = when (record) {
            is LoggedWorkout -> JSON.encodeToJsonElement(LoggedWorkout.serializer(), record)
            is CustomWorkout -> JSON.encodeToJsonElement(CustomWorkout.serializer(), record)
            is InjuryIllness -> JSON.encodeToJsonElement(InjuryIllness.serializer(), record)
            is InjuryCheck -> JSON.encodeToJsonElement(InjuryCheck.serializer(), record)
            is Exercise -> JSON.encodeToJsonElement(Exercise.serializer(), record)
            is BodyWeight -> JSON.encodeToJsonElement(BodyWeight.serializer(), record)
            is SleepScore -> JSON.encodeToJsonElement(SleepScore.serializer(), record)
            is TrainingReadiness -> JSON.encodeToJsonElement(TrainingReadiness.serializer(), record)
            is UserStat -> JSON.encodeToJsonElement(UserStat.serializer(), record)
            is WeightPhase -> JSON.encodeToJsonElement(WeightPhase.serializer(), record)
            is Race -> JSON.encodeToJsonElement(Race.serializer(), record)
            is PlanChange -> JSON.encodeToJsonElement(PlanChange.serializer(), record)
            is WeeklySeries -> JSON.encodeToJsonElement(WeeklySeries.serializer(), record)
            is Equipment -> JSON.encodeToJsonElement(Equipment.serializer(), record)
        }.jsonObject

        private val JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}

@Serializable
enum class LoggedSport {
    @SerialName("swim")
    SWIM,

    @SerialName("run")
    RUN,

    @SerialName("outdoor_bike")
    OUTDOOR_BIKE,

    @SerialName("indoor_bike")
    INDOOR_BIKE,

    @SerialName("strength")
    STRENGTH,
}

/** A workout logged by hand (LOG-1). Distances are in meters and fluids in milliliters. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LoggedWorkout(
    val sport: LoggedSport,
    @SerialName("local_date") override val day: String,
    @SerialName("duration_s") val durationS: Long,
    /** The planned time, saved as it was filled in (LOG-2). Null once the real one was entered. */
    @SerialName("duration_estimated") val durationEstimated: Boolean? = null,
    /** `completed`, or `partial` if it was cut short. */
    val status: String = RideRow.COMPLETED,
    @SerialName("end_reason") val endReason: String? = null,
    val rpe: Int? = null,
    @SerialName("rpe_reason") val rpeReason: String? = null,
    @SerialName("rpe_confirmed") val rpeConfirmed: Boolean? = null,
    @SerialName("avg_hr") val avgHr: Int? = null,
    @SerialName("max_hr") val maxHr: Int? = null,
    val notes: String? = null,
    @SerialName("distance_m") val distanceM: Double? = null,
    @SerialName("elevation_m") val elevationM: Double? = null,
    val heat: String? = null,
    val water: String? = null,
    /** The shoes of a run (GEAR-2). Null means other shoes. */
    @SerialName("shoe_id") val shoeId: String? = null,
    /** The [WorkoutExercise]s of a strength workout with their sets. */
    @SerialName("sets_json") val setsJson: String? = null,
    @SerialName("carbs_g") val carbsG: Int? = null,
    @SerialName("fluids_ml") val fluidsMl: Int? = null,
    @SerialName("sodium_mg") val sodiumMg: Int? = null,
    @SerialName("fuel_notes") val fuelNotes: String? = null,
    /** The planned or custom workout it was logged for, and a copy of that (SYS-5). */
    @SerialName("plan_id") val planId: String? = null,
    @SerialName("plan_json") val planJson: String? = null,
    override val deleted: Boolean = false,
    @EncodeDefault val source: String = "manual",
) : LogRecord {
    override val type get() = RecordType.WORKOUT

    /** Empty if none were logged, for example in the app before Opeka 0.1.0, which didn't ask at first. */
    fun exercises(): List<WorkoutExercise> = try {
        setsJson?.let { Json.decodeFromString<List<WorkoutExercise>>(it) }.orEmpty()
    } catch (_: IllegalArgumentException) { // SerializationException is one of these.
        emptyList()
    }
}

/** A workout that the user added for one day (CUST-1 to CUST-7). */
@Serializable
data class CustomWorkout(
    val sport: LoggedSport,
    val name: String,
    @SerialName("local_date") override val day: String,
    @SerialName("duration_s") val durationS: Long,
    /** Null for an indoor ride: its steps give the effort. */
    @SerialName("target_rpe") val targetRpe: Double? = null,
    /** The steps of an indoor ride, or the [StrengthSets] of a strength workout. */
    @SerialName("workout_json") val workoutJson: String? = null,
    /** The template it came from, as a [PlannedWorkout] without a day (CUST-2). Null if the user made it up. */
    @SerialName("template_json") val templateJson: String? = null,
    /** The [PlannedWorkout] that it replaces on that day (CUST-1). */
    @SerialName("replaces_id") val replacesId: String? = null,
    /**
     * The distance of a swim or run that was entered by distance. [durationS] is then calculated from the pace, or
     * entered too.
     */
    @SerialName("distance_m") val distanceM: Double? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.CUSTOM
}

/** Injury, illness or travel (LOG-4). */
@Serializable
data class InjuryIllness(
    /** `injury`, `illness` or `travel`. */
    val kind: String,
    @SerialName("start_date") override val day: String,
    /** The last day of travel, or the day the user was well again after an illness. */
    @SerialName("end_date") val endDay: String? = null,
    val location: String? = null,
    val side: String? = null,
    val severity: Int? = null,
    val notes: String? = null,
    @SerialName("workout_id") val workoutId: String? = null,
    /** Fever or chest symptoms. Only set for an illness. */
    val fever: Boolean? = null,
    /** The days of the last answers: cleared to train hard, and not yet. */
    @SerialName("cleared_on") val clearedOn: String? = null,
    @SerialName("not_cleared_on") val notClearedOn: String? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.INJURY
}

/** The three strength workouts of the plan. */
enum class StrengthWorkout(val text: String) {
    UPPER_A("Upper body A"),
    UPPER_B("Upper body B"),
    LOWER("Lower body"),
    ;

    val wire get() = name.lowercase()
}

/** A strength exercise and its target now (STR-1). Workouts keep their own copy of what it was. */
@Serializable
data class Exercise(
    val name: String,
    val kind: ExerciseKind,
    @SerialName("per_side") val perSide: Boolean = false,
    val sets: Int,
    val reps: Int? = null,
    @SerialName("hold_s") val holdS: Int? = null,
    val weight: Double? = null,
    @SerialName("weight_unit") val weightUnit: WeightUnit? = null,
    /** The size of a change (STR-10). Null is the usual step of its kind, and 0 means never. */
    val step: Double? = null,
    // Its place in each workout. All blank: only a substitute, or no longer done.
    @SerialName("upper_a_position") val upperA: Int? = null,
    @SerialName("upper_b_position") val upperB: Int? = null,
    @SerialName("lower_position") val lower: Int? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.EXERCISE
    override val day get() = ""

    fun position(workout: StrengthWorkout) = when (workout) {
        StrengthWorkout.UPPER_A -> upperA
        StrengthWorkout.UPPER_B -> upperB
        StrengthWorkout.LOWER -> lower
    }

    fun placed(workout: StrengthWorkout, position: Int?) = when (workout) {
        StrengthWorkout.UPPER_A -> copy(upperA = position)
        StrengthWorkout.UPPER_B -> copy(upperB = position)
        StrengthWorkout.LOWER -> copy(lower = position)
    }

    /**
     * The exercise for today, with every set still open. Outside a workout of the plan, its places say whether it is
     * for the [lower] body.
     */
    fun toDo(id: String, insteadOf: String? = null, lower: Boolean = this.lower != null && upperA == null && upperB == null) = WorkoutExercise(
        exerciseId = id,
        name = name,
        kind = kind,
        perSide = perSide,
        targetSets = sets,
        targetReps = reps,
        targetHoldS = holdS,
        targetWeight = weight,
        weightUnit = weightUnit,
        insteadOf = insteadOf,
        lower = lower,
    ).fresh()
}

/** A body weight on one day (WT-1). */
@Serializable
data class BodyWeight(
    @SerialName("local_date") override val day: String,
    /** The weight as entered, in [unit]. */
    val weight: Double,
    @SerialName("weight_unit") val unit: WeightUnit,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.WEIGHT
    val kilograms get() = unit.toKilograms(weight)
}

/** Training Readiness, which a Garmin watch shows on waking (SLEEP-3). It already contains sleep and recent load. */
@Serializable
data class TrainingReadiness(
    @SerialName("local_date") override val day: String,
    val score: Int,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.READINESS

    companion object {
        val RANGE = 0..100
    }
}

/** The sleep score that the watch shows (SLEEP-1). */
@Serializable
data class SleepScore(
    @SerialName("local_date") override val day: String,
    val score: Int,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.SLEEP

    companion object {
        val RANGE = 0..100
    }
}
