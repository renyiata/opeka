"""What a device may send for each type of record."""

from collections.abc import Iterable
from datetime import date, datetime
from typing import Annotated, Any, ClassVar, Literal, Self
from uuid import UUID

from pydantic import AfterValidator, AwareDatetime, BaseModel, ConfigDict, Field, TypeAdapter, model_validator

from opeka.shape import DISTANCES, LEVELS

COMPLETED_WORKOUT = "completed_workout"
CUSTOM_WORKOUT = "custom_workout"
INJURY_ILLNESS = "injury_illness"
INJURY_CHECK = "injury_check"
EXERCISE = "exercise"
BODY_WEIGHT = "body_weight"
SLEEP_SCORE = "sleep_score"
TRAINING_READINESS = "training_readiness"
PLAN_CHANGE = "plan_change"
USER_STAT = "user_stat"
WEIGHT_PHASE = "weight_phase"
RACE = "race"
TRAINING_WEEK = "training_week"
EQUIPMENT = "equipment"
SERIES = "series"
CONFLICT = "conflict"

_aware = TypeAdapter(AwareDatetime)


def _canonical_uuid(value: str) -> str:
    if str(UUID(value)) != value:
        raise ValueError("not a lowercase UUID")
    return value


def _utc(value: str) -> str:
    offset = _aware.validate_python(datetime.fromisoformat(value)).utcoffset()
    if offset:
        raise ValueError("not in UTC")
    return value


def _day(value: str) -> str:
    if date.fromisoformat(value).isoformat() != value:
        raise ValueError("not a date like 2027-01-31")
    return value


def _storable(value: str) -> str:
    """JSON can hold half of a character pair, which SQLite can't store. It would fail again on every sync."""
    value.encode()
    return value


Id = Annotated[str, AfterValidator(_canonical_uuid)]
UtcTime = Annotated[str, Field(max_length=40), AfterValidator(_utc)]
Day = Annotated[str, AfterValidator(_day)]
Count = Annotated[int, Field(ge=0, lt=2**53)]
Text = Annotated[str, AfterValidator(_storable)]
Length = Annotated[float, Field(ge=0, lt=1e9, allow_inf_nan=False)]
Rpe = Annotated[int, Field(ge=1, le=10)]
Name = Annotated[Text, Field(min_length=1, max_length=100)]
Weight = Annotated[float, Field(ge=0, lt=10_000, allow_inf_nan=False)]
"""The weight as it was entered, in the unit beside it, so 135 lb never becomes 134.9."""
Unit = Literal["lb", "kg"]
ExerciseKind = Literal["weight", "bodyweight", "timed"]
"""Reps with a weight, reps without one, or a hold for a time."""


