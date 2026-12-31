"""The weekly review for the app: the changes that need an answer, and the user's answers (ADJ-6, ADJ-7, REV-9)."""

import json
from datetime import date, timedelta
from typing import Literal

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka import equipment, plans
from opeka.auth import DeviceDep, ServerDep
from opeka.clock import now
from opeka.equipment import Check, Reply
from opeka.history import save_revision
from opeka.logged import WEEK
from opeka.monthly import Month
from opeka.progress import PHASE, Note, WeightTrend
from opeka.reviews import (
    IN_EFFECT,
    SERVER_DEVICE,
    Facts,
    amount_text,
    drop_stat,
    items_of,
    server_device,
    set_amount,
    set_stat,
    target_of,
    update,
)
from opeka.tables import Equipment, Exercise, MonthlyReview, WeeklyAdjustment, WeeklyReview

router = APIRouter(prefix="/api/v1")

ORDER = ("recovery", "restart", "less", "same", "more", "value")
"""The most careful change comes first."""


class Edit(BaseModel):
    """How a strength decrease can be edited before it is approved (ADJ-6)."""

    value: float
    most: float
    """The highest value, which is the current one."""
    step: float
    unit: str


LABELS = {
    ("ftp", "more"): "▲ FTP increase",
    ("ftp", "less"): "▼ FTP decrease",
    (None, "value"): "● Time moves between sports",
    (None, "restart"): "▼ Restart from what you did",
    (PHASE, "value"): "● New weight phase",
}


class Item(BaseModel):
    id: str
    change: str
    status: str
    title: str
    before: str
    after: str
    reason: str
    edit: Edit | None = None
    label: str | None = None
    """What to call the change, if the direction alone doesn't say it: for a new FTP or pace."""


Cause = Literal["sleep", "food", "illness", "stress", "other"]
"""What may explain a stall (PROG-6)."""


class Stall(BaseModel):
    flat: list[str]
    causes: list[Cause] | None
    """Null until the user answers. Empty if none of the causes applies."""


class Target(BaseModel):
    """A race target that moved (GOAL-7)."""

    title: str
    before: str
    after: str
    reason: str


class Review(BaseModel):
    id: str
    monday: str
    open: bool
    """Whether answers are still possible: until the end of Monday."""
    can_undo: bool
    """Whether changes that applied without an answer can be undone: during their week."""
    training_s: int
    text: list[str]
    items: list[Item]
    """Only the changes that need an answer. The others are recorded but not shown (REV-2, STR-14)."""
    notable: list[Note]
    """Notable workouts (REV-8)."""
    stall: Stall | None
    """Null if there is none. It never waits for an answer (PROG-6)."""
    weight: WeightTrend | None
    targets: list[Target]
    equipment: list[Check]
    """Equipment to check (GEAR-5). It never waits for an answer longer than the week."""


class MonthOut(Month):
    month: str
    """The month in which the block ended, for example 2027-01. The app before Opeka 0.1.0 only knows this one."""


class Causes(BaseModel):
    causes: list[Cause] | None = Field(max_length=5)
    """Null takes back an earlier answer."""


class EquipmentAnswer(BaseModel):
    equipment_id: str
    answer: Reply


class Answer(BaseModel):
    item_id: str
    answer: Literal["approve", "reject", "none"]
    """`none` takes back an earlier answer."""
    value: float | None = Field(default=None, ge=0, lt=10_000, allow_inf_nan=False)
    """The new value of a strength decrease that was edited."""


class Answers(BaseModel):
    answers: list[Answer] = Field(max_length=100)


def _shown(session: Session, today: date) -> list[Review]:
    monday = today - timedelta(days=today.weekday())
    result = []
    for review in session.scalars(select(WeeklyReview).order_by(WeeklyReview.monday.desc())):
        facts = Facts.model_validate_json(review.facts_json)
        changes = items_of(session, review)
        moved = [one for one in changes if one.status == "applied" and one.exercise_id is None]
        items = sorted(
            (one for one in changes if one.status != "applied"),
            key=lambda one: (ORDER.index(one.change), one.exercise_id is None, one.title, one.id),
        )
        result.append(
            Review(
                id=review.id,
                monday=review.monday,
                open=review.monday == today.isoformat(),
                can_undo=review.monday == monday.isoformat() and today != monday,
                training_s=facts.training_s,
                text=facts.text,
                items=[
                    Item(
                        id=one.id,
                        change=one.change,
                        status=one.status,
                        title=one.title,
                        before=one.before,
                        after=one.after,
                        reason=one.reason,
                        edit=_edit(session, one),
                        label=LABELS.get((one.stat, one.change), None if one.stat is None else "● New value"),
                    )  # fmt: skip
                    for one in items
                ],
                notable=facts.notable,
                stall=None
                if not facts.stall
                else Stall(
                    flat=facts.stall, causes=None if review.stall_json is None else json.loads(review.stall_json)
                ),
                weight=facts.weight,
                targets=[
                    Target(title=one.title, before=one.before, after=one.after, reason=one.reason)
                    for one in sorted(moved, key=lambda one: one.title)
                ],
                equipment=equipment.checks_of(review),
            )
        )
    return result


def _edit(session: Session, one: WeeklyAdjustment) -> Edit | None:
    row = None if one.exercise_id is None else session.get(Exercise, one.exercise_id)
    if row is None or one.old_value is None or one.new_value is None:
        return None
    unit = amount_text(target_of(row, None), 0).partition(" ")[2]
    step = row.step or abs(one.old_value - one.new_value) or 1
    return Edit(value=one.new_value, most=one.old_value, step=step, unit=unit)


