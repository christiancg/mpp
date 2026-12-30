from __future__ import annotations

from mpp.query.types import (
    ArrayOperation,
    CastOperation,
    FieldFunctionOperation,
    MapOperation,
    MidOperation,
    ScriptOperation,
)

_MID_OPERATIONS = (ArrayOperation, FieldFunctionOperation, CastOperation, ScriptOperation)


class MapOps:
    __slots__ = ()

    @staticmethod
    def set(field: str, operation: MidOperation) -> MapOperation:
        if not isinstance(operation, _MID_OPERATIONS):
            raise TypeError("MapOps.set takes an operation from MidOps")
        return MapOperation(field, operation)

    @staticmethod
    def remove(field: str) -> MapOperation:
        return MapOperation(field)
