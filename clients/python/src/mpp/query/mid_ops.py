from __future__ import annotations

from collections.abc import Sequence

from mpp.query.types import (
    ArrayOperation,
    ArrayOperator,
    CastOperation,
    CastType,
    FieldFunction,
    FieldFunctionOperation,
    Literal,
    MidOperation,
    ScriptOperation,
    require_text,
)
from mpp.values.custom_type import CustomType


def _array(operator: ArrayOperator, operands: Sequence[object]) -> MidOperation:
    if not operands:
        raise ValueError(f"{operator} needs at least one operand")
    return ArrayOperation(operator, tuple(operands))


class MidOps:
    __slots__ = ()

    @staticmethod
    def avg(*operands: object) -> MidOperation:
        return _array(ArrayOperator.AVG, operands)

    @staticmethod
    def sum(*operands: object) -> MidOperation:
        return _array(ArrayOperator.SUM, operands)

    @staticmethod
    def subtract(*operands: object) -> MidOperation:
        return _array(ArrayOperator.SUBTRACT, operands)

    @staticmethod
    def max(*operands: object) -> MidOperation:
        return _array(ArrayOperator.MAX, operands)

    @staticmethod
    def min(*operands: object) -> MidOperation:
        return _array(ArrayOperator.MIN, operands)

    @staticmethod
    def multiply(*operands: object) -> MidOperation:
        return _array(ArrayOperator.MULTIPLY, operands)

    @staticmethod
    def divide(*operands: object) -> MidOperation:
        return _array(ArrayOperator.DIVIDE, operands)

    @staticmethod
    def pow(*operands: object) -> MidOperation:
        return _array(ArrayOperator.POW, operands)

    @staticmethod
    def root(*operands: object) -> MidOperation:
        return _array(ArrayOperator.ROOT, operands)

    @staticmethod
    def concat(*operands: object) -> MidOperation:
        return _array(ArrayOperator.CONCAT, operands)

    @staticmethod
    def literal(text: str) -> Literal:
        return Literal(require_text(text, "text"))

    @staticmethod
    def abs(field: str) -> MidOperation:
        return FieldFunctionOperation(FieldFunction.ABS, require_text(field, "field"))

    @staticmethod
    def size(field: str) -> MidOperation:
        return FieldFunctionOperation(FieldFunction.SIZE, require_text(field, "field"))

    @staticmethod
    def cast(field: str, type_: CastType | CustomType) -> MidOperation:
        if isinstance(type_, CastType) and type_ is not CastType.CUSTOM:
            return CastOperation(require_text(field, "field"), type_, None)
        if isinstance(type_, CustomType):
            return CastOperation(require_text(field, "field"), CastType.CUSTOM, type_)
        raise TypeError(f"cast takes a CastType other than CUSTOM, or a CustomType such as CustomType.GEO: {type_!r}")

    @staticmethod
    def script(source: str) -> MidOperation:
        return ScriptOperation(require_text(source, "source"))
