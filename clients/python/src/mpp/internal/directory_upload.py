from __future__ import annotations

import os
from collections.abc import Iterable
from dataclasses import dataclass
from pathlib import Path

from mpp.file_types import FileInfo

_ROOT = "/"


@dataclass(frozen=True, slots=True)
class LocalTree:
    root: str
    directories: tuple[str, ...]
    files: tuple[str, ...]
    known: frozenset[str]

    def local_path(self, relative: str) -> str:
        return os.path.join(self.root, *relative.split("/"))


def _raise(error: OSError) -> None:
    raise error


def _relative(root: str, directory: str, name: str) -> str:
    inside = os.path.relpath(os.path.join(directory, name), root)
    return "/".join(inside.split(os.sep))


def local_tree(local: str | os.PathLike[str]) -> LocalTree:
    root = str(Path(local))
    if not os.path.isdir(root):
        raise NotADirectoryError(f"{root} is not a directory")
    directories: list[str] = []
    files: list[str] = []
    for directory, dirnames, filenames in os.walk(root, onerror=_raise, followlinks=False):
        dirnames[:] = [name for name in dirnames if not os.path.islink(os.path.join(directory, name))]
        directories.extend(_relative(root, directory, name) for name in dirnames)
        files.extend(
            _relative(root, directory, name) for name in filenames if os.path.isfile(os.path.join(directory, name))
        )
    return LocalTree(root, tuple(sorted(directories)), tuple(sorted(files)), frozenset(directories) | frozenset(files))


def normalised(remote: str) -> str:
    segments: list[str] = []
    for segment in remote.split("/"):
        if segment in ("", "."):
            continue
        if segment == ".." and segments and segments[-1] != "..":
            segments.pop()
            continue
        segments.append(segment)
    return _ROOT + "/".join(segments)


def joined(remote: str, relative: str) -> str:
    return f"{remote.rstrip('/')}/{relative}"


def top_most_extras(remote: str, entries: Iterable[FileInfo], tree: LocalTree) -> list[FileInfo]:
    prefix = joined(remote, "")
    extra_directories: set[str] = set()
    extras: list[FileInfo] = []
    for entry in entries:
        if not entry.path.startswith(prefix):
            continue
        relative = entry.path[len(prefix) :]
        if relative in tree.known or _under_any(relative, extra_directories):
            continue
        extras.append(entry)
        if entry.is_directory:
            extra_directories.add(relative)
    return extras


def _under_any(relative: str, directories: set[str]) -> bool:
    segments = relative.split("/")
    return any("/".join(segments[:depth]) in directories for depth in range(1, len(segments)))
