from __future__ import annotations

import os
import sys
from pathlib import Path

import pytest

from mpp import AsyncProject, AsyncProjectFiles, DirectoryUploadResult, FileInfo, FileKind
from mpp.internal.directory_upload import local_tree, normalised, top_most_extras
from mpp.internal.values_codec import JsonObject
from tests.support.fake_files import FakeFiles
from tests.support.recording_channel import RecordingChannel, error, recording_context

POSIX_ONLY = pytest.mark.skipif(sys.platform == "win32", reason="symbolic links and modes need POSIX")


def _faked() -> tuple[RecordingChannel, FakeFiles, AsyncProjectFiles]:
    channel = RecordingChannel()
    fake = FakeFiles()
    channel.replies = fake
    return channel, fake, AsyncProject(recording_context(channel), "shop").files()


def _tree(root: Path, files: dict[str, bytes], directories: tuple[str, ...] = ()) -> Path:
    for directory in directories:
        (root / directory).mkdir(parents=True, exist_ok=True)
    for name, data in files.items():
        (root / name).parent.mkdir(parents=True, exist_ok=True)
        (root / name).write_bytes(data)
    return root


def _summary(channel: RecordingChannel) -> list[tuple[str, str]]:
    found = []
    for request in channel.requests:
        if request["type"] == "MAKE_DIRECTORY":
            found.append(("MAKE_DIRECTORY", str(request["path"])))
        elif request["type"] == "MOVE_FILE":
            found.append(("MOVE_FILE", str(request["to"])))
        elif request["type"] == "DELETE_FILE":
            found.append(("DELETE_FILE", f"{request['path']} recursive={request['recursive']}"))
        elif request["type"] == "LIST_FILES":
            found.append(("LIST_FILES", str(request["path"])))
    return found


async def test_directories_go_first_then_every_file_in_path_order(tmp_path: Path) -> None:
    local = _tree(tmp_path, {"b/c.txt": b"c", "a.txt": b"a", "z/e.bin": b"\x00\x01"}, ("b/d/empty",))
    channel, fake, files = _faked()
    result = await files.upload_directory(local, "/site")
    assert result == DirectoryUploadResult(uploaded_count=3, deleted_count=0)
    assert _summary(channel) == [
        ("MAKE_DIRECTORY", "/site"),
        ("MAKE_DIRECTORY", "/site/b"),
        ("MAKE_DIRECTORY", "/site/b/d"),
        ("MAKE_DIRECTORY", "/site/b/d/empty"),
        ("MAKE_DIRECTORY", "/site/z"),
        ("MOVE_FILE", "/site/a.txt"),
        ("MOVE_FILE", "/site/b/c.txt"),
        ("MOVE_FILE", "/site/z/e.bin"),
    ]
    assert all(request["createParents"] is True for request in channel.requests if request["type"] == "MAKE_DIRECTORY")
    assert fake.files == {"/site/a.txt": b"a", "/site/b/c.txt": b"c", "/site/z/e.bin": b"\x00\x01"}
    assert "/site/b/d/empty" in fake.directories


async def test_the_root_and_untidy_remote_paths_are_normalised(tmp_path: Path) -> None:
    local = _tree(tmp_path, {"index.html": b"<p>"})
    channel, fake, files = _faked()
    await files.upload_directory(local, "/")
    await files.upload_directory(str(local), "www//assets/")
    assert _summary(channel) == [
        ("MAKE_DIRECTORY", "/"),
        ("MOVE_FILE", "/index.html"),
        ("MAKE_DIRECTORY", "/www/assets"),
        ("MOVE_FILE", "/www/assets/index.html"),
    ]
    assert set(fake.files) == {"/index.html", "/www/assets/index.html"}


