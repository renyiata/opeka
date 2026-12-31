"""Login, enrollment and device tokens (SYS-7, SYS-18, SYS-19). Never log a password, a code or a token."""

import hashlib
import hmac
import logging
import secrets
import sqlite3
import threading
import time
from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from typing import Annotated

from argon2 import PasswordHasher
from argon2.exceptions import VerifyMismatchError
from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.orm import Session

from opeka.backup import make_backup
from opeka.clock import now
from opeka.errors import Refused
from opeka.ids import uuid7
from opeka.records import Name, Text
from opeka.server import Server
from opeka.tables import Device, ServerState

log = logging.getLogger("opeka")

FREE_TRIES = 5
FIRST_WAIT_S = 60
LONGEST_WAIT_S = 15 * 60
SEEN_EVERY = timedelta(hours=1)

FULL = "full"
RIDE = "ride"
SERVER = "server"
"""Only what a trainer screen needs: upcoming rides and FTP, and uploading what was ridden there."""

CODE_DIGITS = 8
CODE_VALID_S = 5 * 60
CODE_TRIES = 5


class LoginLimit:
    """Slows down guessing. It counts all logins together, because behind Caddy they share one address."""

    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        self._clock = clock
        self._failures = 0
        self._blocked_until = 0.0
        self.lock = threading.Lock()
        """Held for a whole login, so parallel guesses can't get past the count."""

    def wait_s(self) -> int:
        """Seconds until the next login may be tried. 0 means now."""
        return max(0, int(self._blocked_until - self._clock() + 0.999))

    def failed(self) -> None:
        self._failures += 1
        extra = self._failures - FREE_TRIES
        if extra >= 0:
            # The exponent is capped, so endless guessing can't build a huge number.
            self._blocked_until = self._clock() + min(FIRST_WAIT_S * 2 ** min(extra, 10), LONGEST_WAIT_S)

    def succeeded(self) -> None:
        self._failures = 0
        self._blocked_until = 0.0


class Enrollment:
    """The one enrollment code that is open now (SYS-19). It is kept in memory only, so it is in no backup and a restart
    ends it."""

    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        self._clock = clock
        self._code: str | None = None
        self._until = 0.0
        self._wrong = 0
        self._lock = threading.Lock()

    def new_code(self) -> str:
        """Makes a new code and ends the one before it."""
        with self._lock:
            self._code = f"{secrets.randbelow(10**CODE_DIGITS):0{CODE_DIGITS}}"
            self._until = self._clock() + CODE_VALID_S
            self._wrong = 0
            return self._code

    def use(self, code: str) -> bool:
        """True once for the right code. After too many wrong ones the code is void."""
        with self._lock:
            if self._code is None or self._clock() >= self._until:
                self._code = None
                return False
            if hmac.compare_digest(self._code.encode(), code.encode()):
                self._code = None
                return True
            self._wrong += 1
            if self._wrong >= CODE_TRIES:
                self._code = None
            return False


class LoginRequest(BaseModel):
    password: Annotated[Text, Field(max_length=1000)]
    device_name: Name


class LoginAnswer(BaseModel):
    device_id: str
    token: str
    """The device gets this once. The server keeps only its hash."""
    server_id: str


class CodeAnswer(BaseModel):
    code: str
    valid_s: int


class EnrollRequest(BaseModel):
    code: Annotated[str, Field(pattern=rf"^[0-9]{{{CODE_DIGITS}}}$")]
    device_name: Name


class BackupAnswer(BaseModel):
    made_at: str


class DeviceAnswer(BaseModel):
    id: str
    name: str
    role: str | None
    created_at: str
    last_seen_at: str
    revoked_at: str | None
    this_device: bool


def _hash(token: str) -> str:
    """A plain hash is enough here: a token is 256 random bits, so it can't be guessed like a password."""
    return hashlib.sha256(token.encode()).hexdigest()


def get_server(request: Request) -> Server:
    server: Server = request.app.state.server
    return server


ServerDep = Annotated[Server, Depends(get_server)]
_bearer = HTTPBearer(auto_error=False)


Credentials = Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)]


def _identify(server: Server, credentials: HTTPAuthorizationCredentials | None) -> tuple[str, str]:
    """The ID and role of the device that sent the request. Without a valid token the request goes no further."""
    if credentials is not None:
        with Session(server.engine) as session, session.begin():
            device = session.scalar(select(Device).where(Device.token_hash == _hash(credentials.credentials)))
            if device is not None and device.revoked_at is None and device.role in (FULL, RIDE):
                if datetime.now(UTC) - datetime.fromisoformat(device.last_seen_at) >= SEEN_EVERY:
                    device.last_seen_at = now()
                return device.id, device.role
    raise HTTPException(401, "Log in again.", headers={"WWW-Authenticate": "Bearer"})


