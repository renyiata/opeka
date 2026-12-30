"""The tables in docs/architecture.md section 4. Null means missing, never zero."""

from sqlalchemy import CheckConstraint, ForeignKey, UniqueConstraint
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column


class Base(DeclarativeBase):
    pass


class ServerState(Base):
    """One row about this database."""

    __tablename__ = "server_state"
    __table_args__ = (CheckConstraint("id = 1", name="only_one_row"),)

    id: Mapped[int] = mapped_column(primary_key=True)
    server_id: Mapped[str]
    """Changes with every restore, so devices know to send their records again."""
    password_hash: Mapped[str]
    created_at: Mapped[str]
    """UTC, ISO 8601."""


class Device(Base):
    """A phone or tablet that logged in or was enrolled (SYS-7, SYS-18). Its token is known only to the device."""

    __tablename__ = "device"

    id: Mapped[str] = mapped_column(primary_key=True)
    name: Mapped[str]
    token_hash: Mapped[str] = mapped_column(unique=True)
    created_at: Mapped[str]
    last_seen_at: Mapped[str]
    """Correct to the hour, so that reading does not cause a write every time."""
    revoked_at: Mapped[str | None]
    role: Mapped[str | None]
    """`full` or `ride`. A token with anything else, or nothing, is refused."""


class CompletedWorkout(Base):
    """A workout as it was done, with its own copy of what was planned (SYS-5). Rows are never deleted."""

    __tablename__ = "completed_workout"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    source: Mapped[str]
    """`recorded` by the ride engine, or `manual`."""
    sport: Mapped[str]
    local_date: Mapped[str | None]
    """The day it was done, where I was. Null for rides from before version 0.4."""
    started_at: Mapped[str | None]
    """Null if it was logged by hand, because the app doesn't ask for the time of day."""
    ended_at: Mapped[str | None]
    status: Mapped[str]
    end_reason: Mapped[str | None]
    rpe: Mapped[int | None]
    avg_hr: Mapped[int | None]
    max_hr: Mapped[int | None]
    """The highest of an intense workout (LOG-10). It never sets a zone."""
    notes: Mapped[str | None]
    rpe_reason: Mapped[str | None]
    """Why it was much harder than expected (LOG-7)."""
    rpe_confirmed: Mapped[bool | None]
    """I confirmed that it felt much easier than expected (LOG-8)."""
    reason_needed: Mapped[bool | None]
    """A ride-only device never asks why. The Pixel does, until this is false (SYS-21)."""
    duration_s: Mapped[int | None]
    """Only if logged by hand. A recorded ride has `workout_ms`."""
    duration_estimated: Mapped[bool | None]
    """Nobody entered the real time (LOG-2), so it is no pace."""
    distance_m: Mapped[float | None]
    elevation_m: Mapped[float | None]
    heat: Mapped[str | None]
    water: Mapped[str | None]
    shoe_id: Mapped[str | None]
    """The shoes of a run (GEAR-2). No foreign key: they may arrive later."""
    sets_json: Mapped[str | None]
    """Each exercise of a strength workout with its sets (STR-15). See `ExerciseDone` in records.py."""
    carbs_g: Mapped[int | None]
    fluids_ml: Mapped[int | None]
    sodium_mg: Mapped[int | None]
    fuel_notes: Mapped[str | None]
    deleted: Mapped[bool]
    """I deleted it (LOG-9). Devices no longer show or count it, but nothing is erased here."""
    plan_id: Mapped[str | None]
    """The custom workout it was logged for. No foreign key: that one may arrive later or be rejected."""
    plan_json: Mapped[str | None]
    """A copy of what was planned."""
    workout_id: Mapped[str | None]
    workout_version: Mapped[int | None]
    workout_json: Mapped[str | None]
    ftp_used: Mapped[int | None]
    workout_ms: Mapped[int | None]
    sample_count: Mapped[int | None]


