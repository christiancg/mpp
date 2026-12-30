from __future__ import annotations

import base64
from collections.abc import Callable

from mpp.internal.values_codec import JsonObject
from tests.support.recording_channel import error, ok

Hook = Callable[[JsonObject], "JsonObject | None"]


class FakeFiles:
    def __init__(self) -> None:
        self.files: dict[str, bytes] = {}
        self.folders: set[str] = set()
        self.versions: dict[str, int] = {}
        self.clock = 0
        self.hook: Hook = lambda request: None

    def put(self, path: str, data: bytes) -> str:
        self.clock += 1
        self.files[path] = data
        self.versions[path] = self.clock
        return str(self.clock)

    def __call__(self, request: JsonObject) -> JsonObject:
        hooked = self.hook(request)
        if hooked is not None:
            return hooked
        kind = request["type"]
        if kind == "WRITE_FILE":
            return self._write(request)
        if kind == "READ_FILE":
            return self._read(request)
        if kind == "MOVE_FILE":
            return self._move(request)
        if kind == "DELETE_FILE":
            return self._delete(request)
        if kind == "MAKE_DIRECTORY":
            return self._make_directory(request)
        return self._list(request)

    def _make_directory(self, request: JsonObject) -> JsonObject:
        path = str(request["path"])
        segments = [segment for segment in path.split("/") if segment]
        missing = ["/" + "/".join(segments[:depth]) for depth in range(1, len(segments) + 1)]
        created = [folder for folder in missing if folder not in self.folders]
        self.folders.update(created)
        return ok(request, path=path, version=str(self.clock), createdCount=len(created))

    def _delete(self, request: JsonObject) -> JsonObject:
        path = str(request["path"])
        if path not in self.folders:
            return ok(request, deletedCount=1 if self.files.pop(path, None) is not None else 0)
        inside = [name for name in [*self.files, *self.folders] if name.startswith(path + "/")]
        if inside and request["recursive"] is not True:
            return error(request, "ERROR", "409-22")
        for name in inside:
            self.files.pop(name, None)
            self.folders.discard(name)
        self.folders.discard(path)
        return ok(request, deletedCount=len(inside) + 1)

    def _write(self, request: JsonObject) -> JsonObject:
        path = str(request["path"])
        content = str(request["content"])
        data = content.encode("utf-8") if request["encoding"] == "utf8" else base64.b64decode(content)
        if request["mode"] == "CREATE" and path in self.files:
            return error(request, "ERROR", "409-20")
        if request["mode"] == "APPEND":
            data = self.files.get(path, b"") + data
        version = self.put(path, data)
        return ok(request, path=path, version=version, size=len(data))

    def _read(self, request: JsonObject) -> JsonObject:
        path = str(request["path"])
        if path not in self.files:
            return error(request, "NOT_FOUND", "404-14")
        data = self.files[path]
        offset = int(str(request["offset"]))
        length = request.get("length")
        end = len(data) if length is None else offset + int(str(length))
        window = data[offset:end]
        utf8 = request["encoding"] == "utf8"
        content = window.decode("utf-8") if utf8 else base64.b64encode(window).decode("ascii")
        return ok(
            request,
            path=path,
            version=str(self.versions[path]),
            size=len(data),
            offset=offset,
            content=content,
            encoding=request["encoding"],
            eof=end >= len(data),
        )

    def _move(self, request: JsonObject) -> JsonObject:
        source, target = str(request["from"]), str(request["to"])
        if target in self.files and request["overwrite"] is not True:
            return error(request, "ERROR", "409-20")
        version = self.put(target, self.files.pop(source))
        return ok(request, path=target, version=version, moved=1)

    @staticmethod
    def _listed(request: JsonObject, name: str) -> bool:
        prefix = str(request.get("path") or "/").rstrip("/") + "/"
        if not name.startswith(prefix) or name <= str(request.get("after") or ""):
            return False
        return request.get("recursive") is True or "/" not in name[len(prefix) :]

    def _entry(self, name: str) -> JsonObject:
        if name in self.folders:
            return {"path": name, "kind": "DIRECTORY", "size": 0, "version": "1", "modifiedAt": 7}
        return {"path": name, "kind": "FILE", "size": len(self.files[name]), "version": "1", "modifiedAt": 7}

    def _list(self, request: JsonObject) -> JsonObject:
        names = sorted(name for name in [*self.files, *self.folders] if self._listed(request, name))
        limit = int(str(request.get("limit") or 10000))
        page = names[:limit]
        entries = [self._entry(name) for name in page]
        return ok(request, entries=entries, next=page[-1] if len(names) > limit else None)
