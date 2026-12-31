"""Decides what happens when a record changed in two places (SYS-6). This module has only the rules and never touches
the database."""

from dataclasses import dataclass, field
from typing import Any


@dataclass(frozen=True)
class Revision:
    id: str
    fields: dict[str, Any]
    device_id: str
    settled: bool = False
    """The revision was made by settling a conflict. No queued change on any device knew about it, not even on the
    device where it was settled."""


@dataclass(frozen=True)
class Clash:
    field: str
    value: Any
    """The value that is not applied."""
    device_id: str | None = None
    """The device the value came from, if not the one that is sending."""


@dataclass
class Merge:
    changes: dict[str, Any] = field(default_factory=dict)
    clashes: list[Clash] = field(default_factory=list)


def merge(
    *,
    current: dict[str, Any],
    incoming: dict[str, Any],
    history: list[Revision],
    base_revision: str | None,
    device_id: str,
    whole: bool,
) -> Merge:
    """`history` is oldest first and never empty. If it isn't clear that a value may be replaced, both are kept."""
    history_of = _History(history, base_revision, device_id)
    result = Merge()
    for name, value in incoming.items():
        if value == current[name]:
            continue
        if name == "deleted":
            if not value:
                continue  # No device brings a record back (LOG-9). This is only an old copy.
            # Deleting covers the whole record, so nobody else may have changed anything since. A device that knows a
            # revision this server lost in a restore reports a deletion that was already settled.
            free = history_of.nothing_unseen() or (whole and history_of.base_was_lost)
        elif whole and history_of.is_unchanged_here(name, value):
            continue
        else:
            free = history_of.may_replace(name)
        if free:
            result.changes[name] = value
        else:
            result.clashes.append(Clash(name, value))

    edited = [name for name in (*result.changes, *(clash.field for clash in result.clashes)) if name != "deleted"]
    if current["deleted"] and edited and not incoming.get("deleted") and not history_of.may_replace("deleted"):
        # Another device deleted the record without knowing of this edit. The record is shown until the user decides.
        result.changes["deleted"] = False
        result.clashes.append(Clash("deleted", True, history_of.last_setter("deleted").device_id))
    return result


class _History:
    def __init__(self, revisions: list[Revision], base_revision: str | None, device_id: str) -> None:
        self._revisions = revisions
        self._device_id = device_id
        self._base_given = base_revision is not None
        # The revision isn't found if the device never pulled the record, or if a restore lost it.
        self._base = next((n for n, revision in enumerate(revisions) if revision.id == base_revision), None)

    @property
    def base_was_lost(self) -> bool:
        return self._base_given and self._base is None

    def _own(self, revision: Revision) -> bool:
        return revision.device_id == self._device_id and not revision.settled

    def _setters(self, name: str) -> list[int]:
        """The revisions that changed this field. The first one sets every field."""
        values = [revision.fields.get(name) for revision in self._revisions]
        return [n for n, value in enumerate(values) if n == 0 or value != values[n - 1]]

    def last_setter(self, name: str) -> Revision:
        return self._revisions[self._setters(name)[-1]]

    def may_replace(self, name: str) -> bool:
        setters = self._setters(name)
        if self._base is not None:
            return all(self._own(self._revisions[n]) for n in setters if n > self._base)
        # A device sends its changes in order, so what it sends now is newer than what it sent before.
        never_filled = setters == [0] and not self._revisions[0].fields.get(name)
        return never_filled or self._own(self._revisions[setters[-1]])

    def nothing_unseen(self) -> bool:
        first_unseen = 0 if self._base is None else self._base + 1
        return all(self._own(revision) for revision in self._revisions[first_unseen:])

    def is_unchanged_here(self, name: str, value: Any) -> bool:
        """The device sent its whole record, and this field is only what it had pulled, or was always blank."""
        if self._base is None:
            return not self._base_given and not value and not self._own(self.last_setter(name))
        changed_here = any(n > self._base and self._own(self._revisions[n]) for n in self._setters(name))
        return not changed_here and value == self._revisions[self._base].fields.get(name)
