"""The proxy's public root certificate, for the first connection of a device (SYS-22)."""

import logging
import ssl

from fastapi import APIRouter, HTTPException, Request, Response

log = logging.getLogger("opeka")
router = APIRouter(prefix="/api/v1")

BEGIN, END = "-----BEGIN CERTIFICATE-----", "-----END CERTIFICATE-----"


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
        text = path.read_text("ascii")
        if "PRIVATE KEY" in text or text.count(BEGIN) != 1:
            raise ValueError
        der = ssl.PEM_cert_to_DER_cert(text[text.index(BEGIN) : text.index(END) + len(END)])
    except (OSError, ValueError) as error:
        log.error("OPEKA_ROOT_CERTIFICATE is not one readable public certificate: %s", type(error).__name__)
        raise HTTPException(404, "The root certificate can't be read.") from None
    return Response(ssl.DER_cert_to_PEM_cert(der), media_type="application/x-pem-file")
