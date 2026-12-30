from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum

from mpp.document import Document


class FileWriteMode(StrEnum):
    REPLACE = "REPLACE"
    CREATE = "CREATE"
    APPEND = "APPEND"


class FileKind(StrEnum):
    FILE = "FILE"
    DIRECTORY = "DIRECTORY"


@dataclass(frozen=True, slots=True)
class FileWritten:
    path: str
    version: str
    size_bytes: int


@dataclass(frozen=True, slots=True)
class FileRange:
    path: str
    version: str
    size_bytes: int
    offset: int
    content: bytes
    eof: bool


@dataclass(frozen=True, slots=True)
class FileInfo:
    path: str
    kind: FileKind
    size_bytes: int
    version: str
    updated_at: int

    @property
    def is_directory(self) -> bool:
        return self.kind is FileKind.DIRECTORY


@dataclass(frozen=True, slots=True)
class FileMoved:
    path: str
    version: str
    moved_count: int


@dataclass(frozen=True, slots=True)
class DirectoryCreated:
    path: str
    version: str
    created_count: int


@dataclass(frozen=True, slots=True)
class DirectoryUploadResult:
    uploaded_count: int
    deleted_count: int


@dataclass(frozen=True, slots=True)
class StaticMountDefinition:
    name: str
    path_prefix: str
    directory: str
    index_file: str | None = None
    fallback_file: str | None = None
    cache_control: str | None = None
    serve_hidden: bool | None = None
    description: str | None = None
    enabled: bool | None = None
    if_version: int | None = None


@dataclass(frozen=True, slots=True)
class StaticMountInfo:
    name: str
    path_prefix: str
    directory: str
    index_file: str | None
    fallback_file: str | None
    cache_control: str
    serve_hidden: bool
    enabled: bool
    url: str
    version: float
    definer: str | None
    description: str | None
    created_at: float
    updated_at: float
    updated_by: str | None
    disabled_reason: str | None
    raw: Document


@dataclass(frozen=True, slots=True)
class StaticMountSaved:
    version: float
