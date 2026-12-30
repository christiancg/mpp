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
    FieldFunctionOperation,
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
        if changes.removals:
            encoded["unset"] = list[Json](changes.removals)
        return encoded

    def filter(self, filter_: Filter) -> JsonObject:
        if isinstance(filter_, FieldFilter):
            return {
                "fieldOperatorType": filter_.operator.value,
                "field": filter_.field,
                "value": self.value(filter_.value, filter_.field),
            }
        if isinstance(filter_, RegexFilter):
            return self._regex(filter_)
        if isinstance(filter_, TextFilter):
            return self._text(filter_)
        if isinstance(filter_, ConjunctionFilter):
            return {
                "conjunctionType": filter_.conjunction.value,
                "operators": [self.filter(operand) for operand in filter_.operands],
            }
        return self._custom_filter(filter_)

    @staticmethod
    def _regex(filter_: RegexFilter) -> JsonObject:
        encoded: JsonObject = {
            "fieldOperatorType": FieldOperator.REGEX.value,
            "field": filter_.field,
            "value": filter_.pattern,
        }
        return encoded if filter_.flags is None else {**encoded, "flags": filter_.flags}

    @staticmethod
    def _text(filter_: TextFilter) -> JsonObject:
        encoded: JsonObject = {
            "fieldOperatorType": FieldOperator.TEXT.value,
            "field": filter_.field,
            "value": filter_.query,
        }
        if filter_.match is not None:
            encoded["match"] = filter_.match.value
        return {**encoded, "prefix": True} if filter_.prefix else encoded

    @staticmethod
    def _custom_filter(filter_: Filter) -> JsonObject:
        if isinstance(filter_, DistanceFilter):
            return {
                _CUSTOM_OPERATOR: "distance",
                "field": filter_.field,
                "value": format_custom(filter_.target),
                "comparator": filter_.comparator.value,
                "distance": filter_.metres,
            }
        if isinstance(filter_, WithinFilter):
            return {
                _CUSTOM_OPERATOR: "within",
                "field": filter_.field,
                "polygon": [format_custom(point) for point in filter_.polygon],
            }
        if isinstance(filter_, NearestFilter):
            encoded: JsonObject = {
                _CUSTOM_OPERATOR: "nearest",
                "field": filter_.field,
                "value": format_custom(filter_.query),
                "k": filter_.k,
            }
            return {**encoded, "exact": True} if filter_.is_exact else encoded
        if isinstance(filter_, ScriptFilter):
            return {"script": filter_.source}
        raise TypeError(f"not a filter: {type(filter_).__name__}")

    def _step(self, step: PipelineStep) -> JsonObject:
        match step:
            case FilterStep(filter=filter_):
                return {"type": "FILTER", "operator": self.filter(filter_)}
            case MapStep(operations=operations):
                return {"type": "MAP", "operators": [self._map_operation(operation) for operation in operations]}
            case GroupByStep(field=field):
                return {"type": "GROUP_BY", "field": field}
            case JoinStep():
                return {
                    "type": "JOIN",
                    "joinCollection": step.collection,
                    "localField": step.local_field,
                    "remoteField": step.remote_field,
                    "resultField": step.result_field,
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
                return {"type": "SORT", "field": field, "ascending": ascending}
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
            encoded["field"] = field
        return encoded

    def _reduce(self, step: ReduceStep) -> JsonObject:
        encoded: JsonObject = {"type": "REDUCE", "script": step.script}
        if step.initial_value is not MISSING:
            encoded["initialValue"] = self.value(step.initial_value, "initialValue")
        if step.result_field is not None:
            encoded["resultField"] = step.result_field
        return encoded

    def _map_operation(self, operation: MapOperation) -> JsonObject:
        encoded: JsonObject = {"field": operation.field}
        if operation.operation is not None:
            encoded["operator"] = self._mid_operation(operation.operation)
        if operation.condition is not None:
            encoded["condition"] = self.filter(operation.condition)
        return encoded

    def _assignment(self, assignment: FieldAssignment) -> JsonObject:
        match assignment:
            case SetField(field=field, value=value):
                return {"field": field, "value": self.value(value, field)}
            case CopyField(field=field, from_field=from_field):
                return {"field": field, "fromField": from_field}
            case ComputeField(field=field, operation=operation):
                return {"field": field, "operator": self._mid_operation(operation)}

    def _mid_operation(self, operation: MidOperation) -> JsonObject:
        match operation:
            case ArrayOperation():
                return {
                    "type": operation.operator.value,
                    "operands": [self._operand(operand) for operand in operation.operands],
                }
            case FieldFunctionOperation():
                return {"type": operation.function.value, "operand": operation.field}
            case CastOperation():
                encoded: JsonObject = {"type": "CAST", "field": operation.field, "toType": operation.type.value}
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
