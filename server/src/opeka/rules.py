"""The values in library/rules.yaml (LIB-4), explained in docs/rules.md. A rule that isn't here can't be loaded."""

from typing import Annotated, Literal

from pydantic import AfterValidator, BaseModel, ConfigDict, Field, model_validator

LAST_WEEK = 39

Percent = Annotated[float, Field(gt=0, le=200)]
Minutes = Annotated[float, Field(gt=0)]
Rpe = Annotated[float, Field(ge=1, le=10)]
Count = Annotated[int, Field(ge=0, le=20)]
Week = Annotated[int, Field(ge=1, le=LAST_WEEK)]
Zone = Literal["recovery", "endurance", "tempo", "threshold", "vo2max", "anaerobic"]
Sport = Literal["swim", "bike", "run", "strength"]
Strength = Literal["lower", "upper_a", "upper_b"]


def _in_order[Value](values: dict[int, Value]) -> dict[int, Value]:
    """The stored copy has its keys sorted as text: 17 before 5. The planner goes through them in order."""
    return dict(sorted(values.items()))


type ByWeek[Value] = Annotated[dict[Week, Value], AfterValidator(_in_order)]


class Strict(BaseModel):
    """An unknown or missing field is an error, so a typing mistake never passes silently."""

    model_config = ConfigDict(extra="forbid", frozen=True)


class Zones(Strict):
    recovery: Percent | None
    endurance: Percent
    tempo: Percent
    threshold: Percent
    vo2max: Percent
    anaerobic: Percent | None


class BikeZones(Zones):
    """The upper end of each zone."""

    @model_validator(mode="after")
    def _in_order(self) -> "BikeZones":
        if self.recovery is None or self.anaerobic is not None:
            raise ValueError("recovery needs an upper end, and anaerobic has none")
        ends = [self.recovery, self.endurance, self.tempo, self.threshold, self.vo2max]
        if ends != sorted(set(ends)):
            raise ValueError("the zones must rise")
        return self


class HeartRateZones(Strict):
    """The lowest and highest end of each zone."""

    endurance: tuple[Percent, Percent]
    tempo: tuple[Percent, Percent]
    threshold: tuple[Percent, Percent]

    @model_validator(mode="after")
    def _in_order(self) -> "HeartRateZones":
        ends = [*self.endurance, *self.tempo, *self.threshold]
        if ends != sorted(set(ends)):
            raise ValueError("the zones must rise")
        return self


class PaceZones(Zones):
    """The slowest end of each zone, in % of the time per mile."""

    @model_validator(mode="after")
    def _in_order(self) -> "PaceZones":
        if self.recovery is not None or self.anaerobic is None:
            raise ValueError("recovery has no slowest end, and anaerobic needs one")
        ends = [self.endurance, self.tempo, self.threshold, self.vo2max, self.anaerobic]
        if ends != sorted(set(ends), reverse=True):
            raise ValueError("the zones must get faster")
        return self


class Midpoints(Strict):
    recovery: Rpe
    endurance: Rpe
    tempo: Rpe
    threshold: Rpe
    vo2max: Rpe
    anaerobic: Rpe


class PositionWeight(Strict):
    start: float
    end: float


class RpeBase(Strict):
    midpoint: Midpoints
    duration_zones: tuple[Zone, ...]
    under_45_min: float
    under_45_min_zones: tuple[Zone, ...] | None = None
    """Null before library version 1.21.0, when `duration_zones` had all of them."""
    from_45_to_119_min: float
    from_120_min: float
    lowest: Rpe
    position_weight: PositionWeight


class SportIncrease(Strict):
    percent: Percent
    or_minutes_if_larger: Minutes


class RunIncrease(Strict):
    percent: Percent
    or_minutes_if_smaller: Minutes


class NewSession(Strict):
    percent_of_average: Percent
    min_minutes: Minutes


class Limits(Strict):
    sport_increase: SportIncrease
    run_session_increase: RunIncrease
    new_sessions_per_week: Count
    new_session: NewSession
    new_session_strength_exempt: bool


class LongestSessions(Strict):
    swim_yards: Annotated[int, Field(gt=0)]
    bike_minutes: Minutes
    run_minutes: Minutes


class Phases(Strict):
    """The first and last week of each phase."""

    base: tuple[Week, Week]
    build: tuple[Week, Week]
    c_race: tuple[Week, Week]
    recovery_after_c: tuple[Week, Week]
    build_2: tuple[Week, Week]
    b_race: tuple[Week, Week]
    build_3: tuple[Week, Week]
    peak: tuple[Week, Week]
    taper: tuple[Week, Week]

    @model_validator(mode="after")
    def _no_gaps(self) -> "Phases":
        following = 1
        for name in type(self).model_fields:
            first, last = getattr(self, name)
            if first != following or last < first:
                raise ValueError(f"{name} must start in week {following}")
            following = last + 1
        if following != LAST_WEEK + 1:
            raise ValueError(f"the last phase must end in week {LAST_WEEK}")
        return self