class CustomWorkout(Base):
    """A workout I added for one day (CUST-1 to CUST-7). If its day passed without a log, it counts as gone."""

    __tablename__ = "custom_workout"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    local_date: Mapped[str]
    sport: Mapped[str]
    name: Mapped[str]
    duration_s: Mapped[int]
    target_rpe: Mapped[float | None]
    """Null for an indoor ride, whose steps give the expected RPE."""
    workout_json: Mapped[str | None]
    """The steps of an indoor ride, or the exercises of a strength workout."""
    template_json: Mapped[str | None]
    """What the chosen template said: instructions, paces, drills and what a test needs (CUST-2)."""
    replaces_id: Mapped[str | None]
    """The planned workout it takes the place of that day."""
    distance_m: Mapped[float | None]
    """Of a swim or run that was entered by distance."""
    deleted: Mapped[bool]


class InjuryIllness(Base):
    """Injury, illness or travel (LOG-4)."""

    __tablename__ = "injury_illness"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    kind: Mapped[str]
    start_date: Mapped[str]
    end_date: Mapped[str | None]
    location: Mapped[str | None]
    side: Mapped[str | None]
    severity: Mapped[int | None]
    notes: Mapped[str | None]
    workout_id: Mapped[str | None]
    fever: Mapped[bool | None]
    """Of an illness: fever or chest symptoms. Then I have to be cleared to train."""
    cleared_on: Mapped[str | None]
    """The day I said that I am cleared to train hard again."""
    not_cleared_on: Mapped[str | None]
    """The last day I answered "Not yet"."""
    deleted: Mapped[bool]


class InjuryCheck(Base):
    """How an injury is on one day (PAIN-4). The later entry of a day counts."""

    __tablename__ = "injury_check"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    injury_id: Mapped[str]
    local_date: Mapped[str]
    severity: Mapped[int]
    walking: Mapped[bool | None]
    """Whether it affects walking (PAIN-5)."""
    deleted: Mapped[bool]


class StrengthBreak(Base):
    """What a break took off my weights, so that it is done once and can be taken back (STR-9)."""

    __tablename__ = "strength_break"

    missed_on: Mapped[str] = mapped_column(primary_key=True)
    percent: Mapped[float]
    weights_json: Mapped[str]
    """By exercise: the weight before and after."""


class Exercise(Base):
    """A strength exercise with its current target (STR-1). Older targets are in `record_revision`."""

    __tablename__ = "exercise"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    name: Mapped[str]
    kind: Mapped[str]
    per_side: Mapped[bool]
    sets: Mapped[int]
    reps: Mapped[int | None]
    hold_s: Mapped[int | None]
    weight: Mapped[float | None]
    """As entered, in `weight_unit`."""
    weight_unit: Mapped[str | None]
    step: Mapped[float | None]
    """How much it changes at a time (STR-10): weight in `weight_unit`, reps or seconds. Null is the usual step of
    its kind, and 0 means that it never changes."""
    upper_a_position: Mapped[int | None]
    upper_b_position: Mapped[int | None]
    lower_position: Mapped[int | None]
    deleted: Mapped[bool]


class BodyWeight(Base):
    """If two devices saved one for the same day, the later one counts. IDs grow with time."""

    __tablename__ = "body_weight"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    local_date: Mapped[str]
    weight: Mapped[float]
    """As entered, in `weight_unit`."""
    weight_unit: Mapped[str]
    deleted: Mapped[bool]


class SleepScore(Base):
    """SLEEP-1. The later one of a day counts, as for body weight."""

    __tablename__ = "sleep_score"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    local_date: Mapped[str]
    score: Mapped[int]
    deleted: Mapped[bool]


class TrainingReadiness(Base):
    """SLEEP-3. The later one of a day counts, as for body weight."""

    __tablename__ = "training_readiness"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    local_date: Mapped[str]
    score: Mapped[int]
    deleted: Mapped[bool]


