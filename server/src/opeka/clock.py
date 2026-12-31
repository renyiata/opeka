"""The time, and the time zone of the user."""

import os
from datetime import UTC, datetime
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

_first = ZoneInfo(os.environ.get("OPEKA_TIMEZONE") or "UTC")
_home = _first

SOUTHERN = frozenset(
    [
        "Africa/Blantyre",
        "Africa/Brazzaville",
        "Africa/Bujumbura",
        "Africa/Dar_es_Salaam",
        "Africa/Gaborone",
        "Africa/Harare",
        "Africa/Johannesburg",
        "Africa/Kigali",
        "Africa/Kinshasa",
        "Africa/Luanda",
        "Africa/Lubumbashi",
        "Africa/Lusaka",
        "Africa/Maputo",
        "Africa/Maseru",
        "Africa/Mbabane",
        "Africa/Nairobi",
        "Africa/Windhoek",
        "America/Araguaina",
        "America/Asuncion",
        "America/Bahia",
        "America/Belem",
        "America/Campo_Grande",
        "America/Coyhaique",
        "America/Cuiaba",
        "America/Eirunepe",
        "America/Fortaleza",
        "America/Guayaquil",
        "America/La_Paz",
        "America/Lima",
        "America/Maceio",
        "America/Manaus",
        "America/Montevideo",
        "America/Noronha",
        "America/Porto_Velho",
        "America/Punta_Arenas",
        "America/Recife",
        "America/Rio_Branco",
        "America/Santarem",
        "America/Santiago",
        "America/Sao_Paulo",
        "Asia/Dili",
        "Asia/Jakarta",
        "Asia/Jayapura",
        "Asia/Makassar",
        "Asia/Pontianak",
        "Atlantic/South_Georgia",
        "Atlantic/St_Helena",
        "Atlantic/Stanley",
        "Indian/Antananarivo",
        "Indian/Chagos",
        "Indian/Christmas",
        "Indian/Cocos",
        "Indian/Comoro",
        "Indian/Kerguelen",
        "Indian/Mahe",
        "Indian/Mauritius",
        "Indian/Mayotte",
        "Indian/Reunion",
        "Pacific/Apia",
        "Pacific/Auckland",
        "Pacific/Bougainville",
        "Pacific/Chatham",
        "Pacific/Easter",
        "Pacific/Efate",
        "Pacific/Fakaofo",
        "Pacific/Fiji",
        "Pacific/Funafuti",
        "Pacific/Galapagos",
        "Pacific/Gambier",
        "Pacific/Guadalcanal",
        "Pacific/Kanton",
        "Pacific/Marquesas",
        "Pacific/Nauru",
        "Pacific/Niue",
        "Pacific/Norfolk",
        "Pacific/Noumea",
        "Pacific/Pago_Pago",
        "Pacific/Pitcairn",
        "Pacific/Port_Moresby",
        "Pacific/Rarotonga",
        "Pacific/Tahiti",
        "Pacific/Tongatapu",
        "Pacific/Wallis",
    ]
)
"""Time zones south of the equator, from the IANA table of 2026. Those in `SOUTHERN_AREAS` are left out."""
SOUTHERN_AREAS = ("Australia/", "Antarctica/", "America/Argentina/")


def now() -> str:
    """UTC, ISO 8601."""
    return datetime.now(UTC).isoformat()


def home() -> ZoneInfo:
    """The time zone of the phone, or `OPEKA_TIMEZONE` until the phone has sent one. It hides the location."""
    return _home


def set_home(name: str | None) -> None:
    """A zone this server doesn't know is ignored."""
    global _home
    found = zone(name)
    if found is not None or name is None:
        _home = found or _first


def zone(name: str | None) -> ZoneInfo | None:
    try:
        return ZoneInfo(name) if name else None
    except (ZoneInfoNotFoundError, ValueError, OSError):
        return None


def is_southern(name: str) -> bool:
    return name in SOUTHERN or name.startswith(SOUTHERN_AREAS)
