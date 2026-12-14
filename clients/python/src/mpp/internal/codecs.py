from __future__ import annotations

from typing import Any

from mpp.document import DocumentCodec
from mpp.internal.collection_ops import DOCUMENT_ROWS
from mpp.internal.dataclass_mapping import DataclassCodec


def codec_for(model: type[Any] | None, codec: DocumentCodec[Any, Any] | None) -> DocumentCodec[Any, Any]:
    if model is not None and codec is not None:
        raise TypeError("pass a dataclass model or a codec, not both")
    if codec is not None:
        return codec
    if model is not None:
        return DataclassCodec[Any](model)
    return DOCUMENT_ROWS
