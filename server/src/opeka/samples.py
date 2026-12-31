"""Ride samples: one gzipped CSV per ride, with the same columns as the app's own export. Never replaced."""

import csv
import hashlib
import hmac
import io
import zlib
from typing import Annotated

from fastapi import APIRouter, Header, HTTPException, Request, Response
from fastapi.concurrency import run_in_threadpool
from sqlalchemy.orm import Session

from opeka.auth import DeviceDep, ServerDep
from opeka.clock import now
from opeka.records import COMPLETED_WORKOUT
from opeka.server import Server
from opeka.tables import ChangeLog, CompletedWorkout, RideSampleBlob

router = APIRouter(prefix="/api/v1")

COLUMNS = ("ride_id", "seq", "t_ms", "workout_ms", "target_w", "power_w", "cadence_rpm", "speed_mps", "state")
MAX_CSV = 64 * 1024 * 1024
"""Many times a full day of riding. Without this limit, a small file could unpack into more than the memory holds."""


class Unreadable(Exception):
    pass


def unpack(data: bytes) -> bytes:
    unpacker = zlib.decompressobj(wbits=31)
    try:
        content = unpacker.decompress(data, MAX_CSV)
    except zlib.error:
        raise Unreadable("This is not a gzip file.") from None
    if not unpacker.eof or unpacker.unused_data:
        raise Unreadable("The file is cut short, too large or has something after its end.")
    return content


def check(content: bytes, ride_id: str, expected_rows: int) -> None:
    """Every row must belong to this ride, in order, and none may be missing."""
    try:
        rows = csv.reader(io.StringIO(content.decode(), newline=""), strict=True)
        if tuple(next(rows, ())) != COLUMNS:
            raise Unreadable("The columns are not the expected ones.")
        count, last = 0, -1
        for row in rows:
            if len(row) != len(COLUMNS) or row[0] != ride_id or int(row[1]) <= last:
                raise Unreadable("A row does not fit this ride.")
            for number in row[2:8]:
                if number:
                    float(number)
            last = int(row[1])
            count += 1
    except (ValueError, csv.Error):
        raise Unreadable("A row can't be read.") from None
    if count != expected_rows:
        raise Unreadable("The number of samples is not what the ride says.")


@router.put("/rides/{ride_id}/samples", status_code=204)
async def upload(
    ride_id: str,
    request: Request,
    server: ServerDep,
    device_id: DeviceDep,
    x_content_sha256: Annotated[str, Header(pattern="^[0-9a-f]{64}$")],
) -> None:
    """The checksum is of the CSV before it was compressed."""
    data = await request.body()
    await run_in_threadpool(store, server, ride_id, data, x_content_sha256)


def store(server: Server, ride_id: str, data: bytes, sha256: str) -> None:
    with Session(server.engine) as session:
        ride = session.get(CompletedWorkout, ride_id)
        if ride is None or ride.sample_count is None:
            raise HTTPException(404, "There is no such recorded ride. Send the ride first.")
        expected_rows = ride.sample_count
    try:
        content = unpack(data)
        if not hmac.compare_digest(hashlib.sha256(content).hexdigest(), sha256):
            raise Unreadable("The checksum does not match.")
        check(content, ride_id, expected_rows)
    except Unreadable as error:
        raise HTTPException(422, str(error)) from None

    with Session(server.engine) as session, session.begin():
        stored = session.get(RideSampleBlob, ride_id)
        if stored is None:
            session.add(RideSampleBlob(ride_id=ride_id, sha256=sha256, data=data, received_at=now()))
            session.add(ChangeLog(record_type=COMPLETED_WORKOUT, record_id=ride_id))
        elif stored.sha256 != sha256:
            raise HTTPException(409, "This ride already has different samples. They were kept.")


@router.get("/rides/{ride_id}/samples")
def download(ride_id: str, server: ServerDep, device_id: DeviceDep) -> Response:
    with Session(server.engine) as session:
        stored = session.get(RideSampleBlob, ride_id)
        if stored is None:
            raise HTTPException(404, "There are no samples for this ride.")
        return Response(
            stored.data,
            media_type="application/gzip",
            headers={"X-Content-SHA256": stored.sha256, "Cache-Control": "no-store"},
        )
