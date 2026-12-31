from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum

from mpp.document import Document, Value


class ResourceKind(StrEnum):
    CONFIG = "CONFIG"
    SECRET = "SECRET"
    SERVICE = "SERVICE"


@dataclass(frozen=True, slots=True)
class ServiceOptions:
    idle_timeout_ms: int | None = None
    call_timeout_ms: int | None = None
    max_pending_calls: int | None = None


@dataclass(frozen=True, slots=True)
class ResourceDefinition:
    name: str
    kind: ResourceKind
    value: object = None
    source: str | None = None
    options: ServiceOptions | None = None
    description: str | None = None
    enabled: bool | None = None
    if_version: int | None = None

    def __post_init__(self) -> None:
        if self.kind == ResourceKind.SERVICE:
            if self.source is None or self.value is not None:
                raise ValueError("a service resource takes a source and no value")
        elif self.source is not None or self.options is not None:
            raise ValueError(f"a {self.kind.lower()} resource takes no source or options")
        elif self.kind == ResourceKind.CONFIG and self.value is None:
            raise ValueError("a config resource takes a value")


@dataclass(frozen=True, slots=True)
class ServiceInstanceInfo:
    state: str
    started_at: float | None
    pending_call_count: float
    last_error: str | None


@dataclass(frozen=True, slots=True)
class ResourceInfo:
    name: str
    kind: str
    description: str | None
    enabled: bool
    version: float
    created_at: float
    updated_at: float
    updated_by: str | None
    disabled_reason: str | None
    value: Value
    has_value: bool
    source: str | None
    options: ServiceOptions | None
    exports: tuple[str, ...]
    definer: str | None
    instance: ServiceInstanceInfo | None
    raw: Document


@dataclass(frozen=True, slots=True)
class ResourceSaved:
    version: float
