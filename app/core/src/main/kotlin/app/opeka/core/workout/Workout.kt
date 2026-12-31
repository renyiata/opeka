package app.opeka.core.workout

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A workout as stored in its JSON file. The format is in docs/architecture.md section 3.
 *
 * The checks run on every construction, including when reading JSON, so an invalid workout cannot exist.
 */
@Serializable
data class Workout(
    val schema: Int,
    val id: String,
    val version: Int,
    val name: String,
    val sport: Sport,
    val steps: List<WorkoutPart>,
    /** What the percentages are of, if the ride was made without an FTP (P55). Null for every other workout. */
    @SerialName("reference_watts") val referenceWatts: Int? = null,
) {
    init {
        require(schema == SUPPORTED_SCHEMA) { "Schema $schema is not supported" }
        require(id.isNotBlank()) { "The workout has no id" }
        require(version >= 1) { "The version must be 1 or more" }
        require(name.isNotBlank()) { "The workout has no name" }
        require(steps.isNotEmpty()) { "The workout has no steps" }
        require(steps.sumOf { it.totalSeconds } <= Int.MAX_VALUE) { "The workout is too long" }
        // The caps of TargetGuard follow from it, so nothing else is allowed.
        val allowed = if (isTest) FirstTest.entries.map { it.referenceWatts } else listOf(ByFeel.REFERENCE_WATTS)
        require(referenceWatts == null || referenceWatts in allowed) { "$referenceWatts W is not allowed as a reference" }
    }

    /** The steps in riding order, with every repeat written out. */
    fun expand(): List<WorkoutStep> = steps.flatMap { part ->
        when (part) {
            is TimedPart -> listOf(part.toStep(repeat = null))
            is RepeatPart -> (1..part.count).flatMap { round ->
                part.steps.map { it.toStep(RepeatPosition(round, part.count)) }
            }
        }
    }

    val isTest: Boolean get() = expand().any { it.role == Role.TEST }

    /** The rider sets the power during the ride (P55). */
    val isByFeel: Boolean get() = referenceWatts != null && !isTest

    companion object {
        const val SUPPORTED_SCHEMA = 1
    }
}

@Serializable
enum class Sport {
    @SerialName("bike")
    BIKE,
}

@Serializable
enum class Role {
    @SerialName("warmup")
    WARMUP,

    @SerialName("work")
    WORK,

    @SerialName("recover")
    RECOVER,

    @SerialName("cooldown")
    COOLDOWN,

    @SerialName("steady")
    STEADY,

    /** A minute of the ramp test (TEST-1). The ride engine ends the ramp when the rider stops. */
    @SerialName("test")
    TEST,
}

/** One entry in the file's `steps` list. */
@Serializable
sealed interface WorkoutPart {
    val totalSeconds: Long
}

/** An entry that is ridden directly. Repeats hold only these, so they cannot be nested. */
@Serializable
sealed interface TimedPart : WorkoutPart {
    val role: Role
    val seconds: Int

    override val totalSeconds: Long get() = seconds.toLong()

    fun toStep(repeat: RepeatPosition?): WorkoutStep
}

@Serializable
@SerialName("steady")
data class SteadyPart(
    override val role: Role,
    override val seconds: Int,
    val pct: Double,
) : TimedPart {
    init {
        requireDuration(seconds)
        requirePercent(pct)
    }

    override fun toStep(repeat: RepeatPosition?) = WorkoutStep(role, seconds, pct, pct, repeat)
}

@Serializable
@SerialName("ramp")
data class RampPart(
    override val role: Role,
    override val seconds: Int,
    @SerialName("from_pct") val fromPct: Double,
    @SerialName("to_pct") val toPct: Double,
) : TimedPart {
    init {
        requireDuration(seconds)
        requirePercent(fromPct)
        requirePercent(toPct)
    }

    override fun toStep(repeat: RepeatPosition?) = WorkoutStep(role, seconds, fromPct, toPct, repeat)
}

@Serializable
@SerialName("repeat")
data class RepeatPart(
    val count: Int,
    val steps: List<TimedPart>,
) : WorkoutPart {
    init {
        require(count >= 1) { "A repeat must run at least once" }
        require(steps.isNotEmpty()) { "A repeat has no steps" }
    }

    override val totalSeconds: Long get() = count * steps.sumOf { it.totalSeconds }
}

/** Which round of a repeat a step belongs to, for "Work 2 of 3". */
data class RepeatPosition(val round: Int, val count: Int)

/** One step as ridden. A steady step has the same percentage at both ends. */
data class WorkoutStep(
    val role: Role,
    val seconds: Int,
    val fromPct: Double,
    val toPct: Double,
    val repeat: RepeatPosition?,
) {
    /** Planned % of FTP after [elapsedMs] in this step. Times outside the step give its nearest end. */
    fun percentAt(elapsedMs: Long): Double {
        val fraction = (elapsedMs / (seconds * 1000.0)).coerceIn(0.0, 1.0)
        return fromPct + (toPct - fromPct) * fraction
    }
}

private fun requireDuration(seconds: Int) = require(seconds > 0) { "A step must last at least 1 second" }

private fun requirePercent(percent: Double) =
    require(percent.isFinite() && percent >= 0) { "A target must be a percentage of 0 or more" }
