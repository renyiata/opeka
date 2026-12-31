package app.opeka.core.planning

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The values of library/rules.yaml, for planning without a server (SYS-24). The server's rules.py checks them and
 * explains each one. A rule added after version 1.19.0 needs a default of null, because a plan may still follow an
 * older library until the user approves the new one (LIB-7).
 */
@Serializable
data class Rule<T>(
    val values: T,
    val status: String,
    val requirements: List<String>,
    val evidence: String,
    val unit: String? = null,
)

@Serializable
data class BikeZones(val recovery: Double, val endurance: Double, val tempo: Double, val threshold: Double, val vo2max: Double, val anaerobic: Double?) {
    /** The upper end of each zone, except the open one. */
    val ends get() = listOf("recovery" to recovery, "endurance" to endurance, "tempo" to tempo, "threshold" to threshold, "vo2max" to vo2max)

    fun of(percent: Double) = ends.firstOrNull { (_, top) -> percent <= top }?.first ?: "anaerobic"
}

@Serializable
data class PaceZones(val recovery: Double?, val endurance: Double, val tempo: Double, val threshold: Double, val vo2max: Double, val anaerobic: Double)

@Serializable
data class HeartRateZones(val endurance: List<Double>, val tempo: List<Double>, val threshold: List<Double>)

@Serializable
data class Midpoints(val recovery: Double, val endurance: Double, val tempo: Double, val threshold: Double, val vo2max: Double, val anaerobic: Double) {
    operator fun get(zone: String) = when (zone) {
        "recovery" -> recovery
        "endurance" -> endurance
        "tempo" -> tempo
        "threshold" -> threshold
        "vo2max" -> vo2max
        "anaerobic" -> anaerobic
        else -> error("There is no zone $zone")
    }
}

@Serializable
data class PositionWeight(val start: Double, val end: Double)

@Serializable
data class RpeBase(
    val midpoint: Midpoints,
    val durationZones: List<String>,
    @SerialName("under_45_min") val under45: Double,
    /** Null before version 1.21.0: all of [durationZones]. A plan can still be from then. */
    @SerialName("under_45_min_zones") val under45Zones: List<String>? = null,
    @SerialName("from_45_to_119_min") val from45To119: Double,
    @SerialName("from_120_min") val from120: Double,
    val lowest: Double,
    val positionWeight: PositionWeight,
)

@Serializable
data class SportIncrease(val percent: Double, val orMinutesIfLarger: Double)

@Serializable
data class RunIncrease(val percent: Double, val orMinutesIfSmaller: Double)

@Serializable
data class NewSession(val percentOfAverage: Double, val minMinutes: Double)

@Serializable
data class Limits(
    val sportIncrease: SportIncrease,
    val runSessionIncrease: RunIncrease,
    val newSessionsPerWeek: Int,
    val newSession: NewSession,
    val newSessionStrengthExempt: Boolean,
)

@Serializable
data class LongestSessions(val swimYards: Int, val bikeMinutes: Double, val runMinutes: Double)

/** The first and last week of each phase. */
@Serializable
data class Phases(
    val base: List<Int>,
    val build: List<Int>,
    val cRace: List<Int>,
    val recoveryAfterC: List<Int>,
    @SerialName("build_2") val build2: List<Int>,
    val bRace: List<Int>,
    @SerialName("build_3") val build3: List<Int>,
    val peak: List<Int>,
    val taper: List<Int>,
) {
    val all get() = listOf(
        "base" to base, "build" to build, "c_race" to cRace, "recovery_after_c" to recoveryAfterC, "build_2" to build2,
        "b_race" to bRace, "build_3" to build3, "peak" to peak, "taper" to taper,
    )
}

@Serializable
data class NoTestBefore(val a: Int, val b: Int, val c: Int) {
    operator fun get(priority: String) = when (priority) {
        "a" -> a
        "b" -> b
        else -> c
    }
}

@Serializable
data class TestWeeks(val bike: List<Int>, val swim: List<Int>, val run: List<Int>) {
    operator fun get(sport: String) = when (sport) {
        "bike" -> bike
        "swim" -> swim
        else -> run
    }
}

@Serializable
data class SeasonCalendar(
    val phases: Phases,
    val recoveryWeeks: List<Int>,
    val testWeeks: TestWeeks,
    val bikeTestMinWeeksSinceLast: Int,
    val noTestWeeksBefore: NoTestBefore,
)

