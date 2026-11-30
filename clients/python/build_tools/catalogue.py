from __future__ import annotations

import json
import sys
from collections.abc import Callable, Sequence
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
PROTOCOL = ROOT.parent / "protocol"
PACKAGE = ROOT / "src" / "mpp"


def _read(name: str) -> dict[str, Any]:
    loaded: dict[str, Any] = json.loads((PROTOCOL / name).read_text(encoding="utf-8"))
    return loaded


def _tuple_block(name: str, rows: Sequence[tuple[object, ...]]) -> list[str]:
    return [f"{name} = (", *(f"    {row!r}," for row in rows), ")", ""]


def _enum_block(name: str, members: list[tuple[str, str]]) -> list[str]:
    return [f"class {name}(StrEnum):", *(f"    {member} = {value!r}" for member, value in members), "", ""]


def _header() -> list[str]:
    return ["from enum import StrEnum", "", ""]


def render_operations() -> str:
    operations = _read("operations.json")["operations"]
    custom_types = _read("custom-types.json")
    lines = [
        *_header(),
        *_enum_block("Operation", [(entry["name"], entry["name"]) for entry in operations]),
        f"DETECTION_REGEX = {custom_types['detectionRegex']!r}",
        "",
        f"GEO_DISTANCE_COMPARATORS = {tuple(custom_types['geoDistanceComparators'])!r}",
        "",
        *_tuple_block(
            "CUSTOM_TYPES",
            [
                (entry["name"], tuple(entry["predicateOperators"]), tuple(entry["rankingOperators"]))
                for entry in custom_types["types"]
            ],
        ),
        *_tuple_block(
            "OPERATIONS",
            [
                (entry["name"], entry["scope"], entry["adminOnly"], entry["allowedInTransaction"])
                for entry in operations
            ],
        ),
    ]
    return "\n".join(lines)


def render_error_codes() -> str:
    error_codes = _read("error-codes.json")["errorCodes"]
    lines = [
        *_header(),
        *_enum_block("ErrorCode", [(entry["name"], entry["code"]) for entry in error_codes]),
        *_tuple_block(
            "ERROR_CODES",
            [
                (entry["name"], entry["code"], entry["status"], entry["retryable"], entry["message"])
                for entry in error_codes
            ],
        ),
    ]
    return "\n".join(lines)


TARGETS: dict[Path, Callable[[], str]] = {
    PACKAGE / "_catalogue.py": render_operations,
    PACKAGE / "_error_catalogue.py": render_error_codes,
}


def _current(target: Path) -> str | None:
    return target.read_text(encoding="utf-8") if target.exists() else None


def main(arguments: list[str]) -> int:
    if arguments == ["--write"]:
        for target, render in TARGETS.items():
            target.write_text(render(), encoding="utf-8")
        return 0
    if arguments == ["--check"]:
        stale = [target for target, render in TARGETS.items() if _current(target) != render()]
        for target in stale:
            sys.stderr.write(f"{target} differs from clients/protocol; run build_tools/catalogue.py --write\n")
        return 1 if stale else 0
    sys.stderr.write("usage: catalogue.py --write | --check\n")
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
