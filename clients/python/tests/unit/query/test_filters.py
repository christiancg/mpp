from __future__ import annotations

from typing import Any, cast

import pytest

from mpp import (
    CastOperation,
    CastType,
    Conjunction,
    ConjunctionFilter,
    CustomType,
    DistanceFilter,
    FieldFilter,
    FieldOperator,
    GeoDistanceComparator,
    GeoPoint,
    MapOps,
    MidOps,
    RegexFilter,
    TextFilter,
    TextMatch,
    Vector,
    and_,
    distance,
    field,
    nearest,
    nor,
    or_,
    within,
    xor,
)
from mpp.internal.pipeline_encoder import PipelineEncoder


def test_the_operator_aliases_build_the_method_filters() -> None:
    total = field("total")
    assert (total > 1) == total.gt(1)
    assert (total >= 1) == total.gte(1)
    assert (total < 1) == total.lt(1)
    assert (total <= 1) == total.lte(1)
    assert (1 < total) == total.gt(1)
    assert total.ne(1) == FieldFilter(FieldOperator.NOT_EQUALS, "total", 1)
    assert total.in_(1, 2) == FieldFilter(FieldOperator.IN, "total", (1, 2))
    assert total.not_in() == FieldFilter(FieldOperator.NOT_IN, "total", ())
    assert total.contains("a") == FieldFilter(FieldOperator.CONTAINS, "total", "a")
    assert total.eq(None) == FieldFilter(FieldOperator.EQUALS, "total", None)
    assert total.field == "total"
    assert repr(total) == "field('total')"


def test_and_and_or_flatten_their_left_side() -> None:
    a, b, c = field("a").eq(1), field("b").eq(2), field("c").eq(3)
    assert a & b & c == and_(a, b, c)
    assert a | b | c == or_(a, b, c)
    assert (a & b) | c == or_(and_(a, b), c)


def test_xor_nests_and_invert_is_a_single_nor() -> None:
    a, b, c = field("a").eq(1), field("b").eq(2), field("c").eq(3)
    assert a ^ b ^ c == xor(xor(a, b), c)
    assert ~a == nor(a)
    assert ~a == ConjunctionFilter(Conjunction.NOR, (a,))


def test_conjunctions_need_filters() -> None:
    with pytest.raises(ValueError, match="at least one operand"):
        and_()
    with pytest.raises(TypeError, match="eq\\(value\\)"):
        and_(cast(Any, field("a") == 1))


def test_geo_and_vector_filters_validate_their_arguments() -> None:
    point = GeoPoint(1, 2)
    exact = distance("loc", point, GeoDistanceComparator.EQUALS, 0)
    assert isinstance(exact, DistanceFilter)
    assert exact.metres == 0
    with pytest.raises(ValueError, match="non-negative"):
        distance("loc", point, GeoDistanceComparator.EQUALS, -1)
    with pytest.raises(ValueError):
        distance("loc", point, GeoDistanceComparator.EQUALS, True)
    with pytest.raises(TypeError, match="GeoPoint"):
        distance("loc", cast(Any, (1, 2)), GeoDistanceComparator.EQUALS, 1)
    with pytest.raises(ValueError, match="at least 3 points"):
        within("loc", point, point)
    with pytest.raises(TypeError, match="polygon point"):
        within("loc", point, point, cast(Any, (1, 2)))
    with pytest.raises(ValueError, match="k > 0"):
        nearest("emb", Vector.of(1), 0)
    with pytest.raises(TypeError, match="Vector"):
        nearest("emb", cast(Any, [1.0]), 1)
    assert nearest("emb", Vector.of(1), 2).exact().is_exact
    with pytest.raises(TypeError, match="field must be a string"):
        field(cast(Any, 3))


def test_mid_and_map_operations_validate() -> None:
    with pytest.raises(ValueError, match="at least one operand"):
        MidOps.sum()
    with pytest.raises(TypeError, match="JSON_CUSTOM"):
        MidOps.cast("raw", CastType.JSON_CUSTOM)
    with pytest.raises(TypeError):
        MidOps.cast("raw", cast(Any, "geo"))
    geo = MidOps.cast("raw", CustomType.GEO)
    assert isinstance(geo, CastOperation)
    assert geo.custom_type is CustomType.GEO
    with pytest.raises(TypeError, match="MidOps"):
        MapOps.set("x", cast(Any, 3))
    removal = MapOps.remove("secret")
    assert removal.removes
    assert not MapOps.set("x", MidOps.abs("y")).removes
    with pytest.raises(TypeError, match="needs a Filter"):
        removal.when(cast(Any, "status"))


def test_regex_sends_the_flags_only_when_given() -> None:
    encoder = PipelineEncoder()
    plain = field("email").regex("^ann\\.")
    assert plain == RegexFilter("email", "^ann\\.")
    assert encoder.filter(plain) == {"fieldOperatorType": "REGEX", "field": "email", "value": "^ann\\."}
    assert encoder.filter(field("email").regex("^ann", "ims")) == {
        "fieldOperatorType": "REGEX",
        "field": "email",
        "value": "^ann",
        "flags": "ims",
    }
    assert encoder.filter(field("email").regex("", "")) == {
        "fieldOperatorType": "REGEX",
        "field": "email",
        "value": "",
        "flags": "",
    }


@pytest.mark.parametrize("flags", ["g", "ii", "u", "is m"])
def test_regex_refuses_flags_outside_i_m_and_s_or_repeated(flags: str) -> None:
    with pytest.raises(ValueError, match="i, m and s"):
        field("email").regex("a", flags)


def test_regex_needs_text_arguments() -> None:
    with pytest.raises(TypeError, match="pattern must be a string"):
        field("email").regex(cast(Any, 3))
    with pytest.raises(TypeError, match="flags must be a string"):
        field("email").regex("a", cast(Any, ["i"]))


def test_text_sends_match_and_prefix_only_when_set() -> None:
    encoder = PipelineEncoder()
    plain = field("title").text("red shoe")
    assert plain == TextFilter("title", "red shoe")
    assert encoder.filter(plain) == {"fieldOperatorType": "TEXT", "field": "title", "value": "red shoe"}
    assert encoder.filter(field("title").text("red shoe", TextMatch.PHRASE)) == {
        "fieldOperatorType": "TEXT",
        "field": "title",
        "value": "red shoe",
        "match": "PHRASE",
    }
    assert encoder.filter(field("title").text("red", prefix=True)) == {
        "fieldOperatorType": "TEXT",
        "field": "title",
        "value": "red",
        "prefix": True,
    }


def test_text_accepts_the_match_spelled_as_text() -> None:
    condition = field("title").text("red", cast(Any, "ANY"))
    assert isinstance(condition, TextFilter)
    assert condition.match is TextMatch.ANY
    with pytest.raises(ValueError, match="SOME"):
        field("title").text("red", cast(Any, "SOME"))


def test_text_needs_a_string_query_and_a_bool_prefix() -> None:
    with pytest.raises(TypeError, match="query must be a string"):
        field("title").text(cast(Any, None))
    with pytest.raises(TypeError, match="prefix must be a bool"):
        field("title").text("red", prefix=cast(Any, 1))
