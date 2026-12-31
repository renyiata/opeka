package app.opeka.mobile.data

import app.opeka.core.Season
import app.opeka.core.strength.WeightUnit
import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A value in User stats (UI-9). The wire name also says the unit. */
enum class Stat(val wire: String, val title: String, val type: Type, val group: Group) {
    BIRTH_DATE("birth_date", "Date of birth", Type.DATE, Group.ABOUT),
    GENDER("gender", "Gender", Type.CHOICE, Group.ABOUT),
    HEIGHT("height_m", "Height", Type.HEIGHT, Group.ABOUT),
    TARGET_WEIGHT("target_weight", "Target weight", Type.WEIGHT, Group.ABOUT),

    /** Measured once a week (WT-9). */
    WAIST("waist_m", "Waist", Type.GIRTH, Group.ABOUT),

    FTP("ftp", "FTP", Type.WATTS, Group.FITNESS),
    POOL_PACE("pool_pace_s_per_100yd", "Pool pace", Type.SWIM_PACE, Group.FITNESS),
    RUN_PACE("easy_run_pace_s_per_mi", "Easy run pace", Type.RUN_PACE, Group.FITNESS),
    MAX_HR("max_hr", "Max HR", Type.BPM, Group.FITNESS),
    BIKE_HR("threshold_hr_bike", "Bike LTHR", Type.BPM, Group.FITNESS),
    RUN_HR("threshold_hr_run", "Run LTHR", Type.BPM, Group.FITNESS),
    RUN_THRESHOLD("threshold_run_pace_s_per_mi", "Run threshold pace", Type.RUN_PACE, Group.FITNESS),
    SWIM_THRESHOLD("threshold_swim_pace_s_per_100yd", "Swim threshold pace", Type.SWIM_PACE, Group.FITNESS),
    LONGEST_SWIM("longest_swim_m", "Longest recent swim", Type.SWIM_DISTANCE, Group.FITNESS),
    LONGEST_RUN("longest_run_m", "Longest recent run", Type.ROAD_DISTANCE, Group.FITNESS),

    /** The level (CAL-19). */
    LEVEL("level", "Experience", Type.CHOICE, Group.TRAINING),

    /** CAL-20. Counts while no A race is coming. */
    TRAINING_FOR("training_for", "Training for", Type.CHOICE, Group.TRAINING),

    /** Whether rides are indoors in winter (BIKE-4). */
    WINTER("winter", "Winter", Type.CHOICE, Group.TRAINING),

    /** Which first week the plan starts from (CAL-24). */
    FIRST_WEEK("first_week", "Trained last week", Type.CHOICE, Group.TRAINING),

    // The available time to train (CAL-3)
    WEEKDAY_MORNING("available_weekday_morning_s", "Weekday morning", Type.LIMIT, Group.AVAILABILITY),
    WEEKDAY_EVENING("available_weekday_evening_s", "Weekday evening", Type.LIMIT, Group.AVAILABILITY),
    WEEKEND_MORNING("available_weekend_morning_s", "Weekend morning", Type.LIMIT, Group.AVAILABILITY),
    WEEKEND_EVENING("available_weekend_evening_s", "Weekend evening", Type.LIMIT, Group.AVAILABILITY),

    OPEN_WATER("open_water", "Open-water experience", Type.NOTE, Group.BACKGROUND),
    INJURIES("injury_history", "Injury history", Type.NOTE, Group.BACKGROUND),

    LAST_SWIM("last_swim_s", "Swim", Type.DURATION, Group.LAST_RACE),
    LAST_T1("last_t1_s", "Transition 1", Type.DURATION, Group.LAST_RACE),
    LAST_BIKE("last_bike_s", "Bike", Type.DURATION, Group.LAST_RACE),
    LAST_T2("last_t2_s", "Transition 2", Type.DURATION, Group.LAST_RACE),
    LAST_RUN("last_run_s", "Run", Type.DURATION, Group.LAST_RACE),

    /** GOAL-9. For the A race, as a whole. */
    GOAL_TIME("goal_time_s", "Goal time", Type.DURATION, Group.TARGETS),
    TARGET_SWIM("target_swim_s", "Swim", Type.DURATION, Group.TARGETS),
    TARGET_BIKE("target_bike_s", "Bike", Type.DURATION, Group.TARGETS),
    TARGET_RUN("target_run_s", "Run", Type.DURATION, Group.TARGETS),
    TARGET_TRANSITIONS("target_transitions_s", "Transitions", Type.DURATION, Group.TARGETS),