class SetDone(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    reps: Count | None = None
    hold_s: Count | None = None
    weight: Weight | None = None
    done: bool
    """A set without a tick was not attempted (STR-15)."""


class ExerciseDone(BaseModel):
    """One exercise of a logged strength workout, with a copy of what it was then (SYS-5)."""

    model_config = ConfigDict(extra="forbid", strict=True)

    exercise_id: Id
    name: Name
    kind: ExerciseKind
    per_side: bool
    target_sets: Count
    target_reps: Count | None = None
    target_hold_s: Count | None = None
    target_weight: Weight | None = None
    weight_unit: Unit | None = None
    instead_of: Id | None = None
    """The exercise it replaced that day (STR-6)."""
    skipped: bool = False
    lower: bool = False
    """The exercise is for the lower body, whose stress counts double (STR-20)."""
    sets: Annotated[list[SetDone], Field(max_length=99)]


_exercises_done = TypeAdapter(list[ExerciseDone])


def _sets(value: str) -> str:
    _exercises_done.validate_json(value)
    return value


Sets = Annotated[Text, AfterValidator(_sets)]

FUEL = frozenset({"carbs_g", "fluids_ml", "sodium_mg", "fuel_notes"})
HEART_RATES = frozenset({"avg_hr", "max_hr"})
ANSWERS = (
    FUEL
    | HEART_RATES
    | {
        "rpe",
        "rpe_reason",
        "rpe_confirmed",
        "reason_needed",
        "notes",
        "end_reason",
        "deleted",
    }
)
"""All that can change after a ride was recorded (LOG-3, LOG-9)."""
DETAILS = frozenset(
    {"duration_s", "distance_m", "elevation_m", "heat", "water", "sets_json", "shoe_id", "duration_estimated"}
)
ENTERED = ANSWERS | DETAILS | {"sport", "local_date", "status"}
"""All that can change if the workout was entered by hand."""
RIDE_FACTS = frozenset({"workout_id", "workout_version", "workout_json", "ftp_used", "workout_ms", "sample_count"})


class Event(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    id: Id
    t_ms: Count
    type: Name
    data_json: Text


class Fields(BaseModel):
    """A field that is left out is not mentioned. That differs from null, which means blank."""

    model_config = ConfigDict(extra="forbid", strict=True)
    never_blank: ClassVar[tuple[str, ...]] = ()

    deleted: bool = False

    @model_validator(mode="after")
    def _required_fields_are_never_blank(self) -> Self:
        for name in self.never_blank:
            if name in self.model_fields_set and getattr(self, name) is None:
                raise ValueError(f"{name} can't be blank")
        return self

    def _need(self, names: Iterable[str]) -> None:
        if set(names) - self.model_fields_set:
            raise ValueError("fields are missing")

    def sent(self) -> dict[str, Any]:
        return self.model_dump(exclude_unset=True)


class WorkoutFields(Fields):
    never_blank = ("source", "sport", "status")

    source: Literal["recorded", "manual"] | None = None
    sport: Literal["swim", "run", "outdoor_bike", "indoor_bike", "strength"] | None = None
    local_date: Day | None = None
    started_at: UtcTime | None = None
    ended_at: UtcTime | None = None
    status: Literal["completed", "partial"] | None = None
    end_reason: Literal["too_hard", "pain", "illness", "time", "equipment"] | None = None
    rpe: Rpe | None = None
    rpe_reason: Literal["injury", "illness", "weather", "stress", "difficulty", "other"] | None = None
    rpe_confirmed: bool | None = None
    reason_needed: bool | None = None
    # The app takes up to three digits.
    avg_hr: Annotated[int, Field(ge=1, le=999)] | None = None
    max_hr: Annotated[int, Field(ge=1, le=999)] | None = None
    notes: Text | None = None
    duration_s: Annotated[Count, Field(ge=1)] | None = None
    duration_estimated: bool | None = None
    """The planned time, saved as it was filled in (LOG-2)."""
    distance_m: Length | None = None
    elevation_m: Length | None = None
    heat: Literal["cool", "warm", "hot"] | None = None
    water: Literal["pool", "open_water"] | None = None
    shoe_id: Id | None = None
    """The shoes of a run (GEAR-2). Null means other shoes."""
    sets_json: Sets | None = None
    """The exercises of a strength workout. They travel with it, so it never arrives without them."""
    carbs_g: Count | None = None
    fluids_ml: Count | None = None
    sodium_mg: Count | None = None
    fuel_notes: Text | None = None
    plan_id: Id | None = None
    plan_json: Text | None = None
    workout_id: Name | None = None
    workout_version: Count | None = None
    workout_json: Text | None = None
    ftp_used: Annotated[int, Field(ge=1, lt=2**53)] | None = None
    workout_ms: Count | None = None
    sample_count: Count | None = None


class WholeWorkout(WorkoutFields):
    """Enough to create the record."""

    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(("source", "sport", "status"))
        if self.source == "recorded":
            # A ride without samples has no workout_ms, but the field must still be there.
            needed = RIDE_FACTS | {"started_at", "ended_at"}
            self._need(needed)
            if any(getattr(self, name) is None for name in needed - {"workout_ms"}):
                raise ValueError("a recorded ride needs all its facts")
            if DETAILS & self.model_fields_set:
                raise ValueError("only a workout logged by hand has these fields")
        else:
            if self.local_date is None or self.duration_s is None:
                raise ValueError("a workout logged by hand needs its day and duration")
            if (RIDE_FACTS | {"started_at", "ended_at"}) & self.model_fields_set:
                raise ValueError("only a recorded ride has these facts")
            if self.sets_json is not None and self.sport != "strength":
                raise ValueError("only a strength workout has sets")
        return self


class CustomFields(Fields):
    never_blank = ("local_date", "sport", "name", "duration_s")

    local_date: Day | None = None
    sport: Literal["swim", "run", "outdoor_bike", "indoor_bike", "strength"] | None = None
    name: Name | None = None
    duration_s: Annotated[Count, Field(ge=1)] | None = None
    # The average over the sets of a strength workout is rarely a whole number (STR-17).
    target_rpe: Annotated[float, Field(ge=1, le=10)] | None = None
    workout_json: Text | None = None
    template_json: Text | None = None
    replaces_id: Id | None = None
    # The distance of a swim or run that was entered by distance (CUST-7). The duration is set too.
    distance_m: Length | None = None


class WholeCustom(CustomFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        # The steps of an indoor ride give its effort. For other sports the user has to enter it (CUST-7). A test from a
        # template has no expected effort.
        effort = self.workout_json if self.sport == "indoor_bike" else self.target_rpe
        if effort is None and self.template_json is None:
            raise ValueError("the effort is missing")
        return self


NOT_FOR = {
    "injury": {"end_date", "fever"},
    "illness": {"location", "side", "severity"},
    "travel": {"location", "side", "severity", "notes", "fever", "cleared_on", "not_cleared_on"},
}
"""An illness ends on the day the user is well again (LOG-4)."""


class InjuryFields(Fields):
    never_blank = ("kind", "start_date")

    kind: Literal["injury", "illness", "travel"] | None = None
    start_date: Day | None = None
    end_date: Day | None = None
    location: Literal["foot", "knee", "hip", "back", "shoulder", "other"] | None = None
    side: Literal["left", "right", "both"] | None = None
    severity: Annotated[int, Field(ge=0, le=10)] | None = None
    notes: Text | None = None
    workout_id: Id | None = None
    fever: bool | None = None
    cleared_on: Day | None = None
    not_cleared_on: Day | None = None


class CheckFields(Fields):
    never_blank = ("injury_id", "local_date", "severity")

    injury_id: Id | None = None
    local_date: Day | None = None
    severity: Annotated[int, Field(ge=0, le=10)] | None = None
    walking: bool | None = None


class WholeCheck(CheckFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        return self


class WholeInjury(InjuryFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        used = {name for name in self.model_fields_set if getattr(self, name) is not None}
        if used & NOT_FOR[str(self.kind)] or (self.kind == "travel" and self.end_date is None):
            raise ValueError("these fields don't belong to this kind")
        if self.end_date is not None and self.start_date is not None and self.end_date < self.start_date:
            raise ValueError("it ends before it starts")
        return self


class ExerciseFields(Fields):
    never_blank = ("name", "kind", "per_side", "sets")

    name: Name | None = None
    kind: ExerciseKind | None = None
    per_side: bool | None = None
    """One set is then both sides together. This says how to count, and keeps the exercise out of the strength score
    (STR-18)."""
    sets: Annotated[int, Field(ge=1, le=99)] | None = None
    reps: Annotated[int, Field(ge=1, le=999)] | None = None
    hold_s: Annotated[int, Field(ge=1, le=9999)] | None = None
    weight: Weight | None = None
    weight_unit: Unit | None = None
    step: Annotated[float, Field(ge=0, le=999)] | None = None
    # The place in each of the three workouts. All blank: only used as a substitute, or no longer done.
    upper_a_position: Count | None = None
    upper_b_position: Count | None = None
    lower_position: Count | None = None


class WholeExercise(ExerciseFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        if (self.hold_s if self.kind == "timed" else self.reps) is None:
            raise ValueError("the reps or the time are missing")
        if self.kind == "weight" and (self.weight is None or self.weight_unit is None):
            raise ValueError("the weight is missing")
        return self


class ChangeFields(Fields):
    """A move or removal of one planned workout (CAL-4). The record has the ID of that workout. Undone means that every
    field is as at the start."""

    never_blank = ("name", "removed")

    name: Name | None = None
    local_date: Day | None = None
    part: Literal["morning", "evening"] | None = None
    place: Annotated[int, Field(ge=0, le=99)] | None = None
    """Its place in the day, if the user changed the order."""
    removed: bool | None = None


class WholeChange(ChangeFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        return self


class SeriesFields(Fields):
    """The same workout on one weekday, from a day on (CAL-31). The app creates each of them, also in weeks that the
    plan gets later, so this record only says what to continue with."""

    never_blank = ("kind", "sport", "local_date")

    kind: Literal["add", "change", "remove"] | None = None
    sport: Literal["swim", "bike", "run", "strength"] | None = None
    local_date: Day | None = None
    """The day of the first one. For a change, the day on which the plan has it."""
    custom_json: Text | None = None
    """The workout to add, or to do instead of the first one, with its day. Null if they are only removed."""
    conflicts: Literal["add", "replace", "skip"] | None = None
    """What happens on a day that already has a workout."""


class WholeSeries(SeriesFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        if (self.custom_json is None) != (self.kind == "remove"):
            raise ValueError("what to do is missing, or not needed")
        return self


class BodyWeightFields(Fields):
    never_blank = ("local_date", "weight", "weight_unit")

    local_date: Day | None = None
    weight: Annotated[Weight, Field(gt=0)] | None = None
    weight_unit: Unit | None = None


class WholeBodyWeight(BodyWeightFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        return self


class ScoreFields(Fields):
    """A whole number from 0 to 100 that the watch shows: the sleep score, or Training Readiness."""

    never_blank = ("local_date", "score")

    local_date: Day | None = None
    score: Annotated[int, Field(ge=0, le=100)] | None = None


class WholeScore(ScoreFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        return self


AVAILABILITY = frozenset(
    {
        "available_weekday_morning_s",
        "available_weekday_evening_s",
        "available_weekend_morning_s",
        "available_weekend_evening_s",
    }
)
"""The available training time (CAL-3). Zero means none."""
NUMBERS = AVAILABILITY | frozenset(
    {
        "ftp",
        "height_m",
        "pool_pace_s_per_100yd",
        "easy_run_pace_s_per_mi",
        # Results of the tests (TEST-2, TEST-3).
        "threshold_run_pace_s_per_mi",
        "threshold_swim_pace_s_per_100yd",
        "max_hr",
        "threshold_hr_bike",
        "threshold_hr_run",
        "target_weight",
        "longest_swim_m",
        "longest_run_m",
        "last_swim_s",
        "last_t1_s",
        "last_bike_s",
        "last_t2_s",
        "last_run_s",
        "goal_time_s",
        "target_swim_s",
        "target_bike_s",
        "target_run_s",
        "target_transitions_s",
        # The waist (WT-9).
        "waist_m",
        # How far back the monthly review compares (REV-10, REV-11).
        "review_weeks_short",
        "review_weeks_long",
    }
)
CHOICES = {
    # Level, goal and winter (CAL-19, CAL-20, BIKE-4).
    "level": LEVELS,
    "training_for": (*DISTANCES, "none"),
    "winter": ("on", "off"),
    # The units (UI-15). Without a choice, miles and yards.
    "units": ("us", "metric"),
    "pool": ("25yd", "25m", "50m"),
    # Which first week to use: that of the level, or that of a beginner (CAL-24).
    "first_week": ("level", "beginner"),
    # The level after an automatic change (CAL-30), and the sports without a known value on the first day (CAL-25).
    "level_up": LEVELS[1:],
    "settling_in": ("none", "swim", "bike", "run", "swim bike", "swim run", "bike run", "swim bike run"),
}
TEXTS = frozenset({"birth_date", "gender", "open_water", "injury_history", "time_zone", "settling_kept", *CHOICES})
StatName = Annotated[str, AfterValidator(lambda name: _known_stat(name))]


def _known_stat(name: str) -> str:
    if name not in NUMBERS | TEXTS:
        raise ValueError("not a known value")
    return name


class StatFields(Fields):
    never_blank = ("name", "local_date")

    name: StatName | None = None
    local_date: Day | None = None
    """The value applies from this day until the next entry with the same name (UI-9)."""
    value: Length | None = None
    weight_unit: Unit | None = None
    text: Annotated[Text, Field(min_length=1)] | None = None


def may_have(name: str, value: float | None) -> bool:
    return value != 0 or name in AVAILABILITY


class WholeStat(StatFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        if (self.value is None) != (self.name in TEXTS) or (self.text is None) != (self.name in NUMBERS):
            raise ValueError("a number needs a value, and anything else a text")
        if (self.weight_unit is None) != (self.name != "target_weight"):
            raise ValueError("only a weight has a unit, and it needs one")
        if self.name in CHOICES and self.text not in CHOICES[self.name]:
            raise ValueError("not one of the choices")
        if not may_have(str(self.name), self.value):
            raise ValueError("this value can't be zero")
        if self.name == "ftp" and self.value != int(self.value or 0):
            raise ValueError("FTP is in whole watts")
        if self.name == "birth_date":
            _day(self.text or "")
        return self


class PhaseFields(Fields):
    never_blank = ("kind", "start_date", "end_date")

    kind: Literal["gain", "hold", "cut"] | None = None
    start_date: Day | None = None
    end_date: Day | None = None
    weekly_change: Annotated[Weight, Field(gt=0)] | None = None
    """How much to gain or lose in a week, without a sign. Blank if no value was chosen."""
    weight_unit: Unit | None = None


class WholePhase(PhaseFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        if self.end_date is not None and self.start_date is not None and self.end_date < self.start_date:
            raise ValueError("it ends before it starts")
        if self.kind == "hold" and self.weekly_change is not None:
            raise ValueError("holding has no weekly change")
        if (self.weekly_change is None) != (self.weight_unit is None):
            raise ValueError("a weekly change and its unit belong together")
        return self


class EquipmentFields(Fields):
    """A shoe, or the chain, tires or brakes (GEAR-1)."""

    never_blank = ("kind", "name", "start_m")

    kind: Literal["shoe", "chain", "tires", "brakes"] | None = None
    name: Text | None = None
    """Blank only once it is discarded (GEAR-6)."""
    lifespan_m: Annotated[Length, Field(gt=0)] | None = None
    start_m: Length | None = None
    """The wear when it was entered. The logs add the rest."""
    start_date: Day | None = None
    """Rides from this day on count. For shoes, the runs they were chosen for count."""
    brake_type: Literal["disc", "rim"] | None = None
    checked_m: Length | None = None
    """The wear when it was last found to be good."""

    @model_validator(mode="after")
    def _has_a_name(self) -> Self:
        if self.name == "" and not self.deleted:
            raise ValueError("it needs a name")
        return self


class WholeEquipment(EquipmentFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        if self.deleted:
            return self  # A server that was restored gets the record without the erased fields.
        if (self.lifespan_m is None) != (self.kind != "shoe"):
            raise ValueError("only shoes have a lifespan, and they need one")
        if (self.brake_type is None) != (self.kind != "brakes"):
            raise ValueError("only brakes have a type, and they need one")
        if (self.start_date is None) != (self.kind not in ("chain", "tires")):
            raise ValueError("only a chain and tires count from a day, and they need one")
        return self


class RaceFields(Fields):
    never_blank = ("name", "local_date", "priority")

    name: Name | None = None
    local_date: Day | None = None
    priority: Literal["a", "b", "c"] | None = None
    # Blank means not known yet. A flat course has a climb of zero.
    swim_m: Annotated[Length, Field(gt=0)] | None = None
    bike_m: Annotated[Length, Field(gt=0)] | None = None
    run_m: Annotated[Length, Field(gt=0)] | None = None
    climb_m: Length | None = None
    """The climb of the bike course."""
    # The times of the finished race (RACE-1). Blank before the race, and for a part without a known time.
    swim_s: Annotated[Count, Field(ge=1)] | None = None
    t1_s: Annotated[Count, Field(ge=1)] | None = None
    bike_s: Annotated[Count, Field(ge=1)] | None = None
    t2_s: Annotated[Count, Field(ge=1)] | None = None
    run_s: Annotated[Count, Field(ge=1)] | None = None
    not_started: bool | None = None
    """There is nothing to recover from (CAL-17)."""


class WholeRace(RaceFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        return self


def _monday(value: str) -> str:
    if date.fromisoformat(value).weekday() != 0:
        raise ValueError("not a Monday")
    return value


class TrainingWeekFields(Fields):
    never_blank = ("local_date", "normal")

    local_date: Annotated[Day, AfterValidator(_monday)] | None = None
    normal: bool | None = None
    """Not one with illness, travel or a break: the plan starts from the last normal week (CAL-12)."""
    # Zero means no training. Blank means unknown.
    swim_sessions: Count | None = None
    swim_s: Count | None = None
    bike_sessions: Count | None = None
    bike_s: Count | None = None
    run_sessions: Count | None = None
    run_s: Count | None = None
    strength_sessions: Count | None = None
    strength_s: Count | None = None


class WholeTrainingWeek(TrainingWeekFields):
    @model_validator(mode="after")
    def _is_complete(self) -> Self:
        self._need(self.never_blank)
        for sport in ("swim", "bike", "run", "strength"):
            sessions, seconds = getattr(self, f"{sport}_sessions"), getattr(self, f"{sport}_s")
            if (sessions is None) != (seconds is None) or (sessions == 0) != (seconds == 0):
                raise ValueError("sessions and time belong together")
        return self