class PlanChange(Base):
    """Where I moved a planned workout, or that I removed it (CAL-4). It stays when the plan is made anew."""

    __tablename__ = "plan_change"

    id: Mapped[str] = mapped_column(primary_key=True)
    """The ID of the planned workout, or of the whole brick: the same in every version of the plan."""
    revision_id: Mapped[str]
    name: Mapped[str]
    """Of the workout, to show it in a conflict."""
    local_date: Mapped[str | None]
    """Its new day. Null if it stays on its own."""
    part: Mapped[str | None]
    place: Mapped[int | None]
    """Which one it is of its day, from 0, if I changed the order. Null as the plan has it."""
    removed: Mapped[bool]
    deleted: Mapped[bool]


class Series(Base):
    """A workout that I added, changed or removed on one weekday from a day on (CAL-31)."""

    __tablename__ = "series"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    kind: Mapped[str]
    sport: Mapped[str]
    local_date: Mapped[str]
    custom_json: Mapped[str | None]
    conflicts: Mapped[str | None]
    deleted: Mapped[bool]


class UserStat(Base):
    """One value from User stats, from one day on (UI-9). The newest day applies, and the later entry of a day."""

    __tablename__ = "user_stat"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    name: Mapped[str]
    """See `NUMBERS` and `TEXTS` in records.py. The name says the unit, except for a weight."""
    local_date: Mapped[str]
    value: Mapped[float | None]
    weight_unit: Mapped[str | None]
    text: Mapped[str | None]
    deleted: Mapped[bool]


class WeightPhase(Base):
    """Gain, hold or cut (WT-3)."""

    __tablename__ = "weight_phase"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    kind: Mapped[str]
    start_date: Mapped[str]
    end_date: Mapped[str]
    weekly_change: Mapped[float | None]
    """As entered, in `weight_unit`, without a sign."""
    weight_unit: Mapped[str | None]
    deleted: Mapped[bool]


class Race(Base):
    """A race of the season. Blank distances are not known yet."""

    __tablename__ = "race"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    name: Mapped[str]
    local_date: Mapped[str]
    priority: Mapped[str]
    swim_m: Mapped[float | None]
    bike_m: Mapped[float | None]
    run_m: Mapped[float | None]
    climb_m: Mapped[float | None]
    """Of the bike course."""
    swim_s: Mapped[int | None]
    t1_s: Mapped[int | None]
    bike_s: Mapped[int | None]
    t2_s: Mapped[int | None]
    run_s: Mapped[int | None]
    not_started: Mapped[bool | None]
    """Null until I say so (CAL-17)."""
    deleted: Mapped[bool]


class TrainingWeek(Base):
    """What I trained in one week before the plan started (CAL-12). If a week has two, the later one counts."""

    __tablename__ = "training_week"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    local_date: Mapped[str]
    """The Monday."""
    normal: Mapped[bool]
    swim_sessions: Mapped[int | None]
    swim_s: Mapped[int | None]
    bike_sessions: Mapped[int | None]
    bike_s: Mapped[int | None]
    run_sessions: Mapped[int | None]
    run_s: Mapped[int | None]
    strength_sessions: Mapped[int | None]
    strength_s: Mapped[int | None]
    deleted: Mapped[bool]


class WorkoutEvent(Base):
    __tablename__ = "workout_event"

    id: Mapped[str] = mapped_column(primary_key=True)
    workout_id: Mapped[str] = mapped_column(ForeignKey("completed_workout.id"), index=True)
    t_ms: Mapped[int]
    type: Mapped[str]
    data_json: Mapped[str]


class Equipment(Base):
    """A shoe, a chain, tires or brakes (GEAR-1). A deleted one keeps nothing but its ID and kind."""

    __tablename__ = "equipment"

    id: Mapped[str] = mapped_column(primary_key=True)
    revision_id: Mapped[str]
    kind: Mapped[str]
    name: Mapped[str]
    lifespan_m: Mapped[float | None]
    start_m: Mapped[float]
    start_date: Mapped[str | None]
    brake_type: Mapped[str | None]
    checked_m: Mapped[float | None]
    deleted: Mapped[bool]