class NoTestBefore(Strict):
    a: Count
    b: Count
    c: Count


class TestWeeks(Strict):
    bike: tuple[Week, ...]
    swim: tuple[Week, ...]
    run: tuple[Week, ...]

    @property
    def all(self) -> list[Week]:
        return [*self.bike, *self.swim, *self.run]


class Calendar(Strict):
    phases: Phases
    recovery_weeks: tuple[Week, ...]
    test_weeks: TestWeeks
    bike_test_min_weeks_since_last: Count
    no_test_weeks_before: NoTestBefore

    @model_validator(mode="after")
    def _possible(self) -> "Calendar":
        if set(self.recovery_weeks) & set(self.test_weeks.all):
            raise ValueError("no test may fall in a recovery week")
        if len(set(self.test_weeks.all)) < len(self.test_weeks.all):
            raise ValueError("only one test in a week")
        return self


class Milestone(Strict):
    """A row of the season. Sessions and minutes are for swim, bike, run and strength."""

    sessions: tuple[Count, Count, Count, Count]
    minutes: tuple[float, float, float, float]
    long_ride: Minutes
    long_run: Minutes


class Maintenance(Strict):
    swim: Count
    bike: Count
    run: Count


class Effort(Strict):
    yards: Annotated[int, Field(gt=0)]
    rpe: Rpe


class SustainedEffort(Strict):
    start: Effort
    end: Effort


class SwimEffort(Strict):
    target: Literal["rpe"]
    focus: tuple[Literal["distance", "drills", "sustained_effort"], ...]
    sustained_effort: SustainedEffort
    extra_time_from_ranking: bool


class BeforeFirstTest(Strict):
    run_easy: Literal["entered_easy_run_pace"]
    run_highest_zone: Zone


class RampTest(Strict):
    warmup_minutes: Minutes
    warmup_percent: Percent
    start_percent: Percent
    step_percent: Percent
    step_seconds: Annotated[int, Field(gt=0)]
    ftp_percent_of_best_minute: Percent
    cooldown_minutes: Minutes
    cooldown_percent: Percent


class RunTest(Strict):
    warmup_minutes: Minutes
    test_minutes: Minutes
    cooldown_minutes: Minutes
    threshold_pace: Literal["average_of_30_minutes"]
    threshold_hr: Literal["average_of_last_20_minutes"]


class SwimTest(Strict):
    warmup_yards: Annotated[int, Field(gt=0, multiple_of=25)] | None = None
    """At RPE 2. Null in rules from before version 1.11.0."""
    order_yards: tuple[Literal[400], Literal[200]]
    easy_minutes_between: Minutes
    threshold_pace: Literal["(time_400 - time_200) / 2"]
    used_for: tuple[Literal["progress", "race_time"], ...]


class RecoveryWeek(Strict):
    base: Percent
    build: Percent
    peak: Percent
    sessions: Literal["unchanged"]
    hard_sessions: Count


class Taper(Strict):
    percent: ByWeek[Percent]
    strength_sessions: ByWeek[Count]
    strength_whole_body: ByWeek[tuple[Strength, Strength]]
    strength_sets: Literal["half_rounded_up"]
    keep: tuple[Literal["sessions", "intensity"], ...]
    sessions_unchanged_until_week: Week
    long_sessions_in_race_week: bool

    @model_validator(mode="after")
    def _same_weeks(self) -> "Taper":
        if set(self.percent) != set(self.strength_sessions):
            raise ValueError("percent and strength_sessions must cover the same weeks")
        if set(self.strength_whole_body) != {week for week, count in self.strength_sessions.items() if count}:
            raise ValueError("strength_whole_body must cover every week with strength")
        return self


class EasierDays(Strict):
    days: Count


class HardPerWeek(Strict):
    weeks_1_to_8: Count
    weeks_9_to_12: Count
    weeks_13_to_16: Count
    build_and_peak: Count
    recovery: Count
    taper: Count


class HardPerSport(Strict):
    swim: Count
    bike: Count
    run: Count


class HardSessions(Strict):
    max_per_week: HardPerWeek
    max_per_sport: HardPerSport
    min_easy_share_percent: Annotated[float, Field(ge=0, le=100)]
    same_sport_on_consecutive_days: bool


Slot = Literal[
    "swim_1", "swim_2", "bike_hard", "bike_3_easy", "run_hard", "run_3_easy", "upper_body", "upper_body_2",
    "upper_body_from_week_19",  # its name before library version 1.10.0, which stored plans still use
    "lower_body", "long_ride_or_brick", "long_run",
]  # fmt: skip


