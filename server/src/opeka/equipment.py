"""The wear of shoes, chain and tires, and when to check them (GEAR-1 to GEAR-6).

Every distance is calculated from the logs each time, so a corrected or deleted workout corrects the wear too. This
changes no workout and no plan. The values are in P48 of docs/rules.md.
"""

import csv
import io
import json
from collections import Counter
from datetime import date
from typing import Literal

from fastapi import APIRouter
from pydantic import BaseModel
from sqlalchemy import delete, select
from sqlalchemy.orm import Session

from opeka import plans
from opeka.auth import DeviceDep, ServerDep
from opeka.estimate import KG_PER_LB, M_PER_MILE, flat_speed
from opeka.library import read_stored
from opeka.rules import EquipmentChecks, Rules
from opeka.samples import unpack
from opeka.tables import (
    BodyWeight,
    CompletedWorkout,
    Conflict,
    Equipment,
    RecordRevision,
    RideSampleBlob,
    WeeklyReview,
)
from opeka.units import Units, units

router = APIRouter(prefix="/api/v1")

Reply = Literal["good", "replaced", "discarded"]
ANSWERS: dict[str, tuple[Reply, ...]] = {
    "shoe": ("good", "discarded"),
    "chain": ("good", "replaced"),
    "tires": ("good", "replaced"),
}
"""Brakes are checked together with the tires and have no miles of their own."""

SHOE_SIGNS = [
    "New aches that you only get in these shoes",
    "A worn outsole",
    "A midsole that is compressed or flat",
    "Deep creases in the foam",
    "A lean to one side when they stand on a table",
]
TIRE_SIGNS = [
    "A center that is flat or smooth",
    "Cuts, cracks or a bulge. Replace a tire with a bulge immediately",
    "Another color or threads showing through the rubber. Replace that tire immediately",
    "Flats more often than before",
]
GP5000_SIGN = "The two small holes in the middle of the tread. Once they are gone, the tire is worn out"
INDICATOR_SIGN = "The wear indicators in the tread, if your tires have them. Once they are gone, the tire is worn out"
PAD_SIGNS = {
    "disc": "Brake pads: replace them at 1 mm of pad material or less, without the metal plate, or with oil on them",
    "rim": "Brake pads: replace them once their grooves are gone. Look at the rims for wear too",
}


class Check(BaseModel):
    """One part to check, as a weekly review shows it."""

    id: str
    kind: str
    name: str
    miles: int
    text: str
    signs: list[str]
    answer: Reply | None = None


class Wear(BaseModel):
    id: str
    wear_m: float
    needs_weight: bool = False
    """Indoor rides count for the chain only once a body weight was entered."""


_watts: dict[str, Counter[int]] = {}
"""Seconds at each power, by the checksum of the samples. Samples never change, so one calculation is enough."""


def _power(session: Session, ride_id: str) -> Counter[int]:
    sha256 = session.scalar(select(RideSampleBlob.sha256).where(RideSampleBlob.ride_id == ride_id))
    if sha256 is None:
        return Counter()
    if sha256 not in _watts:
        data = session.scalars(select(RideSampleBlob.data).where(RideSampleBlob.ride_id == ride_id)).one()
        found = csv.DictReader(io.StringIO(unpack(data).decode()))
        _watts[sha256] = Counter(int(row["power_w"]) for row in found if row["power_w"] and int(row["power_w"]) > 0)
    return _watts[sha256]


def _weight_kg(session: Session) -> float | None:
    newest = session.scalars(
        select(BodyWeight)
        .where(BodyWeight.deleted.is_(False))
        .order_by(BodyWeight.local_date.desc(), BodyWeight.id.desc())
        .limit(1)
    ).first()
    return None if newest is None else newest.weight * (KG_PER_LB if newest.weight_unit == "lb" else 1)


def _day(workout: CompletedWorkout) -> str:
    return workout.local_date or (workout.started_at or "")[:10]


def wear(session: Session, rules: Rules, part: Equipment) -> Wear:
    """The wear of each part in meters (GEAR-3, GEAR-4). A workout without a distance adds nothing."""
    done = select(CompletedWorkout).where(CompletedWorkout.deleted.is_(False))
    if part.kind == "shoe":
        runs = session.scalars(done.where(CompletedWorkout.shoe_id == part.id, CompletedWorkout.sport == "run"))
        return Wear(id=part.id, wear_m=part.start_m + sum(run.distance_m or 0 for run in runs))
    sports = {"chain": ("outdoor_bike", "indoor_bike"), "tires": ("outdoor_bike",)}.get(part.kind, ())
    rides = [
        one
        for one in session.scalars(done.where(CompletedWorkout.sport.in_(sports)))
        if part.start_date is None or _day(one) >= part.start_date
    ]
    total = part.start_m + sum(ride.distance_m or 0 for ride in rides)
    indoors = [ride for ride in rides if ride.sport == "indoor_bike" and ride.distance_m is None]
    weight = _weight_kg(session) if indoors else None
    if weight is not None:
        seconds: Counter[int] = Counter()
        for ride in indoors:
            seconds.update(_power(session, ride.id))
        total += sum(flat_speed(rules.race_time.values, weight, watts) * count for watts, count in seconds.items())
    return Wear(id=part.id, wear_m=total, needs_weight=bool(indoors) and weight is None)


