import secrets
import time
from uuid import UUID


def uuid7() -> str:
    """Starts with the time in milliseconds, so IDs sort by when they were made (RFC 9562)."""
    value = (time.time_ns() // 1_000_000) << 80 | secrets.randbits(80)
    value = value & ~(0xF << 76) | 0x7 << 76
    value = value & ~(0x3 << 62) | 0x2 << 62
    return str(UUID(int=value))