class Day(Strict):
    morning: Slot | None = None
    evening: Slot | None = None


type Weekday = Literal["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"]


class WeekLayout(Strict):
    monday: Day = Day()
    tuesday: Day = Day()
    wednesday: Day = Day()
    thursday: Day = Day()
    friday: Day = Day()
    saturday: Day = Day()
    sunday: Day = Day()
    single_strength_session: Weekday
    brick_run: Literal["replaces_run_3"]


class EasyMinutes(Strict):
    run: Minutes
    bike: Minutes


class SessionLengths(Strict):
    between_milestones: Literal["even_steps"]
    hard_sessions_first: bool
    easy_sessions: Literal["split_the_rest_evenly"]
    easy_min_minutes: EasyMinutes
    rounding: Literal["down_to_whole_minutes"]


class AddingSessions(Strict):
    week: ByWeek[Literal["strength_1", "strength_2", "strength_3", "swim_2", "bike_3", "run_3"]]
    single_strength_rotation: tuple[Strength, ...]
    strength_volume: Literal["all_exercises_sets_and_reps"]


class LevelStart(Strict):
    """Where a level starts (P50). Sessions and minutes of week 1 are for swim, bike, run and strength."""

    sessions: tuple[Count, Count, Count, Count]
    minutes: tuple[float, float, float, float]
    adding: ByWeek[Literal["strength_1", "strength_2", "strength_3", "swim_2", "bike_2", "bike_3", "run_2", "run_3"]]
    increase_percent: Annotated[float, Field(gt=0, le=100)]
    new_session_every_weeks: Annotated[int, Field(ge=1)]
    easy_weeks_at_start: Count


class Levels(Strict):
    beginner: LevelStart
    advanced: LevelStart


class RaceDistance(Strict):
    """The highest week and longest sessions of a distance (P49). Sessions are for swim, bike and run."""

    race_bike_km: Annotated[float, Field(gt=0)]
    hours: Annotated[float, Field(gt=0, le=20)]
    sessions: tuple[Count, Count, Count]
    strength_at_most: Count
    longest: LongestSessions
    least_weeks: Week


class RaceDistances(Strict):
    sprint: RaceDistance
    olympic: RaceDistance
    half: RaceDistance
    full: RaceDistance


class StrengthDays(Strict):
    single: Literal["whole_body"]
    single_sets: Literal["half_rounded_up"]
    single_rotation: Annotated[tuple[tuple[Strength, Strength], ...], Field(min_length=1)]


class ShorterWeekend(Strict):
    monday_moves_to: Weekday


class RestDays(Strict):
    weekend_is_shorter: ShorterWeekend
    beginner: WeekLayout


Month = Annotated[int, Field(ge=1, le=12)]


class Winter(Strict):
    """The first and last month of winter, in each hemisphere."""

    north: tuple[Month, Month]
    south: tuple[Month, Month]


class RaceWithoutDate(Strict):
    hard_work: Literal["after_longest_sessions"]


class NoRace(Strict):
    distance: Literal["sprint", "olympic", "half", "full"]
    increase: Literal["beginner"]


class WithoutDate(Strict):
    repeat_weeks: tuple[Week, Week]
    race_without_date: RaceWithoutDate
    no_race: NoRace


class FirstTest(Strict):
    """The app runs this test. The rule is here so that its numbers are in one place only."""

    start_watts: Annotated[int, Field(gt=0)]
    add_watts: Annotated[int, Field(gt=0)]
    most_watts: Annotated[int, Field(gt=0)]


class ByFeel(Strict):
    start_watts: Annotated[int, Field(gt=0)]
    step_watts: Annotated[int, Field(gt=0)]
    most_watts: Annotated[int, Field(gt=0)]


class WithoutValues(Strict):
    """What applies while a value is unknown (P55)."""

    pool_pace_s_per_100yd: Annotated[float, Field(gt=0)]
    gentle_test: FirstTest
    standard_test: FirstTest
    by_feel: ByFeel
    beginner_first_test_after_weeks: Annotated[int, Field(ge=1)]


class AfterDistance(Strict):
    """The days without training, or without a run, count from the day after the race."""

    no_training_days: Count
    no_run_days: Count
    percent: Annotated[tuple[Percent, ...], Field(min_length=1)]


class Between(Strict):
    bike_hard: str
    run_hard: str
    recovery_every_weeks: Annotated[int, Field(ge=2)]


class CloseRace(Strict):
    weeks: Annotated[int, Field(ge=1)]
    taper_weeks: Annotated[int, Field(ge=1, le=4)]