/** A row of the season. Sessions and minutes are for swim, bike, run and strength. */
@Serializable
data class Milestone(val sessions: List<Int>, val minutes: List<Double>, val longRide: Double, val longRun: Double)

@Serializable
data class Maintenance(val swim: Int, val bike: Int, val run: Int)

@Serializable
data class SwimTarget(val yards: Int, val rpe: Double)

@Serializable
data class SustainedEffort(val start: SwimTarget, val end: SwimTarget)

@Serializable
data class SwimEffort(val target: String, val focus: List<String>, val sustainedEffort: SustainedEffort, val extraTimeFromRanking: Boolean)

@Serializable
data class BeforeFirstTest(val runEasy: String, val runHighestZone: String)

@Serializable
data class RampTest(
    val warmupMinutes: Double,
    val warmupPercent: Double,
    val startPercent: Double,
    val stepPercent: Double,
    val stepSeconds: Int,
    val ftpPercentOfBestMinute: Double,
    val cooldownMinutes: Double,
    val cooldownPercent: Double,
)

@Serializable
data class RunTest(val warmupMinutes: Double, val testMinutes: Double, val cooldownMinutes: Double, val thresholdPace: String, val thresholdHr: String)

@Serializable
data class SwimTest(val warmupYards: Int?, val orderYards: List<Int>, val easyMinutesBetween: Double, val thresholdPace: String, val usedFor: List<String>)

@Serializable
data class RecoveryWeek(val base: Double, val build: Double, val peak: Double, val sessions: String, val hardSessions: Int) {
    operator fun get(phase: String) = when (phase) {
        "base" -> base
        "build" -> build
        else -> peak
    }
}

@Serializable
data class Taper(
    val percent: Map<Int, Double>,
    val strengthSessions: Map<Int, Int>,
    val strengthWholeBody: Map<Int, List<String>>,
    val strengthSets: String,
    val keep: List<String>,
    val sessionsUnchangedUntilWeek: Int,
    val longSessionsInRaceWeek: Boolean,
)

@Serializable
data class EasierDays(val days: Int)

@Serializable
data class HardPerWeek(
    @SerialName("weeks_1_to_8") val weeks1To8: Int,
    @SerialName("weeks_9_to_12") val weeks9To12: Int,
    @SerialName("weeks_13_to_16") val weeks13To16: Int,
    val buildAndPeak: Int,
    val recovery: Int,
    val taper: Int,
)

@Serializable
data class HardPerSport(val swim: Int, val bike: Int, val run: Int)

@Serializable
data class HardSessions(val maxPerWeek: HardPerWeek, val maxPerSport: HardPerSport, val minEasySharePercent: Double, val sameSportOnConsecutiveDays: Boolean)

@Serializable
data class LayoutDay(val morning: String? = null, val evening: String? = null) {
    val slots get() = listOfNotNull(morning, evening)
}

@Serializable
data class WeekLayout(
    val monday: LayoutDay,
    val tuesday: LayoutDay,
    val wednesday: LayoutDay,
    val thursday: LayoutDay,
    val friday: LayoutDay,
    val saturday: LayoutDay,
    val sunday: LayoutDay,
    val singleStrengthSession: String,
    val brickRun: String,
) {
    /** The seven days, starting with Monday. */
    val days get() = listOf(monday, tuesday, wednesday, thursday, friday, saturday, sunday)

    fun with(days: List<LayoutDay>) =
        copy(monday = days[0], tuesday = days[1], wednesday = days[2], thursday = days[3], friday = days[4], saturday = days[5], sunday = days[6])
}

@Serializable
data class EasyMinutes(val run: Double, val bike: Double)

@Serializable
data class SessionLengths(val betweenMilestones: String, val hardSessionsFirst: Boolean, val easySessions: String, val easyMinMinutes: EasyMinutes, val rounding: String)

@Serializable
data class AddingSessions(val week: Map<Int, String>, val singleStrengthRotation: List<String>, val strengthVolume: String)

/** Where a level starts (P50). */
@Serializable
data class LevelStart(
    val sessions: List<Int>,
    val minutes: List<Double>,
    val adding: Map<Int, String>,
    val increasePercent: Double,
    val newSessionEveryWeeks: Int,
    val easyWeeksAtStart: Int,
)

