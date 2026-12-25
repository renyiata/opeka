"""The HTTP API, docs/architecture.md section 4."""

import asyncio
import logging
from collections.abc import AsyncIterator, Callable
from contextlib import AbstractContextManager, asynccontextmanager, suppress
from importlib.metadata import version

from fastapi import FastAPI, Request, Response
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel
from sqlalchemy.exc import OperationalError, SQLAlchemyError

from opeka import auth, certificate, equipment, estimate, export, review_api, rides, samples, season, sync
from opeka.backup import LATE_AFTER, backup_age
from opeka.errors import Refused
from opeka.limits import BodyLimit
from opeka.reviews import update
from opeka.schedule import daily, keep_backed_up
from opeka.server import Server
from opeka.storage import check_markers

log = logging.getLogger("opeka")


class Health(BaseModel):
    version: str
    database: str
    backup: str
    """`ok`, `late` or `none`."""
    library: str
    """`ok`, `rejected` (the last good one is used) or `none`."""


def create_app(opener: Callable[[], AbstractContextManager[Server]]) -> FastAPI:
    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        with opener() as server:
            app.state.server = server
            await asyncio.to_thread(update, server.engine, server.library.active)
            tasks = [
                asyncio.create_task(keep_backed_up(server.config)),
                asyncio.create_task(daily(lambda: update(server.engine, server.library.active))),
            ]
            try:
                yield
            finally:
                for task in tasks:
                    task.cancel()
                    with suppress(asyncio.CancelledError):
                        await task

    app = FastAPI(
        title="Opeka",
        lifespan=lifespan,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
        # Nothing about requests may leave the server, whatever the environment says.
        telemetry={"auto_configure": False, "tracing": False, "metrics": False, "logs": False},
    )
    app.state.login_limit = auth.LoginLimit()
    app.state.enrollment = auth.Enrollment()
    app.add_middleware(BodyLimit)
    app.include_router(auth.router)
    app.include_router(certificate.router)
    app.include_router(sync.router)
    app.include_router(samples.router)
    app.include_router(export.router)
    app.include_router(estimate.router)
    app.include_router(equipment.router)
    app.include_router(season.router)
    app.include_router(rides.router)
    app.include_router(review_api.router)

    @app.exception_handler(RequestValidationError)
    def invalid(request: Request, error: RequestValidationError) -> JSONResponse:
        """The standard answer repeats what was sent, which could be a password or a health detail."""
        problems = [{"loc": problem["loc"], "type": problem["type"]} for problem in error.errors()]
        return JSONResponse({"detail": problems}, status_code=422)

    @app.exception_handler(OperationalError)
    def busy(request: Request, error: OperationalError) -> JSONResponse:
        """The database is locked or unavailable. Nothing was saved, so the app keeps its data and tries later."""
        log.error("The database could not be used: %s", type(error.orig).__name__)
        return JSONResponse({"detail": "The database is not available. Try again."}, status_code=503)

    @app.get("/api/v1/health")
    def health(request: Request, response: Response) -> Health:
        """Needs no login, so it says nothing about the data. A late backup is shown, but the server keeps working."""
        server: Server = request.app.state.server
        backup = "none"
        try:
            check_markers(server.config)
            ok = server.database_ok()
            age = backup_age(server.config)
            if age is not None:
                backup = "late" if age > LATE_AFTER else "ok"
        except (Refused, SQLAlchemyError, OSError) as error:
            log.error("Health check failed: %s", type(error).__name__)
            ok = False
        if not ok:
            response.status_code = 503
        return Health(
            version=version("opeka"),
            database="ok" if ok else "unavailable",
            backup=backup,
            library=server.library.status,
        )

    return app