def _require(role: str) -> Callable[..., str]:
    def device(server: ServerDep, credentials: Credentials) -> str:
        device_id, found = _identify(server, credentials)
        if found != role:
            raise HTTPException(403, "This device may not do that.")
        return device_id

    return device


DeviceDep = Annotated[str, Depends(_require(FULL))]
"""For every route with personal data. A ride-only device is refused (SYS-18)."""
RideDeviceDep = Annotated[str, Depends(_require(RIDE))]
router = APIRouter(prefix="/api/v1")


@router.post("/login")
def login(body: LoginRequest, request: Request, server: ServerDep) -> LoginAnswer:
    limit: LoginLimit = request.app.state.login_limit
    with limit.lock:
        wait = limit.wait_s()
        if wait > 0:
            raise HTTPException(429, "Too many wrong passwords. Try again later.", headers={"Retry-After": str(wait)})
        with Session(server.engine) as session:
            state = session.scalars(select(ServerState)).one()
        # The database is not locked while the password is checked, which is slow on purpose.
        try:
            PasswordHasher().verify(state.password_hash, body.password)
        except VerifyMismatchError:
            limit.failed()
            log.warning("A login with a wrong password was refused")
            raise HTTPException(401, "Wrong password.") from None
        limit.succeeded()

    with Session(server.engine) as session, session.begin():
        return _add_device(session, body.device_name, FULL)


def _add_device(session: Session, name: str, role: str) -> LoginAnswer:
    token = secrets.token_urlsafe(32)
    device_id, time_now = uuid7(), now()
    session.add(
        Device(
            id=device_id,
            name=name,
            token_hash=_hash(token),
            created_at=time_now,
            last_seen_at=time_now,
            role=role,
        )
    )
    server_id = session.scalars(select(ServerState.server_id)).one()
    return LoginAnswer(device_id=device_id, token=token, server_id=server_id)


@router.post("/logout", status_code=204)
def log_out(server: ServerDep, credentials: Credentials) -> None:
    """Ends the token that sent this. The device stays in the list, because its records refer to it."""
    device_id, _ = _identify(server, credentials)
    with Session(server.engine) as session, session.begin():
        device = session.get(Device, device_id)
        if device is not None:
            device.revoked_at = now()


@router.post("/devices/code")
def new_code(request: Request, device_id: DeviceDep) -> CodeAnswer:
    """Makes the code that is shown on the phone and typed on the tablet, so the password never is (SYS-19)."""
    enrollment: Enrollment = request.app.state.enrollment
    return CodeAnswer(code=enrollment.new_code(), valid_s=CODE_VALID_S)


@router.post("/enroll")
def enroll(body: EnrollRequest, request: Request, server: ServerDep, credentials: Credentials) -> LoginAnswer:
    """Always gives the role "ride". A token sent along is the device's earlier one, which ends with it."""
    enrollment: Enrollment = request.app.state.enrollment
    if not enrollment.use(body.code):
        log.warning("An enrollment with a wrong or old code was refused")
        raise HTTPException(401, "Wrong or expired code.")
    with Session(server.engine) as session, session.begin():
        if credentials is not None:
            before = session.scalar(select(Device).where(Device.token_hash == _hash(credentials.credentials)))
            if before is not None and before.revoked_at is None:
                before.revoked_at = now()
        return _add_device(session, body.device_name, RIDE)


@router.post("/backup")
def back_up(server: ServerDep, device_id: DeviceDep) -> BackupAnswer:
    """Makes a verified backup right before old data is removed from a device (SYS-20)."""
    try:
        return BackupAnswer(made_at=make_backup(server.config).made_at.isoformat())
    except (Refused, OSError, SQLAlchemyError, sqlite3.Error) as error:
        log.error("A requested backup failed: %s", type(error).__name__)
        raise HTTPException(503, "The backup failed. Nothing may be removed.") from None


@router.get("/devices")
def devices(server: ServerDep, device_id: DeviceDep) -> list[DeviceAnswer]:
    with Session(server.engine) as session:
        return [
            DeviceAnswer(
                id=found.id,
                name=found.name,
                role=found.role,
                created_at=found.created_at,
                last_seen_at=found.last_seen_at,
                revoked_at=found.revoked_at,
                this_device=found.id == device_id,
            )
            # The server changes exercises under a name of its own (STR-14), which isn't one of the user's devices.
            for found in session.scalars(select(Device).where(Device.role != SERVER).order_by(Device.created_at))
        ]


@router.delete("/devices/{target}", status_code=204)
def revoke(target: str, server: ServerDep, device_id: DeviceDep) -> None:
    """The device is kept in the list, because its records refer to it."""
    with Session(server.engine) as session, session.begin():
        device = session.get(Device, target)
        if device is None:
            raise HTTPException(404, "There is no such device.")
        if device.revoked_at is None:
            device.revoked_at = now()
