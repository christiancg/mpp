from __future__ import annotations

import os
from collections.abc import Iterable, Iterator
from typing import BinaryIO

from mpp.aio.files import AsyncProjectFiles
from mpp.file_types import (
    DirectoryCreated,
    DirectoryUploadResult,
    FileEncoding,
    FileInfo,
    FileMoved,
    FileRange,
    FileWriteMode,
    FileWritten,
)
from mpp.internal import file_requests as wire
from mpp.internal.client_context import ClientContext
from mpp.internal.portal import SyncRuntime


class ProjectFiles:
    def __init__(self, runtime: SyncRuntime, context: ClientContext, project: str) -> None:
        self._runtime = runtime
        self._context = context
        self._project = project
        self._inner = AsyncProjectFiles(context, project)

    def write(
        self,
        path: str,
        content: bytes | str,
        *,
        mode: FileWriteMode = FileWriteMode.REPLACE,
        create_parents: bool = True,
        if_version: str | None = None,
    ) -> FileWritten:
        return self._runtime.run(
            self._inner.write(path, content, mode=mode, create_parents=create_parents, if_version=if_version)
        )

    def append(self, path: str, content: bytes | str, *, create_parents: bool = True) -> FileWritten:
        return self._runtime.run(self._inner.append(path, content, create_parents=create_parents))

    def upload(self, path: str, source: BinaryIO | Iterable[bytes]) -> FileWritten:
        return self._runtime.run(self._inner.upload(path, source))

    def upload_directory(
        self, local: str | os.PathLike[str], remote: str, *, delete_extra: bool = False
    ) -> DirectoryUploadResult:
        return self._runtime.run(self._inner.upload_directory(local, remote, delete_extra=delete_extra))

    def read_range(
        self, path: str, offset: int = 0, length: int | None = None, *, encoding: FileEncoding = FileEncoding.BASE64
    ) -> FileRange:
        return self._runtime.run(self._inner.read_range(path, offset, length, encoding=encoding))

    def read(self, path: str) -> bytes:
        return self._runtime.run(self._inner.read(path))

    def read_text(self, path: str, encoding: str = "utf-8") -> str:
        return self._runtime.run(self._inner.read_text(path, encoding))

    def download(self, path: str, target: BinaryIO) -> None:
        self._runtime.run(self._inner.download(path, target))

    def stat(self, path: str) -> FileInfo:
        return self._runtime.run(self._inner.stat(path))

    def delete(self, path: str, recursive: bool = False) -> int:
        return self._runtime.run(self._inner.delete(path, recursive))

    def move(self, from_: str, to: str, overwrite: bool = False, *, create_parents: bool = True) -> FileMoved:
        return self._runtime.run(self._inner.move(from_, to, overwrite, create_parents=create_parents))

    def make_directory(self, path: str, create_parents: bool = True) -> DirectoryCreated:
        return self._runtime.run(self._inner.make_directory(path, create_parents))

    def list(
        self, path: str = "/", recursive: bool = False, *, page_size: int | None = None, after: str | None = None
    ) -> Iterator[FileInfo]:
        cursor = after
        while True:
            request = wire.list_files(self._project, path, recursive, page_size, cursor)
            entries, cursor = wire.file_page(self._runtime.run(self._context.channel.send("LIST_FILES", request)))
            yield from entries
            if cursor is None:
                return
