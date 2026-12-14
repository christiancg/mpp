from __future__ import annotations

from build_tools.inject_docs import inject

import mpp


def test_every_exported_name_resolves_once() -> None:
    assert len(mpp.__all__) == len(set(mpp.__all__))
    assert [name for name in mpp.__all__ if not hasattr(mpp, name)] == []


def test_every_public_class_and_function_has_api_docs() -> None:
    injected = inject()
    assert injected
