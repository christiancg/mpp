from __future__ import annotations

import math
from typing import Any, cast

import pytest

from mpp import GeoPoint, MappingError, MidOps, Update
from mpp.internal.pipeline_encoder import PipelineEncoder

ENCODER = PipelineEncoder()


def test_every_call_returns_a_new_update() -> None:
    base = Update().set("status", "sold")
    extended = base.copy("oldPrice", "price").increment("views", 1).unset("reservedBy")
    assert ENCODER.changes(base) == {"set": [{"fieldName": "status", "value": "sold"}]}
    assert ENCODER.changes(extended) == {
        "set": [
            {"fieldName": "status", "value": "sold"},
            {"fieldName": "oldPrice", "fromField": "price"},
            {"fieldName": "views", "operator": {"type": "SUM", "operands": ["views", 1]}},
        ],
        "unset": ["reservedBy"],
    }
    assert Update().is_empty
    assert not base.is_empty
    assert not Update().unset("a").is_empty


def test_set_takes_none_text_custom_values_and_operations() -> None:
    update = (
        Update()
        .set("note", None)
        .set("price", "$5.00")
        .set("location", GeoPoint(1, 2))
        .set("stock", MidOps.subs("stock", 1))
    )
    assert ENCODER.changes(update)["set"] == [
        {"fieldName": "note", "value": None},
        {"fieldName": "price", "value": "$5.00"},
        {"fieldName": "location", "value": "#geo(1.0,2.0)"},
        {"fieldName": "stock", "operator": {"type": "SUBS", "operands": ["stock", 1]}},
    ]


def test_unset_collects_fields_and_is_sent_alone() -> None:
    assert ENCODER.changes(Update().unset("a", "b").unset("c.d")) == {"unset": ["a", "b", "c.d"]}


def test_a_value_without_a_json_form_names_its_field() -> None:
    with pytest.raises(MappingError, match=r"meta\.raw"):
        ENCODER.changes(Update().set("meta.raw", object()))


@pytest.mark.parametrize("by", [True, "views", None, math.nan, math.inf])
def test_increment_takes_only_finite_numbers(by: Any) -> None:
    with pytest.raises(ValueError, match="finite number"):
        Update().increment("views", by)


def test_field_names_are_checked() -> None:
    unnamed = cast(Any, None)
    with pytest.raises(TypeError):
        Update().set(unnamed, 1)
    with pytest.raises(TypeError):
        Update().copy("a", unnamed)
    with pytest.raises(TypeError):
        Update().increment(unnamed, 1)
    with pytest.raises(TypeError):
        Update().unset("a", unnamed)
    with pytest.raises(ValueError, match="at least one field"):
        Update().unset()