class AfterRace(Strict):
    """The recovery after an A race (P56)."""

    sprint: AfterDistance
    olympic: AfterDistance
    half: AfterDistance
    full: AfterDistance
    strength: tuple[Literal["none"], Literal["half_sets"]]
    start_percent: Percent
    ftp_test: Literal["first_normal_week"]
    between: Between
    close_race: CloseRace


class ShortBricks(Strict):
    """Bricks for the short distances (P57)."""

    workout: str
    sprint: tuple[Minutes, Minutes]
    olympic: tuple[Minutes, Minutes]
    run_keeps: Minutes


class Metric(Strict):
    """Swims in meters (P58)."""

    swim_round_m: Annotated[int, Field(gt=0, multiple_of=25)]
    drill_m: Literal[25]


class Harder(Strict):
    difference: Annotated[float, Field(gt=0)]
    shorter_percent: Percent


class EasierInARow(Strict):
    difference: Annotated[float, Field(gt=0)]
    in_a_row: Annotated[int, Field(ge=1)]


class SettlingIn(Strict):
    """The careful first weeks of a new user (P59)."""

    weeks: Annotated[int, Field(ge=1, le=4)]
    start_percent: Percent
    harder: Harder
    much_harder: Harder
    easier: EasierInARow
    ftp_from_percent: Annotated[float, Field(ge=50, le=100)]


class OpenWater(Strict):
    day: Literal["saturday", "sunday"]
    """Only on weekends (CAL-14)."""
    after: Literal["long_run", "long_ride_or_brick"]
    replaces: Literal["swim_1", "swim_2"]


class Outdoors(Strict):
    outdoor_long_ride_weeks: tuple[Week, ...]
    race_week_rides: Literal["indoor", "outdoor"]
    open_water_weeks: tuple[Week, ...]
    open_water: OpenWater


class Distances(Strict):
    swim_yards: Annotated[float, Field(gt=0)]
    bike_miles: Annotated[float, Field(gt=0)]
    run_miles: Annotated[float, Field(gt=0)]


def _from_to(value: tuple[float, float]) -> tuple[float, float]:
    if not 0 <= value[0] < value[1]:
        raise ValueError("not a range")
    return value


class RaceTime(Strict):
    endurance_exponent: Annotated[float, Field(ge=1, le=1.5)]
    swim_threshold_distance_yards: Annotated[float, Field(gt=0)]
    run_threshold_minutes: Minutes
    run_after_bike_percent_slower: Annotated[float, Field(ge=0, le=100)]
    bike_percent_of_ftp: Percent
    cda_m2: Annotated[float, Field(gt=0, lt=1)]
    rolling_resistance: Annotated[float, Field(gt=0, lt=0.1)]
    drivetrain_loss_percent: Annotated[float, Field(ge=0, lt=100)]
    air_density_kg_m3: Annotated[float, Field(gt=0.5, lt=2)]
    bike_and_gear_kg: Annotated[float, Field(gt=0)]
    distances: Distances


class PoorConditions(Strict):
    fitness_percent_lower: Annotated[float, Field(ge=0, lt=100)]
    bike_power_percent_lower: Annotated[float, Field(ge=0, lt=100)]
    run_percent_slower: Annotated[float, Field(ge=0, le=100)]


class TimeRanking(Strict):
    score: Literal["minutes_saved_by_1_percent_better_threshold / weekly_hours_now"]


class BikeEffort(Strict):
    miles: Annotated[tuple[float, float], AfterValidator(_from_to)]
    percent_of_ftp: Percent


class ShorterBike(Strict):
    share_percent: Annotated[float, Field(gt=0, le=100)]
    efforts: Annotated[tuple[BikeEffort, ...], Field(min_length=1)]


class RaceCorrection(Strict):
    newest_races: Annotated[int, Field(ge=1, le=20)]
    months: Annotated[int, Field(ge=1)]
    largest_percent: Annotated[float, Field(gt=0, lt=100)]
    bike_distance_percent_apart: Annotated[float, Field(ge=0, lt=100)]
    shorter_bike: ShorterBike


class PaceBeforeTest(Strict):
    easy_run_percent_of_threshold: Annotated[float, Field(ge=100, le=200)]
    swim: Literal["pool_pace_is_threshold_pace"]


class PoolPace(Strict):
    seconds_per_100yd_over_threshold: Annotated[float, Field(ge=0, le=60)]


class MaxHrEstimate(Strict):
    base: Annotated[float, Field(gt=0)]
    per_year_of_age: Annotated[float, Field(gt=0)]


class BikeLthrEstimate(Strict):
    bpm_below_run: Annotated[int, Field(gt=0)]


Schedule = Annotated[ByWeek[str], Field(min_length=1)]


