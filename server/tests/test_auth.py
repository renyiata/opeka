import json
import logging

import pytest
from conftest import PASSWORD, log_in
from fastapi.testclient import TestClient

from opeka.auth import LoginLimit
from opeka.config import Config


class Clock:
    time = 0.0

    def __call__(self) -> float:
        return self.time


def try_login(client: TestClient, password: str) -> int:
    return client.post("/api/v1/login", json={"password": password, "device_name": "Test phone"}).status_code


# SYS-7
def test_every_route_that_is_not_public_needs_a_token(client: TestClient) -> None:
    routes = [
        (method.upper(), path)
        for path, item in client.app.openapi()["paths"].items()  # type: ignore[attr-defined]
        for method in item
        if path not in {"/api/v1/health", "/api/v1/certificate", "/api/v1/login", "/api/v1/enroll"}
    ]
    assert ("GET", "/api/v1/devices") in routes
    for method, path in routes:
        for headers in ({}, {"Authorization": "Bearer wrong"}, {"Authorization": "Basic d3Jvbmc6d3Jvbmc="}):
            assert client.request(method, path.replace("{", "").replace("}", ""), headers=headers).status_code == 401


# SYS-7
def test_the_token_works_and_only_its_hash_is_stored(ready: Config, client: TestClient) -> None:
    phone = log_in(client, "Test phone")
    [device] = phone.get("/devices").json()
    assert (device["name"], device["this_device"], device["revoked_at"]) == ("Test phone", True, None)
    assert phone.token.encode() not in ready.database.read_bytes()


# SYS-7
def test_a_revoked_device_is_locked_out_and_others_are_not(client: TestClient) -> None:
    lost, kept = log_in(client, "Lost phone"), log_in(client, "Test tablet")
    for _ in range(2):
        assert kept.delete(f"/devices/{lost.device_id}").status_code == 204
    assert lost.get("/devices").status_code == 401
    assert [d["revoked_at"] is None for d in kept.get("/devices").json()] == [False, True]
    assert kept.delete("/devices/unknown").status_code == 404


# SYS-24
def test_a_device_can_log_itself_out(client: TestClient) -> None:
    phone, other = log_in(client, "Test phone"), log_in(client, "Other phone")
    assert phone.post("/logout", {}).status_code == 204
    assert phone.post("/logout", {}).status_code == 401
    assert phone.get("/devices").status_code == 401
    assert [d["revoked_at"] is None for d in other.get("/devices").json()] == [False, True]


# SYS-7
def test_guessing_is_slowed_down_but_devices_keep_working(client: TestClient) -> None:
    clock = Clock()
    client.app.state.login_limit = LoginLimit(clock)  # type: ignore[attr-defined]
    phone = log_in(client, "Test phone")
    assert [try_login(client, "a mistyped password") for _ in range(5)] == [401] * 5
    refused = client.post("/api/v1/login", json={"password": PASSWORD, "device_name": "Test phone"})
    assert (refused.status_code, refused.headers["Retry-After"]) == (429, "60")
    assert phone.get("/devices").status_code == 200
    clock.time += 60
    assert try_login(client, PASSWORD) == 200
    assert try_login(client, "a mistyped password") == 401
    assert try_login(client, PASSWORD) == 200


def test_the_wait_doubles_up_to_15_minutes() -> None:
    clock = Clock()
    limit = LoginLimit(clock)
    waits = []
    for _ in range(40):
        limit.failed()
        waits.append(limit.wait_s())
        clock.time += waits[-1]
    assert waits[:10] == [0, 0, 0, 0, 60, 120, 240, 480, 900, 900]
    assert set(waits[10:]) == {900}


# SYS-15
def test_secrets_are_never_logged_or_repeated(client: TestClient, caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level(logging.DEBUG)
    phone = log_in(client, "Test phone")
    try_login(client, "a mistyped password")
    refused = client.post("/api/v1/login", json={"password": PASSWORD})
    assert refused.status_code == 422
    assert PASSWORD not in refused.text
    for secret in (PASSWORD, phone.token, "a mistyped password"):
        assert secret not in caplog.text


def test_a_huge_request_is_refused(client: TestClient) -> None:
    assert client.post("/api/v1/login", content=b"x" * (9 * 1024 * 1024)).status_code == 413


def test_text_that_cannot_be_stored_is_refused(client: TestClient) -> None:
    for body in ({"password": "\ud800", "device_name": "Test"}, {"password": PASSWORD, "device_name": "\ud800"}):
        assert client.post("/api/v1/login", content=json.dumps(body)).status_code == 422
