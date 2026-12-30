from __future__ import annotations

from dataclasses import dataclass

from mpp.document import Document, Value


@dataclass(frozen=True, slots=True)
class SaveResult:
    id: str | None
    inserted: bool


@dataclass(frozen=True, slots=True)
class BulkSaveResult:
    inserted_ids: tuple[str, ...]
    updated_ids: tuple[str, ...]


@dataclass(frozen=True, slots=True)
class ReindexResult:
    rebuilt_fields: tuple[str, ...]
    primary_key_entry_count: float | None
    unversioned_entry_count: float | None


@dataclass(frozen=True, slots=True)
class ScriptResult:
    value: Value
    logs: tuple[str, ...]
    logs_truncated: bool
    run_id: str | None


@dataclass(frozen=True, slots=True)
class AnalyzeResult:
    results: tuple[Document, ...]
    analysis: Document
