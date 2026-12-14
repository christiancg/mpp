from __future__ import annotations

from mpp.internal.custom_values import looks_custom, parse_custom_exact


def _same_custom_value(left: str, right: str) -> bool:
    return parse_custom_exact(left) == parse_custom_exact(right)


def _same_text(left: str, right: str) -> bool:
    return left == right or (looks_custom(left) and looks_custom(right) and _same_custom_value(left, right))


def equivalent(left: object, right: object) -> bool:
    if isinstance(left, bool) or isinstance(right, bool):
        return left is right
    if isinstance(left, (int, float)) and isinstance(right, (int, float)):
        return left == right
    if isinstance(left, str) and isinstance(right, str):
        return _same_text(left, right)
    if isinstance(left, list) and isinstance(right, list):
        return len(left) == len(right) and all(equivalent(a, b) for a, b in zip(left, right, strict=True))
    if isinstance(left, dict) and isinstance(right, dict):
        return left.keys() == right.keys() and all(equivalent(left[key], right[key]) for key in left)
    return left is None and right is None


def at(tree: object, *path: str | int) -> object:
    node = tree
    for step in path:
        if isinstance(step, str):
            assert isinstance(node, dict)
        else:
            assert isinstance(node, list)
        node = node[step]
    return node
