"""The proxy's public root certificate, for the first connection of a device (SYS-22)."""

import hashlib
import http.client
import logging
import socket
import ssl

from fastapi import APIRouter, HTTPException, Request, Response

from opeka.config import Config
from opeka.errors import Refused

log = logging.getLogger("opeka")
router = APIRouter(prefix="/api/v1")

BEGIN, END = "-----BEGIN CERTIFICATE-----", "-----END CERTIFICATE-----"
TIMEOUT_S = 10
MOST_BYTES = 64 * 1024


@router.get("/certificate")
def root_certificate(request: Request) -> Response:
    """Needs no login: it is public, and the app can't log in before it trusts the server.

    It is read each time, because the proxy may renew it. Only the certificate itself is ever sent, so a file that
    also holds a private key gives nothing away.
    """
    path = request.app.state.server.config.root_certificate
    if path is None:
        raise HTTPException(404, "No root certificate is set.")
    try:
        der = _only_certificate(path.read_text("ascii"))
    except (OSError, ValueError) as error:
        log.error("OPEKA_ROOT_CERTIFICATE is not one readable public certificate: %s", type(error).__name__)
        raise HTTPException(404, "The root certificate can't be read.") from None
    return Response(ssl.DER_cert_to_PEM_cert(der), media_type="application/x-pem-file")


def _only_certificate(text: str) -> bytes:
    """Raises ValueError unless the text has exactly one certificate and no private key."""
    if "PRIVATE KEY" in text or text.count(BEGIN) != 1:
        raise ValueError
    return ssl.PEM_cert_to_DER_cert(text[text.index(BEGIN) : text.index(END) + len(END)])


def what_to_enter(config: Config) -> str:
    """The address and the fingerprint, written as the app shows them."""
    if config.address is None:
        raise Refused("There is no address. Set OPEKA_ADDRESS in .env, then run `docker compose up -d`.")
    if config.root_certificate is not None:
        try:
            root = _only_certificate(config.root_certificate.read_text("ascii"))
        except (OSError, ValueError):
            raise Refused("OPEKA_ROOT_CERTIFICATE is not one readable public certificate.") from None
    elif config.proxy is not None:
        root = _offered_by(config.proxy, config.address)
    else:
        return (
            f"Address: {config.address}\n"
            "The app asks for no fingerprint if the certificate is a public one, for example from Let's Encrypt.\n"
            "If your proxy has its own certificate authority, set OPEKA_ROOT_CERTIFICATE. See docs/setup.md."
        )
    return f"Address: {config.address}\nSHA-256 fingerprint:\n{fingerprint(root)}"


def fingerprint(der: bytes) -> str:
    """The fingerprint in the same four lines as in the app."""
    parts = hashlib.sha256(der).digest().hex(":").upper().split(":")
    return "\n".join(":".join(parts[start : start + 8]) for start in range(0, len(parts), 8))


def _offered_by(proxy: str, address: str, port: int = 443) -> bytes:
    """Asks the proxy's container directly, then checks that its own certificate really comes from this root.

    The first connection can't be verified yet. It stays inside Docker's network and carries nothing secret.
    """
    unverified = ssl.create_default_context()
    unverified.check_hostname = False
    unverified.verify_mode = ssl.CERT_NONE
    try:
        root = _only_certificate(_get(proxy, port, address, unverified))
        _get(proxy, port, address, ssl.create_default_context(cadata=root))
    except ssl.SSLCertVerificationError:
        raise Refused("The proxy's certificate doesn't come from the root certificate it offers.") from None
    except (OSError, ValueError, http.client.HTTPException):
        raise Refused("The proxy doesn't offer its root certificate. Is it running? Try `docker compose ps`.") from None
    return root


def _get(host: str, port: int, name: str, context: ssl.SSLContext) -> str:
    """The certificate that `host` offers when it is asked as `name`."""
    connection = http.client.HTTPConnection(name, timeout=TIMEOUT_S)
    with (
        socket.create_connection((host, port), TIMEOUT_S) as plain,
        context.wrap_socket(plain, server_hostname=name) as connection.sock,
    ):
        connection.request("GET", "/api/v1/certificate")
        answer = connection.getresponse()
        if answer.status != 200:
            raise ValueError
        return answer.read(MOST_BYTES).decode("ascii")