@Serializable
data class Levels(val beginner: LevelStart, val advanced: LevelStart) {
    /** Null for intermediate, which the other rules describe. */
    operator fun get(level: String) = when (level) {
        "beginner" -> beginner
        "advanced" -> advanced
        else -> null
    }
}

/** The highest week and longest sessions of a distance (P49). Sessions are for swim, bike and run. */
@Serializable
data class DistanceRule(
    val raceBikeKm: Double,
    val hours: Double,
    val sessions: List<Int>,
    val strengthAtMost: Int,
    val longest: LongestSessions,
    val leastWeeks: Int,
)

@Serializable
data class DistanceRules(val sprint: DistanceRule, val olympic: DistanceRule, val half: DistanceRule, val full: DistanceRule) {
    operator fun get(distance: String) = when (distance) {
        "sprint" -> sprint
        "olympic" -> olympic
        "half" -> half
        "full" -> full
        else -> error("There is no distance $distance")
    }
}

@Serializable
data class StrengthDays(val single: String, val singleSets: String, val singleRotation: List<List<String>>)

@Serializable
data class ShorterWeekend(val mondayMovesTo: String)

@Serializable
data class RestDays(val weekendIsShorter: ShorterWeekend, val beginner: WeekLayout)

/** The first and last month of winter, in each hemisphere. */
@Serializable
data class Winter(val north: List<Int>, val south: List<Int>)

@Serializable
data class RaceWithoutDate(val hardWork: String)

@Serializable
data class NoRace(val distance: String, val increase: String)

@Serializable
data class WithoutDate(val repeatWeeks: List<Int>, val raceWithoutDate: RaceWithoutDate, val noRace: NoRace)

@Serializable
data class FirstTestRule(val startWatts: Int, val addWatts: Int, val mostWatts: Int)

@Serializable
data class ByFeelRule(val startWatts: Int, val stepWatts: Int, val mostWatts: Int)

/** What applies while a value is unknown (P55). */
@Serializable
data class WithoutValues(
    @SerialName("pool_pace_s_per_100yd") val poolPaceS: Double,
    val gentleTest: FirstTestRule,
    val standardTest: FirstTestRule,
    val byFeel: ByFeelRule,
    val beginnerFirstTestAfterWeeks: Int,
)

/** The days without training, or without a run, count from the day after the race. */
@Serializable
data class AfterDistance(val noTrainingDays: Int, val noRunDays: Int, val percent: List<Double>)

@Serializable
data class Between(val bikeHard: String, val runHard: String, val recoveryEveryWeeks: Int) {
    operator fun get(slot: String) = when (slot) {
        "bike_hard" -> bikeHard
        "run_hard" -> runHard
        else -> null
    }
}

@Serializable
data class CloseRace(val weeks: Int, val taperWeeks: Int)

/** The recovery after an A race (P56). */
@Serializable
data class AfterRace(
    val sprint: AfterDistance,
    val olympic: AfterDistance,
    val half: AfterDistance,
    val full: AfterDistance,
    val strength: List<String>,
    val startPercent: Double,
    val ftpTest: String,
    val between: Between,
    val closeRace: CloseRace,
) {
    operator fun get(distance: String) = when (distance) {
        "sprint" -> sprint
        "olympic" -> olympic
        "half" -> half
        "full" -> full
        else -> error("There is no distance $distance")
    }
}

/** The shortest and the longest run after the ride, in minutes (P57). */
@Serializable
data class ShortBricks(val workout: String, val sprint: List<Double>, val olympic: List<Double>, val runKeeps: Double) {
    operator fun get(distance: String) = when (distance) {
        "sprint" -> sprint
        "olympic" -> olympic
        else -> null
    }
}

/** Swims in meters (P58). */
@Serializable
data class Metric(val swimRoundM: Int, val drillM: Int)

@Serializable
data class HarderRule(val difference: Double, val shorterPercent: Double)

@Serializable
data class EasierRule(val difference: Double, val inARow: Int)

/** The careful first weeks of a new user (P59). */
@Serializable
data class SettlingInRule(
    val weeks: Int,
    val startPercent: Double,
    val harder: HarderRule,
    val muchHarder: HarderRule,
    val easier: EasierRule,
    val ftpFromPercent: Double,
)

@Serializable
data class OpenWaterRule(val day: String, val after: String, val replaces: String)