@router.get("/reviews")
def reviews(server: ServerDep, device_id: DeviceDep) -> list[Review]:
    """Every review, the newest first. All of them can be read on any day (REV-9)."""
    update(server.engine, server.library.active)
    with Session(server.engine) as session:
        return _shown(session, plans.home_today())


@router.post("/reviews/{review_id}/stall")
def explain_stall(review_id: str, body: Causes, server: ServerDep, device_id: DeviceDep) -> list[Review]:
    """Saves what may explain a stall, on any day. It is only recorded (PROG-6)."""
    with Session(server.engine) as session, session.begin():
        review = session.get(WeeklyReview, review_id)
        if review is None or not Facts.model_validate_json(review.facts_json).stall:
            raise HTTPException(404, "There is no such stall.")
        review.stall_json = None if body.causes is None else json.dumps(sorted(set(body.causes)))
        review.updated_at = now()
    with Session(server.engine) as session:
        return _shown(session, plans.home_today())


@router.post("/reviews/{review_id}/equipment")
def answer_equipment(review_id: str, body: EquipmentAnswer, server: ServerDep, device_id: DeviceDep) -> list[Review]:
    """Answers an equipment check, on any day of its week (GEAR-6). 409 if it was answered or the part changed. Then
    nothing is saved."""
    today = plans.home_today()
    with Session(server.engine) as session, session.begin():
        review = session.get(WeeklyReview, review_id)
        check = (
            next((one for one in equipment.checks_of(review) if one.id == body.equipment_id), None) if review else None
        )
        if review is None or check is None:
            raise HTTPException(404, "There is no such check.")
        part, rules = session.get(Equipment, body.equipment_id), equipment.rules_now(session)
        monday = date.fromisoformat(review.monday)
        if check.answer is not None or part is None or part.deleted or not monday <= today < monday + WEEK:
            raise HTTPException(409, "The review changed. Look at it again.")
        if rules is None or body.answer not in equipment.ANSWERS[part.kind]:
            raise HTTPException(422, "This part can't be answered like that.")
        equipment.answer(session, rules, review, part, body.answer, today)
        server_device(session)
        save_revision(session, part, SERVER_DEVICE, None)
        if part.deleted:
            equipment.erase(session, part)
        review.updated_at = now()
    with Session(server.engine) as session:
        return _shown(session, today)


def _month(key: str) -> str:
    return key if len(key) == 7 else f"{date.fromisoformat(key) - timedelta(days=1):%Y-%m}"


@router.get("/monthly-reviews")
def monthly_reviews(server: ServerDep, device_id: DeviceDep) -> list[MonthOut]:
    """The newest first (REV-9). [reviews] brings them up to date."""
    with Session(server.engine) as session:
        return [
            MonthOut(month=_month(row.month), **Month.model_validate_json(row.facts_json).model_dump())
            for row in session.scalars(select(MonthlyReview).order_by(MonthlyReview.month.desc()))
        ]


@router.post("/reviews/{review_id}/answers")
def answer(review_id: str, body: Answers, server: ServerDep, device_id: DeviceDep) -> list[Review]:
    """409 if it is too late, or the review changed since it was shown. Then nothing is saved."""
    today = plans.home_today()
    update(server.engine, server.library.active, today)
    with Session(server.engine) as session, session.begin():
        review = session.get(WeeklyReview, review_id)
        if review is None:
            raise HTTPException(404, "There is no such review.")
        monday = date.fromisoformat(review.monday)
        items = {one.id: one for one in items_of(session, review)}
        for given in body.answers:
            one = items.get(given.item_id)
            if one is None or one.status == "applied":
                raise HTTPException(409, "The review changed. Look at it again.")
            _answer(session, review, one, given, is_open=today == monday, this_week=monday <= today < monday + WEEK)
        review.updated_at = now()
    update(server.engine, server.library.active, today)
    with Session(server.engine) as session:
        return _shown(session, today)


def _answer(
    session: Session, review: WeeklyReview, one: WeeklyAdjustment, given: Answer, *, is_open: bool, this_week: bool
) -> None:
    undoing = this_week and one.status == "automatic" and given.answer == "reject"
    if not is_open and not undoing:
        raise HTTPException(409, "This review is closed.")
    if one.exercise_id is not None and one.status in IN_EFFECT:
        set_amount(session, one.exercise_id, one.new_value, one.old_value)
    drop_stat(session, one)
    if given.value is not None and one.exercise_id is None:
        raise HTTPException(422, "Only a strength exercise has an amount to edit.")
    if given.answer == "approve" and one.stat is not None and not set_stat(session, review, one):
        what = "your weight phases" if one.stat == PHASE else "this value"
        raise HTTPException(409, f"You changed {what} yourself since.")
    if given.answer == "approve" and one.exercise_id is not None:
        _edit_amount(session, one, given.value)
        if not set_amount(session, one.exercise_id, one.old_value, one.new_value):
            raise HTTPException(409, "You changed this exercise yourself since.")
    elif given.value is not None:
        raise HTTPException(422, "Only a strength exercise has an amount to edit.")
    status = {"approve": "approved", "reject": "rejected" if is_open else "undone", "none": "waiting"}
    one.status = status[given.answer]
    one.answered_at = None if given.answer == "none" else now()


def _edit_amount(session: Session, one: WeeklyAdjustment, value: float | None) -> None:
    row = session.get(Exercise, one.exercise_id)
    if value is None or row is None:
        return
    whole = row.kind != "weight"
    if value > (one.old_value or 0) or (whole and (value < 1 or value != int(value))):
        raise HTTPException(422, "The amount is not possible.")
    one.new_value = value
    one.after = amount_text(target_of(row, None), value)
