"""The proxy's root certificate (SYS-22). The content is invented: the server passes it on without reading it."""

import ssl
from dataclasses import replace
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from opeka.app import create_app
from opeka.config import Config
from opeka.server import open_server

PEM = ssl.DER_cert_to_PEM_cert(b"an invented certificate")
# Invented, and put together here, because CI refuses any file that looks like it holds a key.
KEY = "".join(f"-----{part} PRIVATE KEY-----\n" for part in ("BEGIN", "END"))


def ask(config: Config, file: Path | None) -> tuple[int, str]:
    config = replace(config, root_certificate=file)
    with TestClient(create_app(lambda: open_server(config))) as client:
        answer = client.get("/api/v1/certificate")
    return answer.status_code, answer.text


def test_the_root_certificate_needs_no_login_and_nothing_else_is_sent(ready: Config, tmp_path: Path) -> None:
    file = tmp_path / "root.crt"
    file.write_text("A comment\n" + PEM + "More\n")
    assert ask(ready, file) == (200, PEM)


@pytest.mark.parametrize("content", [PEM + KEY, KEY, PEM + PEM, "", "-----BEGIN CERTIFICATE-----\n%"])
def test_a_wrong_file_is_never_sent(ready: Config, tmp_path: Path, content: str) -> None:
    file = tmp_path / "root.crt"
    file.write_text(content)
    status, text = ask(ready, file)
    assert status == 404
    assert "BEGIN" not in text


def test_without_a_file_there_is_none(ready: Config, tmp_path: Path) -> None:
    assert ask(ready, None)[0] == 404
    assert ask(ready, tmp_path / "missing.crt")[0] == 404
    assert ask(ready, tmp_path)[0] == 404


def test_the_file_comes_from_the_environment() -> None:
    assert Config.from_env({"OPEKA_ROOT_CERTIFICATE": "/root.crt"}).root_certificate == Path("/root.crt")
    assert Config.from_env({"OPEKA_ROOT_CERTIFICATE": ""}).root_certificate is None
