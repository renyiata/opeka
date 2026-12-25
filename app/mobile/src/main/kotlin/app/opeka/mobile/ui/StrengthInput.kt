package app.opeka.mobile.ui

import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.StrengthSet
import app.opeka.core.strength.WeightUnit
import app.opeka.core.strength.WorkoutExercise
import java.math.BigDecimal
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A set as typed. */
@Serializable
data class SetInput(val count: String = "", val weight: String = "", val done: Boolean = false)

/** One exercise in the form for a strength workout. */
@Serializable
data class ExerciseInput(val exercise: WorkoutExercise, val sets: List<SetInput>) {
    fun with(index: Int, set: SetInput) = copy(sets = sets.mapIndexed { other, old -> if (other == index) set else old })

    fun allDone() = copy(sets = sets.map { it.copy(done = true) })

    fun skipped() = copy(exercise = exercise.copy(skipped = true), sets = emptyList())

    fun notSkipped() = of(exercise.copy(skipped = false).fresh())

    fun toExercise(): WorkoutExercise {
        val before = of(exercise)
        return exercise.copy(
            sets = sets.mapIndexed { index, typed ->
                val old = exercise.sets.getOrNull(index)
                // A field that still says the same keeps its exact stored value.
                val count = if (typed.count == before.sets.getOrNull(index)?.count) old?.count(exercise.kind) else typed.count.toIntOrNull()
                val weight = if (typed.weight == before.sets.getOrNull(index)?.weight) old?.weight else typed.weight.toDoubleOrNull()
                val timed = exercise.kind == ExerciseKind.TIMED
                StrengthSet(count.takeIf { !timed }, count.takeIf { timed }, weight, typed.done)
            },
        )
    }

    companion object {
        fun of(exercise: WorkoutExercise) = ExerciseInput(
            exercise,
            exercise.sets.map { set ->
                SetInput(set.count(exercise.kind)?.toString().orEmpty(), set.weight?.let(::plain).orEmpty(), set.done)
            },
        )
    }
}

private fun StrengthSet.count(kind: ExerciseKind) = if (kind == ExerciseKind.TIMED) holdS else reps

fun List<ExerciseInput>.asText(): String = Json.encodeToString(this)

fun LogInput.exerciseInputs(): List<ExerciseInput> = this[Field.SETS]?.let { Json.decodeFromString<List<ExerciseInput>>(it) }.orEmpty()

/** Without needless zeros: "135", "102.5". */
fun plain(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

fun weightText(value: Double, unit: WeightUnit? = null) = plain(value) + unit?.let { " ${it.label}" }.orEmpty()

/** The target, for example "3 × 8 at 100 lb" or "2 × 30 s per side". */
fun WorkoutExercise.targetText(): String = listOfNotNull(
    "$targetSets × ${if (kind == ExerciseKind.TIMED) "${targetHoldS ?: "--"} s" else "${targetReps ?: "--"}"}",
    targetWeight?.takeIf { kind == ExerciseKind.WEIGHT }?.let { "at ${weightText(it, weightUnit)}" },
    "per side".takeIf { perSide },
).joinToString(" ")

/** What was done, for example "8 × 100 lb, 7 × 100 lb". */
fun WorkoutExercise.doneText(): String {
    if (skipped) return "skipped"
    val done = sets.filter { it.done }
    if (done.isEmpty()) return "not done"
    return done.joinToString(", ") { set ->
        when (kind) {
            ExerciseKind.TIMED -> "${set.holdS ?: "--"} s"
            ExerciseKind.BODYWEIGHT -> "${set.reps ?: "--"}"
            ExerciseKind.WEIGHT -> "${set.reps ?: "--"} × ${set.weight?.let { weightText(it, weightUnit) } ?: "--"}"
        }
    }
}
