from __future__ import annotations

from collections.abc import Mapping, Sequence
from dataclasses import dataclass, field
from enum import StrEnum

from mpp.document import Document


class DataPermission(StrEnum):
    READ = "READ"
    READ_WRITE = "READ_WRITE"


class GlobalPermission(StrEnum):
    CREATE_PROJECT = "CREATE_PROJECT"
    DROP_PROJECT = "DROP_PROJECT"


class ScriptPermission(StrEnum):
    NONE = "NONE"
    RUN = "RUN"
    MANAGE = "MANAGE"


class TransactionDecision(StrEnum):
    COMMIT = "COMMIT"
    ABORT = "ABORT"


class TriggerRunStatus(StrEnum):
    PENDING = "PENDING"
    DEAD_LETTERED = "DEAD_LETTERED"


class TriggerRunDecision(StrEnum):
    REPLAY = "REPLAY"
    DISCARD = "DISCARD"


@dataclass(frozen=True, slots=True)
class Permissions:
    admin: bool = False
    global_permissions: Sequence[GlobalPermission] = ()
    project_permissions: Mapping[str, DataPermission] = field(default_factory=dict)
    collection_permissions: Mapping[str, DataPermission] = field(default_factory=dict)
    script_permissions: Mapping[str, ScriptPermission] = field(default_factory=dict)


def collection_key(project: str, collection: str) -> str:
    return f"{project}|{collection}"


@dataclass(frozen=True, slots=True)
class UserInfo:
    username: str
    admin: bool
    global_permissions: tuple[str, ...]
    project_permissions: Document
    collection_permissions: Document
    script_permissions: Document
    owned_projects: tuple[str, ...]
    raw: Document


@dataclass(frozen=True, slots=True)
class TransactionInfo:
    transaction_id: str
    coordinator: str | None
    coordinator_reachable: bool
    participants: tuple[str, ...]
    age_ms: float
    raw: Document


@dataclass(frozen=True, slots=True)
class ScriptRun:
    run_id: str
    node_id: str | None
    kind: str
    project: str | None
    name: str | None
    username: str | None
    age_ms: float
    raw: Document


@dataclass(frozen=True, slots=True)
class TriggerRun:
    trigger_run_id: str
    status: str
    project: str | None
    collection: str | None
    trigger_name: str | None
    procedure_name: str | None
    event: str | None
    attempts: float
    last_error: str | None
    raw: Document


@dataclass(frozen=True, slots=True)
class ServerInfo:
    state: str | None
    version: str | None
    raw: Document