class Workouts(Strict):
    """Library workouts. An unlisted week of a hard slot has an easy one."""

    bike_hard: Schedule
    run_hard: Schedule
    long_ride: Schedule
    """A week that isn't listed has a steady ride."""
    swim_1: Schedule
    """Each workout applies from its week on."""
    swim_2: Schedule
    sustained_effort_max_rpe: Rpe
    race_effort_from_week: Week


class Progression(Strict):
    start: Literal["shortest_and_lowest"]
    block_minutes: Minutes
    then_percent_of_ftp: Percent


class EasyRides(Strict):
    easy: Percent
    race_effort: Percent


class RaceWeeks(Strict):
    race_replaces: Literal["long_run"]
    day_after: Literal["rest"]
    other_sessions: Literal["recovery_length_and_easy"]
    hard_sessions: Count


class PlannedSession(Strict):
    workout: str
    minutes: Minutes


class RaceWeek(Strict):
    """A day that isn't listed is free."""

    tuesday: PlannedSession
    wednesday: PlannedSession
    thursday: PlannedSession
    friday: PlannedSession


class Tests(Strict):
    replace: Literal["slot_workout"]
    count_as_hard: bool
    run_limit_exempt_weeks: tuple[Week, ...]
    long_run_shortened_to_keep_total: bool
    third_strength_session_until_week: Week


def _every_rpe(values: dict[int, float]) -> dict[int, float]:
    if sorted(values) != list(range(1, 11)):
        raise ValueError("every RPE from 1 to 10 needs a value")
    return _in_order(values)


Stress = Annotated[dict[int, Annotated[float, Field(gt=0)]], AfterValidator(_every_rpe)]


class ExtraStep(Strict):
    times_planned_step: Annotated[float, Field(ge=1, le=2)]


class Warnings(Strict):
    no_extra: Annotated[int, Field(ge=1, le=6)]
    hold_all: Annotated[int, Field(ge=1, le=6)]
    recovery_week_after_weeks_of_hold: Annotated[int, Field(ge=1)]

    @model_validator(mode="after")
    def _rising(self) -> "Warnings":
        if self.no_extra >= self.hold_all:
            raise ValueError("holding every sport must need more warnings than adding nothing extra")
        return self


class Signals(Strict):
    rpe_above_expected: Annotated[float, Field(gt=0)]
    readiness_points_below_28_days: Percent
    easy_hr_percent_above_28_days: Percent
    failed_exercises_percent: Percent
    done_percent_below: Percent
    weight_percent_lost_in_week: Percent
    least_readings: Annotated[int, Field(ge=1, le=7)]
    warnings: Warnings


class WeeklyTable(Strict):
    difference: Annotated[float, Field(gt=0)]
    cut_after_workouts: Annotated[int, Field(ge=2)]
    cut_percent: Percent


class SimilarHeartRate(Strict):
    run_pace_s_per_mi: Annotated[float, Field(gt=0)]
    ride_power_percent: Percent
    earlier_days: Annotated[int, Field(ge=7)]
    least_in_week: Annotated[int, Field(ge=1)]
    least_earlier: Annotated[int, Field(ge=1)]
    longest_times: Annotated[float, Field(ge=1)]


class FtpSteps(Strict):
    easier_rides: Annotated[int, Field(ge=1)]
    failed_rides: Annotated[int, Field(ge=1)]
    percent: Percent
    above_last_watts_percent: Percent
    shorter_percent: Percent


class EasyRunPace(Strict):
    days: Annotated[int, Field(ge=7)]
    least_runs: Annotated[int, Field(ge=1)]
    least_difference_s_per_mi: Annotated[float, Field(gt=0)]


class Injury(Strict):
    """Limits for injuries. Ratings go from 0 to 10."""

    other_sport_from: Annotated[int, Field(ge=0, le=10)]
    other_sport_locations: tuple[Literal["foot", "knee", "hip", "back", "shoulder", "other"], ...]
    rising_over_runs: Annotated[int, Field(ge=2)]
    healed_at_most: Annotated[int, Field(ge=0, le=10)]
    healed_days: Annotated[int, Field(ge=1)]
    advice_after_days: Annotated[int, Field(ge=1)]
    run_test_weeks: Annotated[int, Field(ge=1)]


class MediumBreak(Strict):
    volume_percent: Annotated[tuple[Percent, ...], Field(min_length=1)]
    stage_share: Annotated[float, Field(gt=0, le=1)]


class LongBreak(MediumBreak):
    stage_max_weeks: Annotated[int, Field(ge=1)]


class MediumStrengthBreak(Strict):
    lighter_percent: Percent
    fewer_sets: Annotated[int, Field(ge=1)]


class LongStrengthBreak(Strict):
    lighter_percent: Percent
    sets_percent: Percent


class StrengthBreak(Strict):
    from_days: Annotated[int, Field(ge=1)]
    medium: MediumStrengthBreak
    long: LongStrengthBreak
    weeks: Annotated[int, Field(ge=1)]


