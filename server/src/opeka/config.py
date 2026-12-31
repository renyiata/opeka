"""Settings from the environment. None of them may hold personal data."""

import os
from collections.abc import Mapping
from dataclasses import dataclass, field
from pathlib import Path

DATABASE_NAME = "opeka.db"


@dataclass(frozen=True)
class Config:
    data_dir: Path
    backup_dir: Path
    ntfy_url: str | None = None
    """The full ntfy address, with the topic."""
    ntfy_token: str | None = field(default=None, repr=False)
    library_dir: Path = Path("/library")
    """The rules, workouts and drills from the repository, read only."""
    root_certificate: Path | None = None
    """The public root certificate of the proxy, if it has its own. The app asks for it once (SYS-22)."""
    address: str | None = None
    """The name that devices use for this server, without `https://`. Only for the `address` command."""
    proxy: str | None = None
    """The container of the proxy, if it hands out the root certificate itself (compose.caddy.yaml)."""

    @property
    def database(self) -> Path:
        return self.data_dir / DATABASE_NAME

    @classmethod
    def from_env(cls, env: Mapping[str, str] = os.environ) -> "Config":
        return cls(
            data_dir=Path(env.get("OPEKA_DATA_DIR") or "/data"),
            backup_dir=Path(env.get("OPEKA_BACKUP_DIR") or "/backups"),
            library_dir=Path(env.get("OPEKA_LIBRARY_DIR") or "/library"),
            root_certificate=Path(env["OPEKA_ROOT_CERTIFICATE"]) if env.get("OPEKA_ROOT_CERTIFICATE") else None,
            address=env.get("OPEKA_ADDRESS") or None,
            proxy=env.get("OPEKA_PROXY") or None,
            ntfy_url=env.get("OPEKA_NTFY_URL") or None,
            ntfy_token=env.get("OPEKA_NTFY_TOKEN") or None,
        )
