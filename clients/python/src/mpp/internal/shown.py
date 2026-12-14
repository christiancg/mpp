from __future__ import annotations

import reprlib

_LIMIT = 200
_SHOWN = reprlib.Repr()
_SHOWN.maxstring = _LIMIT
_SHOWN.maxother = _LIMIT


def shown(value: object) -> str:
    return _SHOWN.repr(value)