@Serializable
data class Outdoors(val outdoorLongRideWeeks: List<Int>, val raceWeekRides: String, val openWaterWeeks: List<Int>, val openWater: OpenWaterRule)

@Serializable
data class CourseDistances(val swimYards: Double, val bikeMiles: Double, val runMiles: Double)

@Serializable
data class RaceTimeRule(
    val enduranceExponent: Double,
    val swimThresholdDistanceYards: Double,
    val runThresholdMinutes: Double,
    val runAfterBikePercentSlower: Double,
    val bikePercentOfFtp: Double,
    @SerialName("cda_m2") val cdaM2: Double,
    val rollingResistance: Double,
    val drivetrainLossPercent: Double,
    @SerialName("air_density_kg_m3") val airDensity: Double,
    val bikeAndGearKg: Double,
    val distances: CourseDistances,
)

@Serializable
data class PoorConditions(val fitnessPercentLower: Double, val bikePowerPercentLower: Double, val runPercentSlower: Double)

@Serializable
data class TimeRanking(val score: String)

@Serializable
data class BikeEffort(val miles: List<Double>, val percentOfFtp: Double)

@Serializable
data class ShorterBike(val sharePercent: Double, val efforts: List<BikeEffort>)

@Serializable
data class RaceCorrection(
    val newestRaces: Int,
    val months: Int,
    val largestPercent: Double,
    val bikeDistancePercentApart: Double,
    val shorterBike: ShorterBike,
)

@Serializable
data class PaceBeforeTest(val easyRunPercentOfThreshold: Double, val swim: String)

@Serializable
data class PoolPace(@SerialName("seconds_per_100yd_over_threshold") val secondsOverThreshold: Double)

@Serializable
data class MaxHrEstimate(val base: Double, val perYearOfAge: Double)

@Serializable
data class BikeLthrEstimate(val bpmBelowRun: Int)

/** Library workouts by week. An unlisted week of a hard slot has an easy one. */
@Serializable
data class WorkoutSchedule(
    val bikeHard: Map<Int, String>,
    val runHard: Map<Int, String>,
    val longRide: Map<Int, String>,
    /** Each value applies from its week on, like the next one. */
    @SerialName("swim_1") val swim1: Map<Int, String>,
    @SerialName("swim_2") val swim2: Map<Int, String>,
    val sustainedEffortMaxRpe: Double,
    val raceEffortFromWeek: Int,
) {
    operator fun get(slot: String) = when (slot) {
        "bike_hard" -> bikeHard
        "run_hard" -> runHard
        "long_ride" -> longRide
        "swim_1" -> swim1
        "swim_2" -> swim2
        else -> error("$slot has no schedule")
    }
}

@Serializable
data class Progression(val start: String, val blockMinutes: Double, val thenPercentOfFtp: Double)

@Serializable
data class EasyRides(val easy: Double, val raceEffort: Double)

@Serializable
data class RaceWeeks(val raceReplaces: String, val dayAfter: String, val otherSessions: String, val hardSessions: Int)

@Serializable
data class PlannedSession(val workout: String, val minutes: Double)

/** A day that isn't listed is free. */
@Serializable
data class RaceWeek(val tuesday: PlannedSession, val wednesday: PlannedSession, val thursday: PlannedSession, val friday: PlannedSession) {
    val days get() = listOf("tuesday" to tuesday, "wednesday" to wednesday, "thursday" to thursday, "friday" to friday)
}

@Serializable
data class TestRules(
    val replace: String,
    val countAsHard: Boolean,
    val runLimitExemptWeeks: List<Int>,
    val longRunShortenedToKeepTotal: Boolean,
    val thirdStrengthSessionUntilWeek: Int,
)

@Serializable
data class ExtraStep(val timesPlannedStep: Double)

@Serializable
data class WarningCounts(val noExtra: Int, val holdAll: Int, val recoveryWeekAfterWeeksOfHold: Int)

@Serializable
data class Signals(
    val rpeAboveExpected: Double,
    @SerialName("readiness_points_below_28_days") val readinessPointsBelow: Double,
    @SerialName("easy_hr_percent_above_28_days") val easyHrPercentAbove: Double,
    val failedExercisesPercent: Double,
    val donePercentBelow: Double,
    val weightPercentLostInWeek: Double,
    val leastReadings: Int,
    val warnings: WarningCounts,
)

@Serializable
data class WeeklyTable(val difference: Double, val cutAfterWorkouts: Int, val cutPercent: Double)

