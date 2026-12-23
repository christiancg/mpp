from __future__ import annotations

from collections.abc import Sequence

from mpp.internal.custom_values import format_custom
from mpp.internal.values_codec import NO_ZONE, EncodeOptions, Json, JsonObject, encode_value
from mpp.query.types import (
    MISSING,
    ArrayOperation,
    CastOperation,
    ComputeField,
    ConjunctionFilter,
    CopyField,
    CountStep,
    DistanceFilter,
    DistinctStep,
    FieldAssignment,
    FieldFilter,
    FieldFunction,
    FieldOperator,
    Filter,
    FilterStep,
    GroupByStep,
    JoinStep,
    LimitStep,
    Literal,
    MapOperation,
    MapStep,
    MidOperation,
    NearestFilter,
    PipelineStep,
    RawStep,
    ReduceStep,
    RegexFilter,
    ScriptFilter,
    ScriptOperation,
    SetField,
    SkipStep,
    SortStep,
    TextFilter,
    WithinFilter,
)
from mpp.query.update import Update

_CUSTOM_OPERATOR = "customOperatorName"


class PipelineEncoder:
    __slots__ = ("_options",)

    def __init__(self, options: EncodeOptions = NO_ZONE) -> None:
        self._options = options

    def steps(self, steps: Sequence[PipelineStep]) -> list[Json]:
        return list[Json](self._step(step) for step in steps)

    def value(self, value: object, path: str = "") -> Json:
        return encode_value(value, path, self._options)

    def changes(self, changes: Update) -> JsonObject:
        if not isinstance(changes, Update):
            raise TypeError(f"changes must be an Update, got {type(changes).__name__}")
        if changes.is_empty:
            raise ValueError("an update needs at least one change")
        encoded: JsonObject = {}
        if changes.assignments:
            encoded["set"] = [self._assignment(assignment) for assignment in changes.assignments]
        if changes.removed:
            encoded["unset"] = list[Json](changes.removed)
        return encoded

    def filter(self, condition: Filter) -> JsonObject:
        if isinstance(condition, FieldFilter):
            return {
                "fieldOperatorType": condition.operator.value,
                "field": condition.field,
                "value": self.value(condition.value, condition.field),
            }
        if isinstance(condition, RegexFilter):
            return self._regex(condition)
        if isinstance(condition, TextFilter):
            return self._text(condition)
        if isinstance(condition, ConjunctionFilter):
            return {
                "conjunctionType": condition.conjunction.value,
                "operators": [self.filter(operand) for operand in condition.operands],
            }
        return self._custom_filter(condition)

    @staticmethod
    def _regex(condition: RegexFilter) -> JsonObject:
        encoded: JsonObject = {
            "fieldOperatorType": FieldOperator.REGEX.value,
            "field": condition.field,
            "value": condition.pattern,
        }
        return encoded if condition.flags is None else {**encoded, "flags": condition.flags}

    @staticmethod
    def _text(condition: TextFilter) -> JsonObject:
        encoded: JsonObject = {
            "fieldOperatorType": FieldOperator.TEXT.value,
            "field": condition.field,
            "value": condition.query,
        }
        if condition.match is not None:
            encoded["match"] = condition.match.value
        return {**encoded, "prefix": True} if condition.prefix else encoded

    @staticmethod
    def _custom_filter(condition: Filter) -> JsonObject:
        if isinstance(condition, DistanceFilter):
            return {
                _CUSTOM_OPERATOR: "distance",
                "field": condition.field,
                "value": format_custom(condition.target),
                "comparator": condition.comparator.value,
                "distance": condition.metres,
            }
        if isinstance(condition, WithinFilter):
            return {
                _CUSTOM_OPERATOR: "within",
                "field": condition.field,
                "polygon": [format_custom(point) for point in condition.polygon],
            }
        if isinstance(condition, NearestFilter):
            encoded: JsonObject = {
                _CUSTOM_OPERATOR: "nearest",
                "field": condition.field,
                "value": format_custom(condition.query),
                "k": condition.k,
            }
            return {**encoded, "exact": True} if condition.is_exact else encoded
        if isinstance(condition, ScriptFilter):
            return {"script": condition.source}
        raise TypeError(f"not a filter: {type(condition).__name__}")

    def _step(self, step: PipelineStep) -> JsonObject:
        match step:
            case FilterStep(filter=condition):
                return {"type": "FILTER", "operator": self.filter(condition)}
            case MapStep(operations=operations):
                return {"type": "MAP", "operators": [self._map_operation(operation) for operation in operations]}
            case GroupByStep(field=field):
                return {"type": "GROUP_BY", "fieldName": field}
            case JoinStep():
                return {
                    "type": "JOIN",
                    "joinCollection": step.collection,
                    "localField": step.local_field,
                    "remoteField": step.remote_field,
                    "asField": step.as_field,
                }
            case CountStep():
                return {"type": "COUNT"}
            case DistinctStep(field=field):
                return self._distinct(field)
            case LimitStep(limit=limit):
                return {"type": "LIMIT", "limit": limit}
            case SkipStep(skip=skip):
                return {"type": "SKIP", "skip": skip}
            case SortStep(field=field, ascending=ascending):
                return {"type": "SORT", "fieldName": field, "ascending": ascending}
            case ReduceStep():
                return self._reduce(step)
            case RawStep(step=raw):
                return {key: self.value(item, key) for key, item in raw.items()}
            case _:
                raise TypeError(f"not a pipeline step: {step!r}")

    @staticmethod
    def _distinct(field: str | None) -> JsonObject:
        encoded: JsonObject = {"type": "DISTINCT"}
        if field is not None:
            encoded["fieldName"] = field
        return encoded

    def _reduce(self, step: ReduceStep) -> JsonObject:
        encoded: JsonObject = {"type": "REDUCE", "script": step.script}
        if step.initial_value is not MISSING:
            encoded["initialValue"] = self.value(step.initial_value, "initialValue")
        if step.result_field is not None:
            encoded["resultField"] = step.result_field
        return encoded

    def _map_operation(self, operation: MapOperation) -> JsonObject:
        encoded: JsonObject = {"fieldName": operation.field}
        if operation.operation is not None:
            encoded["operator"] = self._mid_operation(operation.operation)
        if operation.condition is not None:
            encoded["condition"] = self.filter(operation.condition)
        return encoded

    def _assignment(self, assignment: FieldAssignment) -> JsonObject:
        match assignment:
            case SetField(field=field, value=value):
                return {"fieldName": field, "value": self.value(value, field)}
            case CopyField(field=field, from_field=from_field):
                return {"fieldName": field, "fromField": from_field}
            case ComputeField(field=field, operation=operation):
                return {"fieldName": field, "operator": self._mid_operation(operation)}

    def _mid_operation(self, operation: MidOperation) -> JsonObject:
        match operation:
            case ArrayOperation():
                return {
                    "type": operation.operator.value,
                    "operands": [self._operand(operand) for operand in operation.operands],
                }
            case FieldFunction():
                return {"type": operation.function, "operand": operation.field}
            case CastOperation():
                encoded: JsonObject = {"type": "CAST", "fieldName": operation.field, "toType": operation.type.value}
                if operation.custom_type is not None:
                    encoded["customTypeName"] = operation.custom_type.value
                return encoded
            case ScriptOperation():
                return {"type": "SCRIPT", "script": operation.source}
            case _:
                raise TypeError(f"not a map operation: {operation!r}")

    def _operand(self, operand: object) -> Json:
        if isinstance(operand, Literal):
            return Literal.WIRE_PREFIX + operand.text
        if isinstance(operand, str):
            return operand
        return self.value(operand)
