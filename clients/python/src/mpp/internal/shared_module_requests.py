from __future__ import annotations

from mpp.internal.request_encoder import request
from mpp.internal.values_codec import Json, JsonObject
from mpp.shared_module_types import SharedModuleDefinition


def _optional(**fields: Json) -> JsonObject:
    present: JsonObject = {}
    for name, value in fields.items():
        if value is not None:
            present[name] = value
    return present


def _audience(module: SharedModuleDefinition) -> JsonObject:
    if module.all_projects:
        return {"allProjects": True}
    projects: list[Json] = []
    projects.extend(module.projects)
    return {"projects": projects}


def save_shared_module(module: SharedModuleDefinition) -> JsonObject:
    return {
        **request("SAVE_SHARED_MODULE"),
        "name": module.name,
        "source": module.source,
        **_optional(description=module.description),
        **_audience(module),
        **_optional(enabled=module.enabled, ifVersion=module.if_version),
    }


def delete_shared_module(name: str) -> JsonObject:
    return {**request("DELETE_SHARED_MODULE"), "name": name}


def list_shared_modules(project: str | None, include_source: bool) -> JsonObject:
    return {**request("LIST_SHARED_MODULES", project), **_optional(includeSource=include_source or None)}
