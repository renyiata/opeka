package app.opeka.mobile.data

import app.opeka.core.workout.InvalidWorkoutException
import app.opeka.core.workout.Workout
import app.opeka.core.workout.WorkoutJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The plan as the server last sent it: server/src/opeka/season.py. The app never calculates or changes it. */
@Serializable
data class SeasonPlan(
    /** In order, also past days. Races are not included: they are [Race] records. */
    val workouts: List<PlannedWorkout> = emptyList(),
    /** Empty from an older server. */
    val weeks: List<WeekLimits> = emptyList(),
    val drills: Map<String, DrillGuide> = emptyMap(),
    /** The rules for drills, by sport. */
    @SerialName("drill_rules") val drillRules: Map<String, List<String>> = emptyMap(),
    /** The templates for an extra workout (CUST-2). They have no day, and the ID of the library. */
    val templates: List<PlannedWorkout> = emptyList(),
    /** The first day of the season's plan. */
    val started: String? = null,
    /** Breaks that are still on the way back (P42). */
    val breaks: List<Break> = emptyList(),
    /** Null from an older server, which asks nothing. */
    val injury: InjuryRules? = null,
    /** Null without an A race, or from an older server. */
    val reach: Reach? = null,
    /** What workouts of the first weeks changed (CAL-26). */
    val settled: List<Settled> = emptyList(),
) {
    @Serializable
    data class Settled(
        /** The ID of the logged workout. A user stat `settling_kept` with it undoes the change. */
        val id: String,
        val sport: String,
        /** The day of the next workout in this sport, which it changed. */
        val until: String,
        val text: String,
    )


    /** How far the plan safely gets by race day (CAL-23). It never builds up faster to reach more. */
    @Serializable
    data class Reach(
        val distance: String,
        val weeks: Int,
        @SerialName("least_weeks") val leastWeeks: Int,
        @SerialName("ride_min") val rideMin: Int,
        @SerialName("run_min") val runMin: Int,
        @SerialName("full_ride_min") val fullRideMin: Int,
        @SerialName("full_run_min") val fullRunMin: Int,
    ) {
        val isTooClose get() = weeks < leastWeeks
    }

    @Serializable
    data class Break(
        /** The sport and the first missed day. */
        val id: String,
        /** `swim`, `bike`, `run` or `strength`. */
        val sport: String,
        val days: Int,
        /** The day of the next training, or today if there was none yet. */
        val back: String,
        /** Empty for strength. */
        val stages: List<Stage> = emptyList(),
        @SerialName("slower_percent") val slowerPercent: Double = 0.0,
        @SerialName("lighter_percent") val lighterPercent: Double? = null,
        @SerialName("expected_s") val expectedS: Long? = null,
        @SerialName("slower_s") val slowerS: Long? = null,
    ) {
        /** Saved once the user has seen the card. A longer break is a new one. */
        val key get() = "break:$id:$days"
    }

    @Serializable
    data class Stage(val first: String, val last: String, val percent: Double, val easy: Boolean = false)

    /** The limits of PAIN-2, PAIN-4 and PAIN-5. */
    @Serializable
    data class InjuryRules(
        @SerialName("other_sport_from") val otherSportFrom: Int,
        @SerialName("other_sport_locations") val otherSportLocations: List<String>,
        @SerialName("healed_at_most") val healedAtMost: Int,
        @SerialName("healed_days") val healedDays: Int,
        @SerialName("advice_after_days") val adviceAfterDays: Int,
    )

    fun toJson() = Json.encodeToString(this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Null if there is none, or a newer server sent something this version can't read. */
        fun read(json: String?): SeasonPlan? = try {
            json?.let { JSON.decodeFromString<SeasonPlan>(it) }
        } catch (_: IllegalArgumentException) { // SerializationException is one of these.
            null
        }
    }
}

