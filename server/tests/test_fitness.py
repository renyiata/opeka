"""FTP steps and heart rate at a similar pace or power."""

from datetime import date, timedelta

import pytest

from opeka.fitness import Effort, HardRide, hr_change, new_ftp
from opeka.rules import FtpSteps, SimilarHeartRate

FTP = FtpSteps(easier_rides=3, failed_rides=2, percent=3, above_last_watts_percent=3, shorter_percent=20)
HR = SimilarHeartRate(
    run_pace_s_per_mi=30, ride_power_percent=5, earlier_days=28, least_in_week=2, least_earlier=3, longest_times=1.5
)
WEEK = date(2027, 3, 1)


# FTP-1 to FTP-3: e is easier, f is failed, and - is neither
@pytest.mark.parametrize(
    ("rides", "ftp", "expected"),
    [
        ("", 140, None),
        ("ee", 140, None),
        ("eee", 140, 144),
        ("e-ee", 140, None),
        ("ffeee", 140, 144),
        ("f", 140, None),
        ("ff", 140, 136),
        ("eeff", 140, 136),
        ("fef", 140, None),
        ("eee", 100, 103),
        ("ff", 100, 97),
        # Whole watts within 3% leave nothing.
        ("eee", 30, None),
        ("ff", 30, None),
    ],
)
def test_ftp_steps(rides: str, ftp: float, expected: int | None) -> None:
    made = [HardRide(WEEK + timedelta(weeks=n), one == "e", one == "f") for n, one in enumerate(rides)]
    assert new_ftp(FTP, ftp, made) == expected


def earlier(*hrs: int, amount: float = 600, seconds: float = 1800) -> list[Effort]:
    return [Effort(WEEK - timedelta(days=n + 1), amount, hr, seconds) for n, hr in enumerate(hrs)]


def this_week(*hrs: int, amount: float = 600, seconds: float = 1800) -> list[Effort]:
    return [Effort(WEEK + timedelta(days=n), amount, hr, seconds) for n, hr in enumerate(hrs)]


# P38
def test_heart_rate_is_compared_with_similar_workouts() -> None:
    before = earlier(140, 140, 140)
    assert hr_change(HR, "run", before + this_week(147, 147), WEEK) == pytest.approx(5)
    assert hr_change(HR, "run", before + this_week(147, 140), WEEK) == pytest.approx(2.5)
    # Too few this week, or too few before.
    assert hr_change(HR, "run", before + this_week(160), WEEK) is None
    assert hr_change(HR, "run", earlier(140, 140) + this_week(160, 160), WEEK) is None
    # Runs at another pace are not compared.
    assert hr_change(HR, "run", before + this_week(160, 160, amount=569), WEEK) is None
    assert hr_change(HR, "run", before + this_week(147, 147, amount=570), WEEK) == pytest.approx(5)
    # Watts: 5% of this ride.
    rides = earlier(140, 140, 140, amount=100)
    assert hr_change(HR, "ride", rides + this_week(147, 147, amount=105), WEEK) == pytest.approx(5)
    assert hr_change(HR, "ride", rides + this_week(147, 147, amount=106), WEEK) is None
    # In much longer workouts the heart rate drifts, so they are not compared.
    assert hr_change(HR, "run", before + this_week(147, 147, seconds=2700), WEEK) == pytest.approx(5)
    assert hr_change(HR, "run", before + this_week(147, 147, seconds=2701), WEEK) is None