class RideSampleBlob(Base):
    """Every sample of one ride, as gzipped CSV. Never changed once stored."""

    __tablename__ = "ride_sample_blob"

    ride_id: Mapped[str] = mapped_column(ForeignKey("completed_workout.id"), primary_key=True)
    sha256: Mapped[str]
    """Of the CSV, not of the gzip file, which may differ between app versions."""
    data: Mapped[bytes]
    received_at: Mapped[str]


class RecordRevision(Base):
    """What the changeable fields of a record were after each change (LOG-3)."""

    __tablename__ = "record_revision"
    __table_args__ = {"sqlite_autoincrement": True}

    seq: Mapped[int] = mapped_column(primary_key=True)
    id: Mapped[str] = mapped_column(unique=True)
    record_type: Mapped[str]
    record_id: Mapped[str] = mapped_column(index=True)
    fields_json: Mapped[str]
    device_id: Mapped[str] = mapped_column(ForeignKey("device.id"))
    mutation_id: Mapped[str | None]
    """Null if I settled a conflict."""
    created_at: Mapped[str]


class Conflict(Base):
    """A value that was not applied because the record holds a different one (SYS-6). Kept after it is settled."""

    __tablename__ = "conflict"

    id: Mapped[str] = mapped_column(primary_key=True)
    record_type: Mapped[str]
    record_id: Mapped[str] = mapped_column(index=True)
    field: Mapped[str]
    other_json: Mapped[str]
    """The value that was not applied."""
    device_id: Mapped[str] = mapped_column(ForeignKey("device.id"))
    """Where that value came from."""
    created_at: Mapped[str]
    settled_at: Mapped[str | None]
    outcome: Mapped[str | None]
    """`current`, `other`, `same` (the record got this value anyway) or `replaced` (by a later value)."""


class LibraryVersion(Base):
    """The rules, workouts and drills as they were loaded (LIB-4). The newest one is in use, and none is deleted."""

    __tablename__ = "library_version"
    __table_args__ = {"sqlite_autoincrement": True}

    seq: Mapped[int] = mapped_column(primary_key=True)
    id: Mapped[str] = mapped_column(unique=True)
    rules_version: Mapped[str]
    sha256: Mapped[str]
    """Of `content_json`."""
    content_json: Mapped[str]
    loaded_at: Mapped[str]


class PlanVersion(Base):
    """A plan as it was made. The newest approved one applies, and none is changed or deleted (SYS-5)."""

    __tablename__ = "plan_version"
    __table_args__ = {"sqlite_autoincrement": True}

    seq: Mapped[int] = mapped_column(primary_key=True)
    id: Mapped[str] = mapped_column(unique=True)
    created_at: Mapped[str]
    status: Mapped[str]
    """`approved`; `proposed`, if new library files would change the plan (LIB-7); or `replaced`, a proposal that
    a newer one took the place of."""
    first_day: Mapped[str]
    """Its first workout is on this day or later."""
    started: Mapped[str]
    """When the plan of this season began."""
    a_race_date: Mapped[str]
    library_version_id: Mapped[str] = mapped_column(ForeignKey("library_version.id"))
    inputs_json: Mapped[str]
    """What was entered when it was made."""
    notes_json: Mapped[str]
    later_json: Mapped[str | None]
    """CAL-28: the seasons that follow until the plan has a whole year, oldest first: `started`, `end` and `inputs`."""


class PlannedWorkout(Base):
    __tablename__ = "planned_workout"

    id: Mapped[str] = mapped_column(primary_key=True)
    plan_version_id: Mapped[str] = mapped_column(ForeignKey("plan_version.id"), index=True)
    position: Mapped[int]
    """Its place in the plan."""
    local_date: Mapped[str]
    week: Mapped[int]
    part: Mapped[str]
    """`morning` or `evening`."""
    sport: Mapped[str]
    workout: Mapped[str]
    """The ID in the library, the name of a race, or which strength workout."""
    minutes: Mapped[int]
    hard: Mapped[bool]
    test: Mapped[bool]
    place: Mapped[str | None]
    half_sets: Mapped[bool]
    fewer_sets: Mapped[int | None]
    """After a break (STR-9)."""
    slower_percent: Mapped[float | None]
    """How much slower the paces are after a break."""
    note: Mapped[str | None]
    """Why it differs from the usual plan."""
    steps_json: Mapped[str]


