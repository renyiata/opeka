"""The second process of the storage test. It prints what it was able to do."""

import fcntl
import json
import os
import sqlite3
import sys
from contextlib import closing
from pathlib import Path


def _try(database: Path, *statements: str) -> str:
    try:
        with closing(sqlite3.connect(f"{database.absolute().as_uri()}?mode=rw", uri=True, timeout=0)) as db:
            db.isolation_level = None
            for statement in statements:
                db.execute(statement).fetchall()
        return "ok"
    except sqlite3.Error as error:
        return "locked" if error.sqlite_errorcode & 0xFF == sqlite3.SQLITE_BUSY else str(error)


def _try_lock(lock: Path) -> str:
    fd = os.open(lock, os.O_RDWR)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        return "ok"
    except BlockingIOError:
        return "locked"
    finally:
        os.close(fd)


if __name__ == "__main__":
    path = Path(sys.argv[1])
    print(
        json.dumps(
            {
                "read": _try(path, "SELECT count(*) FROM test"),
                "write": _try(path, "BEGIN IMMEDIATE", "INSERT INTO test VALUES (2000, x'00')", "ROLLBACK"),
                "server_lock": _try_lock(Path(sys.argv[2])),
            }
        )
    )
