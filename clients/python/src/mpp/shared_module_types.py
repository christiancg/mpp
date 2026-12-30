from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass

from mpp.document import Document


@dataclass(frozen=True, slots=True)
class SharedModuleDefinition:
    name: str
    source: str
    description: str | None = None
    enabled: bool | None = None
    if_version: int | None = None
    all_projects: bool = False
    projects: Sequence[str] = ()

    def __post_init__(self) -> None:
        if self.all_projects == bool(self.projects):
            raise ValueError("a shared module takes exactly one of all_projects and a non-empty projects")


@dataclass(frozen=True, slots=True)
class SharedModuleInfo:
    name: str
    description: str | None
    all_projects: bool
    projects: tuple[str, ...]
    version: float
    enabled: bool
    source_hash: str | None
    source: str | None
    created_at: float
    updated_at: float
    updated_by: str | None
    raw: Document


@dataclass(frozen=True, slots=True)
class SharedModuleSaved:
    version: float