@Serializable
data class SimilarHeartRate(
    @SerialName("run_pace_s_per_mi") val runPaceS: Double,
    val ridePowerPercent: Double,
    val earlierDays: Int,
    val leastInWeek: Int,
    val leastEarlier: Int,
    val longestTimes: Double,
)

@Serializable
data class FtpSteps(val easierRides: Int, val failedRides: Int, val percent: Double, val aboveLastWattsPercent: Double, val shorterPercent: Double)

@Serializable
data class EasyRunPace(val days: Int, val leastRuns: Int, @SerialName("least_difference_s_per_mi") val leastDifferenceS: Double)

/** Limits for injuries. Ratings go from 0 to 10. */
@Serializable
data class InjuryRule(
    val otherSportFrom: Int,
    val otherSportLocations: List<String>,
    val risingOverRuns: Int,
    val healedAtMost: Int,
    val healedDays: Int,
    val adviceAfterDays: Int,
    val runTestWeeks: Int,
)

@Serializable
data class BreakStages(val volumePercent: List<Double>, val stageShare: Double, val stageMaxWeeks: Int? = null)

@Serializable
data class MediumStrengthBreak(val lighterPercent: Double, val fewerSets: Int)

@Serializable
data class LongStrengthBreak(val lighterPercent: Double, val setsPercent: Double)

@Serializable
data class StrengthBreak(val fromDays: Int, val medium: MediumStrengthBreak, val long: LongStrengthBreak, val weeks: Int)

@Serializable
data class Restart(val belowPercent: Double, val weeks: Int)

@Serializable
data class BreakRule(
    val fullVolumeDays: Int,
    val longAfterDays: Int,
    val medium: BreakStages,
    val long: BreakStages,
    val hardFromVolumePercent: Double,
    /** By the number of days of the break. */
    val slowerPercentFromDays: Map<Int, Double>,
    val strength: StrengthBreak,
    val restart: Restart,
)

@Serializable
data class NotableRule(val easyHrPercentAboveSimilar: Double, val missed: List<String>)

@Serializable
data class StallRule(
    val weeks: Int,
    val flatMetrics: Int,
    val flatBelowPercent: Double,
    val leastDonePercent: Double,
    val againAfterWeeks: Int,
    val leastWorkouts: Int,
    val swimRpeApart: Int,
)

@Serializable
data class CutIf(val waistPercentUp: Double, val inWeeks: Int, val moreThanStrengthScore: Boolean, val readingsAtEachEnd: Int)

@Serializable
data class StopCutIf(val strengthScorePercentDown: Double, val recoveryWarningWeeks: Int)

/** In % of body weight a week, unless the name says otherwise. */
@Serializable
data class WeightPhaseRule(
    val trendDays: Int,
    val offTarget: Double,
    val gainAtMost: Double,
    val cutAtMost: Double,
    val cutWeeks: List<Int>,
    val switchAfterWeeks: Int,
    val holdFromWeek: Int,
    val cutIf: CutIf,
    val stopCutIf: StopCutIf,
)

@Serializable
data class RaceTargetRule(val shareOfProgressPercent: Double, val mostPercentFaster: Double)

@Serializable
data class MonthlyReviewRule(val followsLateLogsDays: Int, val shortWeeks: Int, val longWeeks: Int, val dayOfMonth: Int? = null)

@Serializable
data class EquipmentRule(
    val shoeFromPercent: Double,
    val shoeEveryMiles: Double,
    val bikeFromMiles: Double,
    val bikeEveryMiles: Double,
    val chainReplacePercent: Double,
)

@Serializable
data class TimeShift(
    val everyWeeks: Int,
    val leadPercent: Double,
    val movedPercent: Double,
    val maxMinutes: Double,
    val maxPercentFromMilestones: Double,
    val runMaxInjury: Int,
)

@Serializable
data class StrengthStep(
    val weightLb: Double,
    /** Null before version 1.20.0, like the next two. */
    val weightKg: Double? = null,
    val lightWeightKg: Double? = null,
    val lightBelowKg: Double? = null,
    val holdS: Int,
    val repsPercent: Double,
) {
    /** The usual step for this weight (STR-3). Null if there is none for this unit. */
    fun usual(unit: String?, weight: Double): Double? = when {
        unit == "lb" -> weightLb
        unit != "kg" -> null
        lightBelowKg != null && weight < lightBelowKg -> lightWeightKg
        else -> weightKg
    }
}

