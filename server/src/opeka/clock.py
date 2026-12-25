from datetime import UTC, datetime


def now() -> str:
    """UTC, ISO 8601."""
    return datetime.now(UTC).isoformat()