class WeeklyReview(Base):
    """The adjustment made as a Monday begins, for the week that just ended (REV-1). None is deleted (REV-9)."""

    __tablename__ = "weekly_review"

    id: Mapped[str] = mapped_column(primary_key=True)
    monday: Mapped[str] = mapped_column(unique=True)
    """The first day of the week it adjusts."""
    library_version_id: Mapped[str] = mapped_column(ForeignKey("library_version.id"))
    facts_json: Mapped[str]
    """What it was decided from. See `Facts` in reviews.py."""
    stall_json: Mapped[str | None]
    """What I said may explain a stall (PROG-6). Null until I answer."""
    equipment_json: Mapped[str | None]
    """The parts to check, and my answers (GEAR-5). See `Check` in equipment.py."""
    created_at: Mapped[str]
    updated_at: Mapped[str]


class MonthlyReview(Base):
    """REV-6, P47. None is deleted."""

    __tablename__ = "monthly_review"

    month: Mapped[str] = mapped_column(primary_key=True)
    """The Monday it was made for, for example 2027-03-08. Before version 0.26, a calendar month such as 2027-01."""
    library_version_id: Mapped[str] = mapped_column(ForeignKey("library_version.id"))
    facts_json: Mapped[str]
    """See `Month` in monthly.py."""
    created_at: Mapped[str]
    updated_at: Mapped[str]


class WeeklyAdjustment(Base):
    """One change from a weekly review, also those that apply without asking me (REV-4)."""

    __tablename__ = "weekly_adjustment"
    __table_args__ = (UniqueConstraint("review_id", "subject"),)

    id: Mapped[str] = mapped_column(primary_key=True)
    review_id: Mapped[str] = mapped_column(ForeignKey("weekly_review.id"), index=True)
    subject: Mapped[str]
    """`strength:` with the ID of the exercise, or the sport and zone."""
    sport: Mapped[str]
    zone: Mapped[str]
    change: Mapped[str]
    """`more`, `same`, `less`, `recovery`, `restart` or `value`, as in `Adjustment` in planner.py.
    A strength step is `more` or `less`."""
    status: Mapped[str]
    """`waiting`, `approved` or `rejected`. Without my answer, `automatic` or `not_applied` (ADJ-7), and `undone` if I
    took back an automatic one. `applied` is a strength increase, which never asks (STR-14)."""
    title: Mapped[str]
    before: Mapped[str]
    after: Mapped[str]
    reason: Mapped[str]
    exercise_id: Mapped[str | None]
    old_value: Mapped[float | None]
    """Of an exercise: weight in its own unit, seconds or reps. Of a user stat: its value."""
    new_value: Mapped[float | None]
    stat: Mapped[str | None]
    """The name of the user stat it offers to change (FTP-1, FTP-2, TEST-6), never without my answer. A race target
    moves by itself (GOAL-7). `weight_phase` for a new phase (WT-8)."""
    stat_id: Mapped[str | None]
    """The user stat or weight phase it made."""
    detail_json: Mapped[str | None]
    """Minutes by sport: what I did, to restart from, or what moves between sports. Of a weight phase: its days, and
    the phase it ended."""
    answered_at: Mapped[str | None]


class AppliedMutation(Base):
    """The stored answer to a change, so that sending it again does nothing (SYS-4)."""

    __tablename__ = "applied_mutation"

    mutation_id: Mapped[str] = mapped_column(primary_key=True)
    request_sha256: Mapped[str]
    result_json: Mapped[str]
    applied_at: Mapped[str]


class ChangeLog(Base):
    """What changed, in order. The number is the cursor for a pull."""

    __tablename__ = "change_log"
    __table_args__ = {"sqlite_autoincrement": True}

    seq: Mapped[int] = mapped_column(primary_key=True)
    record_type: Mapped[str]
    record_id: Mapped[str]