/** The limits of the plan for a week, for the warnings when a workout is moved (CAL-4). */
@Serializable
data class WeekLimits(
    val monday: String,
    /** The most hard workouts. Null if the plan has no limit for them. */
    val hard: Int? = null,
    /** Why a test doesn't belong here: `recovery` or `race`. */
    @SerialName("no_test") val noTest: String? = null,
    /** The rest days (CAL-21). Null from an older server, whose plans rest on Mondays. */
    val rest: List<String>? = null,
    /** How long a workout of every week is here, in percent of a normal week (CAL-31). Null is normal, 0 is none. */
    val share: Double? = null,
)

@Serializable
data class PlannedWorkout(
    /** The same in every version of the plan: it stands for this sport on this day (SYS-5). */
    val id: String,
    @SerialName("local_date") val day: String,
    /** `morning` or `evening`. */
    val part: String,
    val sport: LoggedSport,
    val name: String,
    val purpose: String? = null,
    val how: String? = null,
    val minutes: Int,
    /** The RPE it is designed for. Null for a test, and for strength, whose sets give it. */
    val rpe: Double? = null,
    val test: Boolean = false,
    /** The values that calculate its result, from the server's rules. See TestResults.kt. */
    @SerialName("test_values") val testValues: Map<String, Double> = emptyMap(),
    val hard: Boolean = false,
    @SerialName("long_run") val longRun: Boolean = false,
    /** `pool`, `open_water` or `outdoor`. */
    val place: String? = null,
    /** The instructions. Empty for an indoor ride, which is shown in watts. */
    val lines: List<String> = emptyList(),
    /** Seconds and RPE of each block, for the graph. */
    val blocks: List<List<Double>> = emptyList(),
    val ride: JsonObject? = null,
    @SerialName("easy_pace") val easyPace: Boolean = false,
    /** The pace zones, for when a test has given a threshold pace. */
    val paces: List<Pace> = emptyList(),
    /** The heart rate zones of an outdoor ride (BIKE-3). */
    @SerialName("heart_rates") val heartRates: List<HeartRate> = emptyList(),
    val drills: List<String> = emptyList(),
    /** The parts of a strength workout, as in [StrengthWorkout.wire]. */
    val strength: List<String> = emptyList(),
    @SerialName("half_sets") val halfSets: Boolean = false,
    /** This many fewer sets of each exercise, after a break (STR-9). */
    @SerialName("fewer_sets") val fewerSets: Int? = null,
    /** How much slower every pace is after a break (P42). */
    @SerialName("slower_percent") val slowerPercent: Double? = null,
    /** Why it differs from the usual plan. */
    val note: String? = null,
    val brick: Brick? = null,
) {
    /** The range of one effort, in % of the threshold pace in time per mile. Without [slow] there is no slow end. */
    @Serializable
    data class Pace(val effort: String, val fast: Double, val slow: Double? = null)

    /** The range of one effort, in % of the threshold heart rate on the bike. */
    @Serializable
    data class HeartRate(val effort: String, val low: Double, val high: Double)

    /** What the ride and the run of one brick have in common (CAL-9). */
    @Serializable
    data class Brick(val id: String, val name: String, val purpose: String, val how: String, val minutes: Int)

    /** The steps in % of FTP. Null if this isn't a ride. */
    fun rideOrNull(): Workout? = ride?.let {
        try {
            WorkoutJson.parse(it.toString())
        } catch (_: InvalidWorkoutException) {
            null
        }
    }

    fun toJson() = Json.encodeToString(this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        /** The copy in a log. Null if it is one of a custom workout. */
        fun read(json: String): PlannedWorkout? = try {
            JSON.decodeFromString<PlannedWorkout>(json)
        } catch (_: SerializationException) {
            null
        }
    }
}

/** How to do one drill (CAL-10). */
@Serializable
data class DrillGuide(
    val name: String,
    val equipment: List<String> = emptyList(),
    val amount: String,
    val why: String,
    val how: List<String>,
    val feel: List<String>,
    val mistakes: List<Mistake>,
    @SerialName("ready_when") val readyWhen: String? = null,
) {
    @Serializable
    data class Mistake(val wrong: String, val fix: String)
}