    /** The units for display and entry (UI-15). */
    UNITS("units", "Units", Type.CHOICE, Group.UNITS),
    POOL("pool", "Pool", Type.CHOICE, Group.UNITS),
    ;

    /** The wire values and what they are called. Empty if it isn't one of a few. */
    val choices: List<Pair<String, String>> get() = when (this) {
        GENDER -> listOf("female" to "Female", "male" to "Male", "other" to "Other")
        LEVEL -> listOf("beginner" to "Beginner", "intermediate" to "Intermediate", "advanced" to "Advanced")
        TRAINING_FOR -> RaceDistance.entries.map { it.wire to it.title } + ("none" to "No race")
        WINTER -> listOf("on" to "Indoor rides", "off" to "Outdoors all year")
        FIRST_WEEK -> listOf("level" to "Yes, about as much", "beginner" to "No, or less")
        UNITS -> listOf(US to "US (mi, lb)", METRIC to "Metric (km, kg)")
        POOL -> listOf(YARD_POOL to "25 yd", METER_POOL to "25 m", "50m" to "50 m")
        else -> emptyList()
    }

    /** How it is entered and shown. */
    enum class Type {
        DATE, CHOICE, NOTE, HEIGHT, GIRTH, WEIGHT, WATTS, BPM, SWIM_PACE, RUN_PACE, SWIM_DISTANCE, ROAD_DISTANCE, DURATION,

        /** Hours and minutes. Zero is a value: no time at all. */
        LIMIT,
    }

    enum class Group(val title: String) {
        ABOUT("About you"),
        FITNESS("Fitness"),
        TRAINING("Training"),
        AVAILABILITY("Time to train"),
        BACKGROUND("Background"),
        LAST_RACE("Last race"),
        TARGETS("Goal and starting targets"),
        UNITS("Units"),
    }

    companion object {
        /** The time zone (CAL-22). It is sent automatically and never shown. It is not a location. */
        const val TIME_ZONE = "time_zone"
        const val US = "us"
        const val METRIC = "metric"
        const val YARD_POOL = "25yd"
        const val METER_POOL = "25m"

        fun of(wire: String): Stat? = entries.find { it.wire == wire }
    }
}

/** One value from one day on. The newest day applies; if a day has two, the later one. Old ones stay (UI-9). */
@Serializable
data class UserStat(
    /** A [Stat.wire]. Text, so that a newer app may add some. */
    val name: String,
    @SerialName("local_date") override val day: String,
    val value: Double? = null,
    /** Only set for a weight, which is kept as entered. */
    @SerialName("weight_unit") val unit: WeightUnit? = null,
    val text: String? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.STAT
    val stat get() = Stat.of(name)
}

/** Gain, hold or cut (WT-3). */
@Serializable
data class WeightPhase(
    /** `gain`, `hold` or `cut`. */
    val kind: String,
    @SerialName("start_date") override val day: String,
    @SerialName("end_date") val endDay: String,
    /** The change as entered, without a sign. Null if none was chosen, and always for `hold`. */
    @SerialName("weekly_change") val weeklyChange: Double? = null,
    @SerialName("weight_unit") val unit: WeightUnit? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.PHASE
    val first: LocalDate get() = LocalDate.parse(day)
    val last: LocalDate get() = LocalDate.parse(endDay)

    /** Why it can't be saved beside the [others], or null if it can. */
    fun problem(others: List<WeightPhase>, aRaces: List<LocalDate>): String? = when {
        last < first -> "The end date is before the start date."
        kind == CUT && aRaces.isEmpty() -> "Enter your A race first, so that a cut stays clear of it."
        kind == CUT && aRaces.any { first <= it && Season.noCutFrom(it) <= last } -> "No cut in the last 10 weeks before the A race." // No cut close to the A race (WT-6).
        others.any { first <= it.last && it.first <= last } -> "These dates overlap another phase."
        else -> null
    }

    companion object {
        const val GAIN = "gain"
        const val HOLD = "hold"
        const val CUT = "cut"
    }
}
