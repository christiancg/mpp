from __future__ import annotations

import math
from dataclasses import dataclass

from mpp.query.mid_ops import MidOps
from mpp.query.types import (
    ArrayOperation,
    CastOperation,
    ComputeField,
    CopyField,
    FieldAssignment,
    FieldFunctionOperation,
    ScriptOperation,
    SetField,
    require_text,
)


@dataclass(frozen=True, slots=True)
class Update:
    assignments: tuple[FieldAssignment, ...] = ()
    removals: tuple[str, ...] = ()

    @property
    def is_empty(self) -> bool:
        return not self.assignments and not self.removals

    def set(self, field: str, value: object) -> Update:
        name = require_text(field, "field")
        if isinstance(value, ArrayOperation | FieldFunctionOperation | CastOperation | ScriptOperation):
            return self._assign(ComputeField(name, value))
        return self._assign(SetField(name, value))

    def copy(self, field: str, from_field: str) -> Update:
        return self._assign(CopyField(require_text(field, "field"), require_text(from_field, "from_field")))

    def increment(self, field: str, by: float) -> Update:
        if isinstance(by, bool) or not isinstance(by, int | float) or not math.isfinite(by):
            raise ValueError(f"increment needs a finite number: {by!r}")
        return self.set(field, MidOps.sum(require_text(field, "field"), by))

    def unset(self, *fields: str) -> Update:
        if not fields:
            raise ValueError("unset needs at least one field")
        return Update(self.assignments, (*self.removals, *(require_text(field, "field") for field in fields)))

    def _assign(self, assignment: FieldAssignment) -> Update:
        return Update((*self.assignments, assignment), self.removals)
