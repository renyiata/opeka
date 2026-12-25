"""The two halves of the force-stop test, run by force-stop.sh in the container and by test_server.py.

`write` sends invented rides until it is stopped, and prints the ID of each one the server confirmed.
`check` reads those IDs and proves that every confirmed ride is there, complete, in an undamaged database.
"""

import gzip
import hashlib
import json
import sqlite3
import sys
import urllib.request
from pathlib import Path

from opeka.database import connect
from opeka.ids import uuid7
from opeka.samples import COLUMNS
from opeka.storage import integrity_problem, journal_of

API = "http://127.0.0.1:8000/api/v1"
ROWS = 3600


def send(method: str, path: str, body: bytes, headers: dict[str, str]) -> bytes:
    request = urllib.request.Request(API + path, body, {"Content-Type": "application/json", **headers}, method=method)
    with urllib.request.urlopen(request, timeout=20) as answer:
        content: bytes = answer.read()
        return content


def write(password: str) -> None:
    login = json.dumps({"password": password, "device_name": "Force-stop test"}).encode()
    headers = {"Authorization": f"Bearer {json.loads(send('POST', '/login', login, {}))['token']}"}
    while True:
        ride = uuid7()
        fields = {
            "source": "recorded",
            "sport": "indoor_bike",
            "started_at": "2027-01-10T17:00:00Z",
            "ended_at": "2027-01-10T18:00:00Z",
            "status": "completed",
            "workout_id": "invented",
            "workout_version": 1,
            "workout_json": "{}",
            "ftp_used": 100,
            "workout_ms": ROWS * 1000,
            "sample_count": ROWS,
        }
        mutation = {
            "mutation_id": uuid7(),
            "type": "completed_workout",
            "record_id": ride,
            "action": "put",
            "base_revision": None,
            "fields": fields,
        }
        answer = json.loads(send("POST", "/sync/push", json.dumps({"mutations": [mutation]}).encode(), headers))
        assert answer["results"][0]["status"] == "applied", answer
        lines = [",".join(COLUMNS)] + [f"{ride},{n},{n}000,{n}000,50,50,80.5,7.25,riding" for n in range(ROWS)]
        samples = ("\r\n".join(lines) + "\r\n").encode()
        checksum = {"X-Content-SHA256": hashlib.sha256(samples).hexdigest()}
        # Not compressed, so each write is large and a stop is more likely to land inside one.
        send("PUT", f"/rides/{ride}/samples", gzip.compress(samples, 0), headers | checksum)
        print(ride, flush=True)


def check(database: Path) -> str:
    confirmed = {line.strip() for line in sys.stdin if len(line.strip()) == 36}
    unfinished = journal_of(database).exists()
    # Opening it undoes an unfinished write, exactly as when the server starts.
    db = connect(database)
    problem = integrity_problem(db)
    if problem is not None:
        raise SystemExit(f"FAILED: the database is damaged: {problem}")
    if db.execute("PRAGMA foreign_key_check").fetchall():
        raise SystemExit("FAILED: a record refers to something that is missing")
    stored = _stored(db)
    if confirmed - stored:
        raise SystemExit(f"FAILED: {len(confirmed - stored)} confirmed rides are missing")
    rides = db.execute("SELECT count(*) FROM completed_workout").fetchone()[0]
    parts = "SELECT count(DISTINCT record_id) FROM record_revision", "SELECT count(*) FROM applied_mutation"
    if any(db.execute(query).fetchone()[0] != rides for query in parts):
        raise SystemExit("FAILED: a change was saved only in part")
    db.close()
    return f"ok: {len(confirmed)} confirmed rides are all there; unfinished write to undo: {unfinished}"


def _stored(db: sqlite3.Connection) -> set[str]:
    found = set()
    for ride, sha256, data in db.execute("SELECT ride_id, sha256, data FROM ride_sample_blob"):
        if hashlib.sha256(gzip.decompress(data)).hexdigest() != sha256:
            raise SystemExit("FAILED: stored samples are damaged")
        found.add(ride)
    return found


if __name__ == "__main__":
    if sys.argv[1] == "write":
        write(sys.argv[2])
    else:
        print(check(Path(sys.argv[2])))