async def test_files_travel_in_chunks_through_a_hidden_sibling(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr("mpp.aio.files.CHUNK_BYTES", 4)
    local = _tree(tmp_path, {"big.bin": b"0123456789", "empty.bin": b""})
    channel, fake, files = _faked()
    await files.upload_directory(local, "/data")
    writes = [(request["path"], request["mode"]) for request in channel.requests if request["type"] == "WRITE_FILE"]
    assert [mode for _, mode in writes] == ["CREATE", "APPEND", "APPEND", "CREATE"]
    assert str(writes[0][0]).startswith("/data/.big.bin.upload-")
    assert fake.files == {"/data/big.bin": b"0123456789", "/data/empty.bin": b""}


async def test_a_local_path_that_is_not_a_directory_sends_nothing(tmp_path: Path) -> None:
    single = tmp_path / "file.txt"
    single.write_text("x")
    channel, _, files = _faked()
    with pytest.raises(NotADirectoryError, match="is not a directory"):
        await files.upload_directory(single, "/site")
    with pytest.raises(NotADirectoryError):
        await files.upload_directory(tmp_path / "missing", "/site")
    assert channel.requests == []


async def test_the_first_failure_stops_the_walk(tmp_path: Path) -> None:
    local = _tree(tmp_path, {"a.txt": b"a", "b.txt": b"b", "c.txt": b"c"})
    channel, fake, files = _faked()

    def refuse(request: JsonObject) -> JsonObject | None:
        if request["type"] == "MOVE_FILE" and request["to"] == "/site/b.txt":
            return error(request, "ERROR", "413-3")
        return None

    fake.hook = refuse
    with pytest.raises(Exception, match="413-3"):
        await files.upload_directory(local, "/site", delete_extra=True)
    assert not any("c.txt" in str(request.get("path")) for request in channel.requests)
    assert all(request["type"] != "LIST_FILES" for request in channel.requests)
    assert set(fake.files) == {"/site/a.txt"}


async def test_delete_extra_deletes_only_the_top_most_extras_and_sums_the_counts(tmp_path: Path) -> None:
    local = _tree(tmp_path, {"a.txt": b"new", "b/keep.txt": b"k"})
    channel, fake, files = _faked()
    for directory in ("/site/b", "/site/old/y", "/site/a-c", "/other"):
        fake(
            {"type": "MAKE_DIRECTORY", "path": directory, "createParents": True},
        )
    for name in ("/site/a.txt", "/site/b/stale.txt", "/site/old/x", "/site/old/y/z", "/site/a-c/q", "/other/q"):
        fake.put(name, b"old")
    result = await files.upload_directory(local, "/site", delete_extra=True)
    assert result == DirectoryUploadResult(uploaded_count=2, deleted_count=7)
    assert _summary(channel)[-4:] == [
        ("LIST_FILES", "/site"),
        ("DELETE_FILE", "/site/a-c recursive=True"),
        ("DELETE_FILE", "/site/b/stale.txt recursive=False"),
        ("DELETE_FILE", "/site/old recursive=True"),
    ]
    assert fake.files == {"/site/a.txt": b"new", "/site/b/keep.txt": b"k", "/other/q": b"old"}
    assert fake.directories == {"/site", "/site/b", "/other"}


async def test_delete_extra_matches_the_listing_after_a_parent_segment(tmp_path: Path) -> None:
    local = _tree(tmp_path, {"keep.txt": b"k"})
    channel, fake, files = _faked()
    fake.put("/site/extra.txt", b"x")
    result = await files.upload_directory(local, "/site/./old/../", delete_extra=True)
    assert result == DirectoryUploadResult(uploaded_count=1, deleted_count=1)
    assert _summary(channel)[-2:] == [("LIST_FILES", "/site"), ("DELETE_FILE", "/site/extra.txt recursive=False")]
    assert fake.files == {"/site/keep.txt": b"k"}


async def test_delete_extra_pages_through_the_listing(tmp_path: Path) -> None:
    local = _tree(tmp_path, {"keep.txt": b"k"})
    channel, fake, files = _faked()
    original = fake._list

    def paged(request: JsonObject) -> JsonObject | None:
        return original({**request, "limit": 1}) if request["type"] == "LIST_FILES" else None

    fake.hook = paged
    fake.put("/site/x", b"1")
    fake.put("/site/y", b"2")
    result = await files.upload_directory(local, "/site", delete_extra=True)
    assert result.deleted_count == 2
    assert [request.get("after") for request in channel.requests if request["type"] == "LIST_FILES"] == [
        None,
        "/site/keep.txt",
        "/site/x",
    ]


@POSIX_ONLY
async def test_a_link_to_a_file_is_uploaded_and_a_link_to_a_directory_is_skipped(tmp_path: Path) -> None:
    outside = _tree(tmp_path / "outside", {"shared.txt": b"shared", "deep/inner.txt": b"inner"})
    local = _tree(tmp_path / "local", {"own.txt": b"own"})
    (local / "file-link.txt").symlink_to(outside / "shared.txt")
    (local / "directory-link").symlink_to(outside / "deep", target_is_directory=True)
    (local / "loop").symlink_to(local, target_is_directory=True)
    (local / "dangling").symlink_to(tmp_path / "nowhere")
    _, fake, files = _faked()
    result = await files.upload_directory(local, "/site")
    assert result.uploaded_count == 2
    assert fake.files == {"/site/file-link.txt": b"shared", "/site/own.txt": b"own"}
    assert fake.directories == {"/site"}


@POSIX_ONLY
def test_an_unreadable_directory_raises(tmp_path: Path) -> None:
    locked = _tree(tmp_path, {"locked/a.txt": b"a"}) / "locked"
    locked.chmod(0)
    try:
        if os.access(locked, os.R_OK):
            pytest.skip("running with permissions that read any directory")
        with pytest.raises(PermissionError):
            local_tree(tmp_path)
    finally:
        locked.chmod(0o700)


def test_normalised_drops_empty_and_dot_segments_and_resolves_parents() -> None:
    assert normalised("/") == "/"
    assert normalised("") == "/"
    assert normalised("site/") == "/site"
    assert normalised("//site//") == "/site"
    assert normalised("a/./b/../c") == "/a/c"
    assert normalised("/x/..") == "/"
    assert normalised("../x") == "/../x"
    assert normalised("../../x") == "/../../x"


def test_top_most_extras_skip_only_entries_under_a_deleted_directory(tmp_path: Path) -> None:
    def entry(path: str, kind: FileKind = FileKind.FILE) -> FileInfo:
        return FileInfo(path, kind, 0, "1", 0)

    tree = local_tree(_tree(tmp_path, {"kept/file.txt": b"k"}))
    rows = [
        entry("/a", FileKind.DIRECTORY),
        entry("/a-c"),
        entry("/a/b"),
        entry("/a/b/c"),
        entry("/kept", FileKind.DIRECTORY),
        entry("/kept/file.txt"),
    ]
    assert [row.path for row in top_most_extras("/", rows, tree)] == ["/a", "/a-c"]
    assert top_most_extras("/r", [entry("/elsewhere")], tree) == []