class Restart(Strict):
    below_percent: Percent
    weeks: Annotated[int, Field(ge=1)]


class Break(Strict):
    full_volume_days: Annotated[int, Field(ge=1)]
    long_after_days: Annotated[int, Field(ge=1)]
    medium: MediumBreak
    long: LongBreak
    hard_from_volume_percent: Percent
    slower_percent_from_days: ByWeek[Percent]
    """By the number of days of the break."""
    strength: StrengthBreak
    restart: Restart


class Notable(Strict):
    easy_hr_percent_above_similar: Percent
    missed: tuple[Literal["long", "test"], ...]


class Stall(Strict):
    weeks: Annotated[int, Field(ge=1)]
    flat_metrics: Annotated[int, Field(ge=1, le=4)]
    flat_below_percent: Percent
    least_done_percent: Percent
    again_after_weeks: Annotated[int, Field(ge=1)]
    least_workouts: Annotated[int, Field(ge=1)]
    """In each of the two periods. The strength score needs one value in each."""
    swim_rpe_apart: Annotated[int, Field(ge=0)]


class CutIf(Strict):
    waist_percent_up: Percent
    in_weeks: Annotated[int, Field(ge=1)]
    more_than_strength_score: bool
    readings_at_each_end: Annotated[int, Field(ge=1)]


class StopCutIf(Strict):
    strength_score_percent_down: Percent
    recovery_warning_weeks: Annotated[int, Field(ge=1)]


class WeightPhases(Strict):
    """In % of body weight a week, unless the name says otherwise."""

    trend_days: Annotated[int, Field(ge=7)]
    off_target: Percent
    gain_at_most: Percent
    cut_at_most: Percent
    cut_weeks: tuple[Annotated[int, Field(ge=1)], Annotated[int, Field(ge=1)]]
    """The shortest and the longest cut."""
    switch_after_weeks: Annotated[int, Field(ge=1)]
    hold_from_week: Week
    cut_if: CutIf
    stop_cut_if: StopCutIf

    @model_validator(mode="after")
    def _in_order(self) -> "WeightPhases":
        if self.cut_weeks[0] > self.cut_weeks[1]:
            raise ValueError("the shortest cut is longer than the longest")
        return self


class RaceTargets(Strict):
    share_of_progress_percent: Percent
    most_percent_faster: Percent


class MonthlyReview(Strict):
    follows_late_logs_days: Annotated[int, Field(ge=0, le=27)]
    short_weeks: Annotated[int, Field(ge=1)] = 4
    long_weeks: Annotated[int, Field(ge=1)] = 12
    day_of_month: Annotated[int, Field(ge=1, le=28)] | None = None
    """Only in files from before 1.17.0, when the review was made on the 1st."""


class EquipmentChecks(Strict):
    shoe_from_percent: Percent
    shoe_every_miles: Annotated[float, Field(gt=0)]
    bike_from_miles: Annotated[float, Field(gt=0)]
    bike_every_miles: Annotated[float, Field(gt=0)]
    chain_replace_percent: Annotated[float, Field(gt=0, le=1)]


class TimeShift(Strict):
    every_weeks: Annotated[int, Field(ge=1)]
    lead_percent: Percent
    moved_percent: Percent
    max_minutes: Minutes
    max_percent_from_milestones: Percent
    run_max_injury: Annotated[int, Field(ge=0, le=10)]


class StrengthStep(Strict):
    weight_lb: Annotated[float, Field(gt=0)]
    weight_kg: Annotated[float, Field(gt=0)] | None = None
    """Null before version 1.20.0, like the next two."""
    light_weight_kg: Annotated[float, Field(gt=0)] | None = None
    light_below_kg: Annotated[float, Field(gt=0)] | None = None
    hold_s: Annotated[int, Field(ge=1)]
    reps_percent: Percent


class SkippedOften(Strict):
    weeks: Annotated[int, Field(ge=1)]
    of_last: Annotated[int, Field(ge=1)]


class StrengthSteps(Strict):
    step: StrengthStep
    max_reps: Annotated[int, Field(ge=1)]
    near_miss_reps: Annotated[int, Field(ge=0)]
    near_miss_hold_s: Annotated[int, Field(ge=0)]
    failed_weeks: Annotated[int, Field(ge=1)]
    skipped_often: SkippedOften


class OneOfEach(Strict):
    at_least: Literal[1]
    least_sets: Annotated[int, Field(ge=1)]
    """Sets of each exercise, when strength has to fit into a short time."""


class YearAhead(Strict):
    weeks: Annotated[int, Field(ge=1, le=104)]


