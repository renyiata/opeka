"""The proxy's root certificate (SYS-22). The content is invented: the server passes it on without reading it."""

import hashlib
import ssl
from dataclasses import replace
from pathlib import Path
from types import SimpleNamespace

import pytest
from fastapi.testclient import TestClient

from opeka import certificate
from opeka.app import create_app
from opeka.certificate import what_to_enter
from opeka.config import Config
from opeka.errors import Refused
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


# --- The `address` command (SYS-22) ---

SHOWN = """Address: opeka.example.com
SHA-256 fingerprint:
"""


def lines(der: bytes) -> str:
    whole = hashlib.sha256(der).hexdigest().upper()
    pairs = [whole[i : i + 2] for i in range(0, 64, 2)]
    return "\n".join(":".join(pairs[i : i + 8]) for i in (0, 8, 16, 24))


def test_the_address_and_fingerprint_are_shown_as_in_the_app(config: Config, tmp_path: Path) -> None:
    file = tmp_path / "root.crt"
    file.write_text(PEM)
    config = replace(config, address="opeka.example.com", root_certificate=file)
    assert what_to_enter(config) == SHOWN + lines(b"an invented certificate")


def test_a_public_certificate_has_no_fingerprint_to_compare(config: Config) -> None:
    text = what_to_enter(replace(config, address="opeka.example.com"))
    assert text.startswith("Address: opeka.example.com\n")
    assert "fingerprint:" not in text


def test_the_command_says_what_is_missing(config: Config, tmp_path: Path) -> None:
    with pytest.raises(Refused, match="OPEKA_ADDRESS"):
        what_to_enter(config)
    with pytest.raises(Refused, match="OPEKA_ROOT_CERTIFICATE"):
        what_to_enter(replace(config, address="opeka.example.com", root_certificate=tmp_path / "missing.crt"))


# The real connection to Caddy is tested in .github/scripts/test-container.sh.
def test_the_root_of_the_proxy_is_checked_before_it_is_shown(config: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    config = replace(config, address="opeka.example.com", proxy="proxy")
    answers: list[str | Exception] = []

    def get(host: str, port: int, name: str, context: ssl.SSLContext) -> str:
        assert (host, port, name) == ("proxy", 443, "opeka.example.com")
        answer = answers.pop(0)
        if isinstance(answer, Exception):
            raise answer
        return answer

    monkeypatch.setattr(certificate, "_get", get)
    monkeypatch.setattr(ssl, "create_default_context", lambda cadata=None: SimpleNamespace(cadata=cadata))

    answers[:] = [PEM, PEM]
    assert what_to_enter(config) == SHOWN + lines(b"an invented certificate")
    answers[:] = [PEM, ssl.SSLCertVerificationError()]
    with pytest.raises(Refused, match="doesn't come from"):
        what_to_enter(config)
    for broken in (ConnectionRefusedError(), PEM + KEY, ""):
        answers[:] = [broken]
        with pytest.raises(Refused, match="Is it running"):
            what_to_enter(config)