@Serializable
data class SkippedOften(val weeks: Int, val ofLast: Int)

@Serializable
data class StrengthSteps(
    val step: StrengthStep,
    val maxReps: Int,
    val nearMissReps: Int,
    val nearMissHoldS: Int,
    val failedWeeks: Int,
    val skippedOften: SkippedOften,
)

/** The number of workouts every week has of each sport, and the fewest sets of an exercise (P60). */
@Serializable
data class OneOfEach(val atLeast: Int, val leastSets: Int)

/** How far the plan reaches after this week (P61). */
@Serializable
data class YearAhead(val weeks: Int)

/** When a race or the training time doesn't fit (P62). */
@Serializable
data class AdviceRule(val beginnerLeastWeeks: LeastWeeks, val leastTimePercent: Double)

@Serializable
data class LeastWeeks(val sprint: Int, val olympic: Int, val half: Int, val full: Int) {
    operator fun get(distance: String) = when (distance) {
        "sprint" -> sprint
        "olympic" -> olympic
        "half" -> half
        else -> full
    }
}

/** When the level goes up (P63). */
@Serializable
data class LevelUp(val months: LevelMonths, val trainedPercent: Double, val missedWeeks: Int, val newSessionEveryWeeks: Int)

@Serializable
data class LevelMonths(val beginner: Int, val intermediate: Int) {
    operator fun get(level: String) = when (level) {
        "beginner" -> beginner
        "intermediate" -> intermediate
        else -> null
    }
}

