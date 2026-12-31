package app.opeka.core.planning

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.doubleOrNull

/**
 * The approved rules, workouts and drills (LIB-1), as the server read and checked them. `library.json` is written by
 * the server's test_app_copy.py from the files in `library/`. Never change it by hand.
 */
@Serializable
data class Library(val rules: RulesFile, val workouts: Workouts, val drills: Drills) {
    @Serializable
    data class RulesFile(val schema: Int, val version: String, val rules: Rules)

    @Serializable
    data class Workouts(val bike: WorkoutFile, val run: WorkoutFile, val swim: WorkoutFile, val brick: WorkoutFile)

    @Serializable
    data class Drills(val swim: DrillFile, val run: DrillFile)

    val items: Map<String, LibraryWorkout> by lazy {
        listOf(workouts.bike, workouts.run, workouts.swim, workouts.brick).flatMap { it.workouts }.associateBy { it.id }
    }

    fun toJson(): String = JSON.encodeToString(this)

    companion object {
        /** An unknown or missing field is an error, as on the server. */
        @OptIn(ExperimentalSerializationApi::class)
        internal val JSON = Json {
            namingStrategy = JsonNamingStrategy { _, _, name ->
                if ('_' in name || name.none { it.isLowerCase() }) name else name.replace(Regex("[A-Z]")) { "_" + it.value.lowercase() }
            }
        }

        fun parse(json: String): Library = JSON.decodeFromString(json)

        /** The one that came with this version of the app. */
        fun bundled(): Library = parse(checkNotNull(Library::class.java.getResource("library.json")) { "library.json is missing" }.readText())
    }
}

@Serializable
data class WorkoutFile(
    val schema: Int,
    val version: Int,
    val status: String,
    val sport: String,
    val workouts: List<LibraryWorkout>,
    val injuryLimits: InjuryLimits? = null,
    val drills: DrillSets? = null,
    /** Yards and RPE. Only for swims. */
    val sustainedEffortSteps: List<List<Double>> = emptyList(),
) {
    @Serializable
    data class InjuryLimits(val hardRunsNeedRatingAtMost: Int)

    @Serializable
    data class DrillSets(val from: String, val restSeconds: Int, @SerialName("minutes_per_25_yards_of_drill") val minutesPer25Yards: Double)
}

@Serializable
data class LibraryWorkout(
    val id: String,
    val name: String,
    val phases: List<String>,
    val purpose: String,
    val how: String,
    /** Empty if [test] says which rule has them. */
    @Serializable(StepsOrRule::class) val steps: List<LibraryStep> = emptyList(),
    val test: String? = null,
    val zone: String? = null,
    /** Null if it comes from the steps. */
    @Serializable(NumberOrText::class) val rpe: Double? = null,
    val places: List<String> = emptyList(),
    /** Only set for a brick. */
    val parts: List<BrickPart> = emptyList(),
) {
    val sport get() = id.substringBefore('-')
}

@Serializable
data class BrickPart(val sport: String, val workout: String? = null, val minutes: List<Double> = emptyList(), val zone: String? = null, val rpe: Double? = null)

/** A range has a low and a high end. A fixed value has the same twice. */
@Serializable
data class LibraryStep(
    val type: String,
    val role: String? = null,
    val minutes: List<Double>? = null,
    val pct: List<Double>? = null,
    val fromPct: Double? = null,
    val toPct: Double? = null,
    val zone: String? = null,
    @Serializable(NumberOrText::class) val rpe: Double? = null,
    /** Empty if they come from the sustained effort steps. */
    @Serializable(RangeOrText::class) val yards: List<Double>? = null,
    val seconds: Int? = null,
    val count: Int? = null,
    val drills: String? = null,
    val grows: Boolean = false,
    val steps: List<LibraryStep> = emptyList(),
) {
    /** What is repeated, or the step itself. */
    val inner get() = if (type == REPEAT) steps else listOf(this)

    companion object {
        const val REPEAT = "repeat"
    }
}

@Serializable
data class DrillFile(
    val schema: Int,
    val version: Int,
    val status: String,
    val sport: String,
    val rules: List<String>,
    val stages: List<DrillStage>,
    val extra: List<ExtraDrills>,
    val drills: List<Drill>,
    val sources: Map<String, String>,
)

@Serializable
data class DrillStage(val stage: Int, val name: String, val fromWeek: Int, val drills: List<String>)

@Serializable
data class ExtraDrills(val drills: List<String>, val fromWeek: Int, val reason: String)

@Serializable
data class Drill(
    val id: String,
    val name: String,
    val equipment: List<String>,
    val amount: String,
    val why: String,
    val how: List<String>,
    val feel: List<String>,
    val mistakes: List<Mistake>,
    val readyWhen: String?,
    val sources: List<String>,
) {
    @Serializable
    data class Mistake(val wrong: String, val fix: String)
}

internal object StepsOrRule : JsonTransformingSerializer<List<LibraryStep>>(ListSerializer(LibraryStep.serializer())) {
    override fun transformDeserialize(element: JsonElement) = element as? JsonArray ?: JsonArray(emptyList())
}

internal object RangeOrText : JsonTransformingSerializer<List<Double>>(ListSerializer(Double.serializer())) {
    override fun transformDeserialize(element: JsonElement) = element as? JsonArray ?: JsonArray(emptyList())
}

internal object NumberOrText : KSerializer<Double?> by object : JsonTransformingSerializer<Double?>(nullableDouble) {
    override fun transformDeserialize(element: JsonElement) = if ((element as? JsonPrimitive)?.doubleOrNull == null) JsonNull else element
}

private val nullableDouble: KSerializer<Double?> get() = @Suppress("UNCHECKED_CAST") (kotlinx.serialization.serializer<Double?>())