class LeastWeeks(Strict):
    sprint: Annotated[int, Field(ge=1)]
    olympic: Annotated[int, Field(ge=1)]
    half: Annotated[int, Field(ge=1)]
    full: Annotated[int, Field(ge=1)]


class Advice(Strict):
    beginner_least_weeks: LeastWeeks
    least_time_percent: Percent


class LevelMonths(Strict):
    beginner: Annotated[int, Field(ge=1)]
    intermediate: Annotated[int, Field(ge=1)]


class LevelUp(Strict):
    months: LevelMonths
    """By the current level."""
    trained_percent: Percent
    missed_weeks: Annotated[int, Field(ge=0, le=4)]
    new_session_every_weeks: Annotated[int, Field(ge=1)]


class Rule[Values](Strict):
    status: Literal["decided"]
    """A rule still marked `proposed` makes the whole file invalid, because it may not be used."""
    requirements: Annotated[tuple[str, ...], Field(min_length=1)]
    evidence: str
    unit: str | None = None
    values: Values


class Rules(Strict):
    """Every rule by its ID in the file."""

    model_config = ConfigDict(serialize_by_alias=True)

    zones_bike: Annotated[Rule[BikeZones], Field(alias="ZONES-BIKE")]
    rpe_base: Annotated[Rule[RpeBase], Field(alias="RPE-BASE")]
    stress_per_hour: Annotated[Rule[Stress], Field(alias="STRESS-PER-HOUR")]
    limits: Annotated[Rule[Limits], Field(alias="LIMITS")]
    longest_sessions: Annotated[Rule[LongestSessions], Field(alias="LONGEST-SESSIONS")]
    calendar: Annotated[Rule[Calendar], Field(alias="CALENDAR")]
    milestones: Annotated[Rule[Annotated[ByWeek[Milestone], Field(min_length=2)]], Field(alias="MILESTONES")]
    maintenance: Annotated[Rule[Maintenance], Field(alias="MAINTENANCE")]
    zones_run: Annotated[Rule[PaceZones], Field(alias="P1-ZONES-RUN")]
    swim_effort: Annotated[Rule[SwimEffort], Field(alias="P2-SWIM-EFFORT")]
    before_first_test: Annotated[Rule[BeforeFirstTest], Field(alias="P3-BEFORE-FIRST-TEST")]
    test_bike: Annotated[Rule[RampTest], Field(alias="P4-TEST-BIKE")]
    test_run: Annotated[Rule[RunTest], Field(alias="P5-TEST-RUN")]
    test_swim: Annotated[Rule[SwimTest], Field(alias="P6-TEST-SWIM")]
    recovery_week: Annotated[Rule[RecoveryWeek], Field(alias="P7-RECOVERY-WEEK")]
    taper: Annotated[Rule[Taper], Field(alias="P8-TAPER")]
    race_weeks: Annotated[Rule[ByWeek[Percent]], Field(alias="P9-RACE-WEEKS")]
    easier_days_b_race: Annotated[Rule[EasierDays], Field(alias="P10-EASIER-DAYS-B-RACE")]
    hard_sessions: Annotated[Rule[HardSessions], Field(alias="P11-HARD-SESSIONS")]
    week_layout: Annotated[Rule[WeekLayout], Field(alias="P12-WEEK-LAYOUT")]
    session_lengths: Annotated[Rule[SessionLengths], Field(alias="P13-SESSION-LENGTHS")]
    adding_sessions: Annotated[Rule[AddingSessions], Field(alias="P14-ADDING-SESSIONS")]
    outdoors: Annotated[Rule[Outdoors], Field(alias="P15-OUTDOORS")]
    race_time: Annotated[Rule[RaceTime], Field(alias="P17-RACE-TIME")]
    poor_conditions: Annotated[Rule[PoorConditions], Field(alias="P18-POOR-CONDITIONS")]
    time_ranking: Annotated[Rule[TimeRanking], Field(alias="P19-TIME-RANKING")]
    workouts: Annotated[Rule[Workouts], Field(alias="P20-WORKOUTS")]
    progression: Annotated[Rule[Progression], Field(alias="P21-PROGRESSION")]
    easy_rides: Annotated[Rule[EasyRides], Field(alias="P22-EASY-RIDES")]
    bricks: Annotated[Rule[Schedule], Field(alias="P23-BRICKS")]
    b_and_c_race_weeks: Annotated[Rule[RaceWeeks], Field(alias="P24-B-AND-C-RACE-WEEKS")]
    race_week: Annotated[Rule[RaceWeek], Field(alias="P25-RACE-WEEK")]
    tests: Annotated[Rule[Tests], Field(alias="P26-TESTS")]
    race_correction: Annotated[Rule[RaceCorrection], Field(alias="P27-RACE-CORRECTION")]
    pace_before_test: Annotated[Rule[PaceBeforeTest], Field(alias="P28-PACE-BEFORE-TEST")]
    zones_bike_hr: Annotated[Rule[HeartRateZones] | None, Field(alias="P29-ZONES-BIKE-HR")] = None
    """Null in a library stored before version 1.8.0, which plans of that time still use."""
    pool_pace: Annotated[Rule[PoolPace] | None, Field(alias="P30-POOL-PACE")] = None
    """Null before version 1.9.0, like the next one."""
    max_hr_estimate: Annotated[Rule[MaxHrEstimate] | None, Field(alias="P31-MAX-HR-ESTIMATE")] = None
    bike_lthr_estimate: Annotated[Rule[BikeLthrEstimate] | None, Field(alias="P32-BIKE-LTHR-ESTIMATE")] = None
    extra_step: Annotated[Rule[ExtraStep] | None, Field(alias="P33-EXTRA-STEP")] = None
    """Null before version 1.13.0, like the next four."""
    signals: Annotated[Rule[Signals] | None, Field(alias="P34-SIGNALS")] = None
    time_shift: Annotated[Rule[TimeShift] | None, Field(alias="P35-TIME-SHIFT")] = None
    strength: Annotated[Rule[StrengthSteps] | None, Field(alias="P36-STRENGTH")] = None
    weekly_table: Annotated[Rule[WeeklyTable] | None, Field(alias="P37-WEEKLY-TABLE")] = None
    similar_hr: Annotated[Rule[SimilarHeartRate] | None, Field(alias="P38-SIMILAR-HR")] = None
    """Null before version 1.14.0, like the next two."""
    ftp_steps: Annotated[Rule[FtpSteps] | None, Field(alias="P39-FTP")] = None
    easy_run_pace: Annotated[Rule[EasyRunPace] | None, Field(alias="P40-EASY-RUN-PACE")] = None
    injury: Annotated[Rule[Injury] | None, Field(alias="P41-INJURY")] = None
    """Null before version 1.15.0, like the next one."""
    breaks: Annotated[Rule[Break] | None, Field(alias="P42-BREAK")] = None
    notable: Annotated[Rule[Notable] | None, Field(alias="P43-NOTABLE")] = None
    """Null before version 1.16.0, like the next four."""
    stall: Annotated[Rule[Stall] | None, Field(alias="P44-STALL")] = None
    weight_phases: Annotated[Rule[WeightPhases] | None, Field(alias="P45-WEIGHT-PHASES")] = None
    race_targets: Annotated[Rule[RaceTargets] | None, Field(alias="P46-RACE-TARGETS")] = None
    monthly_review: Annotated[Rule[MonthlyReview] | None, Field(alias="P47-MONTHLY-REVIEW")] = None
    equipment: Annotated[Rule[EquipmentChecks] | None, Field(alias="P48-EQUIPMENT")] = None
    """Null before version 1.17.0."""
    distances: Annotated[Rule[RaceDistances] | None, Field(alias="P49-DISTANCES")] = None
    """Null before version 1.18.0, like the next five."""
    levels: Annotated[Rule[Levels] | None, Field(alias="P50-LEVELS")] = None
    strength_days: Annotated[Rule[StrengthDays] | None, Field(alias="P51-STRENGTH-DAYS")] = None
    rest_days: Annotated[Rule[RestDays] | None, Field(alias="P52-REST-DAYS")] = None
    winter: Annotated[Rule[Winter] | None, Field(alias="P53-WINTER")] = None
    without_date: Annotated[Rule[WithoutDate] | None, Field(alias="P54-WITHOUT-DATE")] = None
    without_values: Annotated[Rule[WithoutValues] | None, Field(alias="P55-WITHOUT-VALUES")] = None
    """Null before version 1.19.0."""
    after_race: Annotated[Rule[AfterRace] | None, Field(alias="P56-AFTER-RACE")] = None
    """Null before version 1.20.0, like the next two."""
    short_bricks: Annotated[Rule[ShortBricks] | None, Field(alias="P57-SHORT-BRICKS")] = None
    metric: Annotated[Rule[Metric] | None, Field(alias="P58-METRIC")] = None
    settling_in: Annotated[Rule[SettlingIn] | None, Field(alias="P59-SETTLING-IN")] = None
    """Null before version 1.22.0."""
    one_of_each: Annotated[Rule[OneOfEach] | None, Field(alias="P60-ONE-OF-EACH")] = None
    """Null before version 1.23.0, like the next three."""
    year_ahead: Annotated[Rule[YearAhead] | None, Field(alias="P61-YEAR-AHEAD")] = None
    advice: Annotated[Rule[Advice] | None, Field(alias="P62-ADVICE")] = None
    level_up: Annotated[Rule[LevelUp] | None, Field(alias="P63-LEVEL-UP")] = None
