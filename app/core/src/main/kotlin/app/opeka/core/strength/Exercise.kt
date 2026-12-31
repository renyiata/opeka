package app.opeka.core.strength

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ExerciseKind {
    /** Reps with a weight. */
    @SerialName("weight")
    WEIGHT,

    /** Reps without one. */
    @SerialName("bodyweight")
    BODYWEIGHT,

    /** A hold, for example a plank. */
    @SerialName("timed")
    TIMED,
}

/** The weight as entered. Converted only to compare or calculate, so 135 lb never becomes 134.9. */
@Serializable
enum class WeightUnit(val label: String, private val kilograms: Double) {
    @SerialName("lb")
    LB("lb", 0.45359237),

    @SerialName("kg")
    KG("kg", 1.0),
    ;

    fun toKilograms(value: Double) = value * kilograms

    fun fromKilograms(value: Double) = value / kilograms
}

/** With a tick, a set counts with the reps and weight entered. Without one it was not attempted (STR-15). */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class StrengthSet(
    val reps: Int? = null,
    @SerialName("hold_s") val holdS: Int? = null,
    val weight: Double? = null,
    @EncodeDefault val done: Boolean = false,
)

/**
 * One exercise of one strength workout, to do or done, with a copy of its target (SYS-5). The server knows it as
 * `ExerciseDone` in server/src/opeka/records.py.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WorkoutExercise(
    @SerialName("exercise_id") val exerciseId: String,
    val name: String,
    val kind: ExerciseKind,
    /** One set is both sides together. */
    @EncodeDefault @SerialName("per_side") val perSide: Boolean = false,
    @SerialName("target_sets") val targetSets: Int,
    @SerialName("target_reps") val targetReps: Int? = null,
    @SerialName("target_hold_s") val targetHoldS: Int? = null,
    @SerialName("target_weight") val targetWeight: Double? = null,
    @SerialName("weight_unit") val weightUnit: WeightUnit? = null,
    /** The exercise it replaced that day (STR-6). */
    @SerialName("instead_of") val insteadOf: String? = null,
    val skipped: Boolean = false,
    /** The exercise is for the lower body, whose stress counts double (STR-20). */
    val lower: Boolean = false,
    @EncodeDefault val sets: List<StrengthSet> = emptyList(),
) {
    /** The sets as planned, none of them done yet. */
    fun fresh() = copy(sets = List(targetSets) { StrengthSet(targetReps, targetHoldS, targetWeight) })
}