def _is_due(rule: EquipmentChecks, part: Equipment, wear_m: float) -> bool:
    """Whether a part is due for a check (GEAR-5)."""
    miles = wear_m / M_PER_MILE
    if part.kind == "shoe":
        if part.lifespan_m is None:
            return False
        first, every = part.lifespan_m / M_PER_MILE * rule.shoe_from_percent / 100, rule.shoe_every_miles
    else:
        first, every = rule.bike_from_miles, rule.bike_every_miles
    # A distance in meters may miss a whole number of miles by a hair.
    checked = None if part.checked_m is None else part.checked_m / M_PER_MILE + every
    return miles + 1e-6 >= max(first, checked or 0)


def _parts(session: Session) -> list[Equipment]:
    return list(session.scalars(select(Equipment).where(Equipment.deleted.is_(False)).order_by(Equipment.id)))


def _check(rule: EquipmentChecks, part: Equipment, wear_m: float, parts: list[Equipment], shown: Units) -> Check:
    miles = round(wear_m / M_PER_MILE)
    so_far, name = round(wear_m / shown.meters), shown.long_name
    if part.kind == "shoe":
        life = (part.lifespan_m or 0) / shown.meters
        text = f"{so_far:,} of about {life:,.0f} {name} ({so_far / life:.0%}). Look out for:"
        signs = SHOE_SIGNS
    elif part.kind == "chain":
        text = f"{so_far:,} {name}. Indoor {name} are estimated from your power."
        signs = [
            "Measure it with a chain checker, at a few places",
            f"At {rule.chain_replace_percent:g}% or more, replace it. A worn chain also wears out the cassette",
        ]
    else:
        text = f"{so_far:,} {name} outdoors. The rear one wears out first. Look for:"
        brakes = {one.brake_type for one in parts if one.kind == "brakes"}
        pads = [sign for kind, sign in PAD_SIGNS.items() if kind in brakes] or list(PAD_SIGNS.values())
        signs = [GP5000_SIGN if "5000" in part.name else INDICATOR_SIGN, *TIRE_SIGNS, *pads]
    return Check(id=part.id, kind=part.kind, name=part.name, miles=miles, text=text, signs=signs)


def checks_of(review: WeeklyReview) -> list[Check]:
    return [Check.model_validate(one) for one in json.loads(review.equipment_json or "[]")]


def _save(review: WeeklyReview, checks: list[Check]) -> None:
    review.equipment_json = json.dumps([one.model_dump() for one in checks])


def add_checks(session: Session, rules: Rules, today: date) -> None:
    """Follows the logs until Monday is over. Answered checks stay."""
    monday = date.fromordinal(today.toordinal() - today.weekday()).isoformat()
    review = session.scalar(select(WeeklyReview).where(WeeklyReview.monday == monday))
    rule = rules.equipment
    if review is None or rule is None or (review.equipment_json is not None and today.isoformat() != monday):
        return
    checks = [one for one in checks_of(review) if one.answer is not None]
    answered = {one.id for one in checks}
    parts = _parts(session)
    for part in parts:
        if part.kind in ANSWERS and part.id not in answered:
            wear_m = wear(session, rules, part).wear_m
            if _is_due(rule.values, part, wear_m):
                checks.append(_check(rule.values, part, wear_m, parts, units(session)))
    _save(review, checks)


def answer(session: Session, rules: Rules, review: WeeklyReview, part: Equipment, reply: Reply, today: date) -> None:
    """Applies the answer to a check (GEAR-6). The caller saves the revision."""
    if reply == "good":
        part.checked_m = wear(session, rules, part).wear_m
    elif reply == "replaced":
        part.start_m, part.start_date, part.checked_m = 0, today.isoformat(), None
    else:
        part.deleted = True
    _save(review, [one.model_copy(update={"answer": reply}) if one.id == part.id else one for one in checks_of(review)])


def erase(session: Session, part: Equipment) -> None:
    """Keeps only the ID and the deletion mark, so that the devices remove the part too (GEAR-6). Its name and values
    are erased."""
    part.name = ""
    part.start_m = 0
    part.lifespan_m = part.start_date = part.brake_type = part.checked_m = None
    session.flush()
    blank = {"name": "", "start_m": 0, "lifespan_m": None, "start_date": None, "brake_type": None, "checked_m": None}
    for row in session.scalars(select(RecordRevision).where(RecordRevision.record_id == part.id)):
        row.fields_json = json.dumps(json.loads(row.fields_json) | blank)
    session.execute(delete(Conflict).where(Conflict.record_id == part.id))
    for review in session.scalars(select(WeeklyReview).where(WeeklyReview.equipment_json.contains(part.id))):
        _save(review, [one for one in checks_of(review) if one.id != part.id])


def rules_now(session: Session) -> Rules | None:
    current = plans.newest(session, "approved")
    library = None if current is None else read_stored(session, current.library_version_id)
    return None if library is None else library.rules.rules


@router.get("/equipment")
def equipment(server: ServerDep, device_id: DeviceDep) -> list[Wear]:
    """The miles as of today, for User stats."""
    with Session(server.engine) as session:
        rules = rules_now(session)
        return [] if rules is None else [wear(session, rules, one) for one in _parts(session) if one.kind in ANSWERS]