/** Every rule by its ID in the file. */
@Serializable
data class Rules(
    @SerialName("ZONES-BIKE") val zonesBike: Rule<BikeZones>,
    @SerialName("RPE-BASE") val rpeBase: Rule<RpeBase>,
    @SerialName("STRESS-PER-HOUR") val stressPerHour: Rule<Map<Int, Double>>,
    @SerialName("LIMITS") val limits: Rule<Limits>,
    @SerialName("LONGEST-SESSIONS") val longestSessions: Rule<LongestSessions>,
    @SerialName("CALENDAR") val calendar: Rule<SeasonCalendar>,
    @SerialName("MILESTONES") val milestones: Rule<Map<Int, Milestone>>,
    @SerialName("MAINTENANCE") val maintenance: Rule<Maintenance>,
    @SerialName("P1-ZONES-RUN") val zonesRun: Rule<PaceZones>,
    @SerialName("P2-SWIM-EFFORT") val swimEffort: Rule<SwimEffort>,
    @SerialName("P3-BEFORE-FIRST-TEST") val beforeFirstTest: Rule<BeforeFirstTest>,
    @SerialName("P4-TEST-BIKE") val testBike: Rule<RampTest>,
    @SerialName("P5-TEST-RUN") val testRun: Rule<RunTest>,
    @SerialName("P6-TEST-SWIM") val testSwim: Rule<SwimTest>,
    @SerialName("P7-RECOVERY-WEEK") val recoveryWeek: Rule<RecoveryWeek>,
    @SerialName("P8-TAPER") val taper: Rule<Taper>,
    @SerialName("P9-RACE-WEEKS") val raceWeeks: Rule<Map<Int, Double>>,
    @SerialName("P10-EASIER-DAYS-B-RACE") val easierDaysBRace: Rule<EasierDays>,
    @SerialName("P11-HARD-SESSIONS") val hardSessions: Rule<HardSessions>,
    @SerialName("P12-WEEK-LAYOUT") val weekLayout: Rule<WeekLayout>,
    @SerialName("P13-SESSION-LENGTHS") val sessionLengths: Rule<SessionLengths>,
    @SerialName("P14-ADDING-SESSIONS") val addingSessions: Rule<AddingSessions>,
    @SerialName("P15-OUTDOORS") val outdoors: Rule<Outdoors>,
    @SerialName("P17-RACE-TIME") val raceTime: Rule<RaceTimeRule>,
    @SerialName("P18-POOR-CONDITIONS") val poorConditions: Rule<PoorConditions>,
    @SerialName("P19-TIME-RANKING") val timeRanking: Rule<TimeRanking>,
    @SerialName("P20-WORKOUTS") val workouts: Rule<WorkoutSchedule>,
    @SerialName("P21-PROGRESSION") val progression: Rule<Progression>,
    @SerialName("P22-EASY-RIDES") val easyRides: Rule<EasyRides>,
    @SerialName("P23-BRICKS") val bricks: Rule<Map<Int, String>>,
    @SerialName("P24-B-AND-C-RACE-WEEKS") val bAndCRaceWeeks: Rule<RaceWeeks>,
    @SerialName("P25-RACE-WEEK") val raceWeek: Rule<RaceWeek>,
    @SerialName("P26-TESTS") val tests: Rule<TestRules>,
    @SerialName("P27-RACE-CORRECTION") val raceCorrection: Rule<RaceCorrection>,
    @SerialName("P28-PACE-BEFORE-TEST") val paceBeforeTest: Rule<PaceBeforeTest>,
    @SerialName("P29-ZONES-BIKE-HR") val zonesBikeHr: Rule<HeartRateZones>,
    @SerialName("P30-POOL-PACE") val poolPace: Rule<PoolPace>,
    @SerialName("P31-MAX-HR-ESTIMATE") val maxHrEstimate: Rule<MaxHrEstimate>,
    @SerialName("P32-BIKE-LTHR-ESTIMATE") val bikeLthrEstimate: Rule<BikeLthrEstimate>,
    @SerialName("P33-EXTRA-STEP") val extraStep: Rule<ExtraStep>,
    @SerialName("P34-SIGNALS") val signals: Rule<Signals>,
    @SerialName("P35-TIME-SHIFT") val timeShift: Rule<TimeShift>,
    @SerialName("P36-STRENGTH") val strength: Rule<StrengthSteps>,
    @SerialName("P37-WEEKLY-TABLE") val weeklyTable: Rule<WeeklyTable>,
    @SerialName("P38-SIMILAR-HR") val similarHr: Rule<SimilarHeartRate>,
    @SerialName("P39-FTP") val ftpSteps: Rule<FtpSteps>,
    @SerialName("P40-EASY-RUN-PACE") val easyRunPace: Rule<EasyRunPace>,
    @SerialName("P41-INJURY") val injury: Rule<InjuryRule>,
    @SerialName("P42-BREAK") val breaks: Rule<BreakRule>,
    @SerialName("P43-NOTABLE") val notable: Rule<NotableRule>,
    @SerialName("P44-STALL") val stall: Rule<StallRule>,
    @SerialName("P45-WEIGHT-PHASES") val weightPhases: Rule<WeightPhaseRule>,
    @SerialName("P46-RACE-TARGETS") val raceTargets: Rule<RaceTargetRule>,
    @SerialName("P47-MONTHLY-REVIEW") val monthlyReview: Rule<MonthlyReviewRule>,
    @SerialName("P48-EQUIPMENT") val equipment: Rule<EquipmentRule>,
    @SerialName("P49-DISTANCES") val distances: Rule<DistanceRules>,
    @SerialName("P50-LEVELS") val levels: Rule<Levels>,
    @SerialName("P51-STRENGTH-DAYS") val strengthDays: Rule<StrengthDays>,
    @SerialName("P52-REST-DAYS") val restDays: Rule<RestDays>,
    @SerialName("P53-WINTER") val winter: Rule<Winter>,
    @SerialName("P54-WITHOUT-DATE") val withoutDate: Rule<WithoutDate>,
    @SerialName("P55-WITHOUT-VALUES") val withoutValues: Rule<WithoutValues>,
    /** Null before version 1.20.0, like the next two. A plan can still be from then. */
    @SerialName("P56-AFTER-RACE") val afterRace: Rule<AfterRace>? = null,
    @SerialName("P57-SHORT-BRICKS") val shortBricks: Rule<ShortBricks>? = null,
    @SerialName("P58-METRIC") val metric: Rule<Metric>? = null,
    /** Null before version 1.22.0. */
    @SerialName("P59-SETTLING-IN") val settlingIn: Rule<SettlingInRule>? = null,
    /** Null before version 1.23.0, like the next three. */
    @SerialName("P60-ONE-OF-EACH") val oneOfEach: Rule<OneOfEach>? = null,
    @SerialName("P61-YEAR-AHEAD") val yearAhead: Rule<YearAhead>? = null,
    @SerialName("P62-ADVICE") val advice: Rule<AdviceRule>? = null,
    @SerialName("P63-LEVEL-UP") val levelUp: Rule<LevelUp>? = null,
)
