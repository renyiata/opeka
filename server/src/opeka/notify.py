"""Alerts through ntfy. They say only that something succeeded or failed (SYS-15)."""

import logging
import urllib.request

from opeka.config import Config

log = logging.getLogger("opeka")
TIMEOUT_S = 15


def notify(config: Config, message: str) -> bool:
    """A failed alert must never stop the server, so it is only logged."""
    if config.ntfy_url is None:
        log.warning("No ntfy address is set, so this was not sent: %s", message)
        return False
    headers = {"Title": "Opeka"}
    if config.ntfy_token is not None:
        headers["Authorization"] = f"Bearer {config.ntfy_token}"
    try:
        request = urllib.request.Request(config.ntfy_url, message.encode(), headers, method="POST")
        with urllib.request.urlopen(request, timeout=TIMEOUT_S):
            return True
    except (OSError, ValueError) as error:
        log.error("An ntfy alert could not be sent: %s", type(error).__name__)
        return False
