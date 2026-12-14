from __future__ import annotations

from collections.abc import Sequence

from mpp.internal.request_encoder import RequestEncoder, request
from mpp.internal.values_codec import Json, JsonObject
from mpp.resource_types import ResourceDefinition, ServiceOptions


def _optional(**fields: Json) -> JsonObject:
    present: JsonObject = {}
    for name, value in fields.items():
        if value is not None:
            present[name] = value
    return present


def _options(options: ServiceOptions | None) -> JsonObject | None:
    if options is None:
        return None
    return _optional(
        idleTimeoutMs=options.idle_timeout_ms,
        callTimeoutMs=options.call_timeout_ms,
        maxPendingCalls=options.max_pending_calls,
    )


def _value(resource: ResourceDefinition, encoder: RequestEncoder) -> JsonObject:
    return {} if resource.value is None else {"value": encoder.value(resource.value, "value")}


def save_resource(project: str, resource: ResourceDefinition, encoder: RequestEncoder) -> JsonObject:
    return {
        **request("SAVE_RESOURCE", project),
        "name": resource.name,
        "kind": str(resource.kind),
        **_value(resource, encoder),
        **_optional(
            description=resource.description,
            source=resource.source,
            options=_options(resource.options),
            ifVersion=resource.if_version,
            enabled=resource.enabled,
        ),
    }


def delete_resource(project: str, name: str) -> JsonObject:
    return {**request("DELETE_RESOURCE", project), "name": name}


def list_resources(project: str, names: Sequence[str] | None, include_values: bool) -> JsonObject:
    return {
        **request("LIST_RESOURCES", project),
        **_optional(names=_names(names), includeValues=include_values or None),
    }


def _names(names: Sequence[str] | None) -> list[Json] | None:
    if names is None:
        return None
    listed: list[Json] = []
    listed.extend(str(name) for name in names)
    return listed
