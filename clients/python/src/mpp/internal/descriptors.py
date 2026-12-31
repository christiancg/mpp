from __future__ import annotations

from mpp.admin_types import ScriptRun, ServerInfo, TransactionInfo, TriggerRun, UserInfo
from mpp.document import Document
from mpp.file_types import StaticMountInfo
from mpp.internal.response_decoder import boolean_of, document, strings, text_of
from mpp.internal.values_codec import JsonObject, decode_value
from mpp.quota_types import ProjectQuota, QuotaLimit
from mpp.resource_types import ResourceInfo, ServiceInstanceInfo, ServiceOptions
from mpp.results import ScriptResult
from mpp.scripting_types import (
    EntrypointInfo,
    EntrypointMethod,
    MiddlewareCriteria,
    MiddlewareInfo,
    MiddlewareMatch,
    MiddlewareTarget,
    ProcedureInfo,
    ScheduleInfo,
    TriggerInfo,
)
from mpp.shared_module_types import SharedModuleInfo

_METHODS = {method.value: method for method in EntrypointMethod}
_TARGETS = {target.value: target for target in MiddlewareTarget}
_QUOTAS = {quota.value: quota for quota in ProjectQuota}


def _optional_text(row: Document, field: str) -> str | None:
    value = row.get(field)
    return value if isinstance(value, str) else None


def _text(row: Document, field: str) -> str:
    return _optional_text(row, field) or ""


def _optional_number(row: Document, field: str) -> float | None:
    value = row.get(field)
    if isinstance(value, bool) or not isinstance(value, int | float):
        return None
    return value


def _number(row: Document, field: str) -> float:
    number = _optional_number(row, field)
    return 0 if number is None else number


def _flag(row: Document, field: str, fallback: bool) -> bool:
    value = row.get(field)
    return value if isinstance(value, bool) else fallback


def _list(row: Document, field: str) -> tuple[str, ...]:
    value = row.get(field)
    return tuple(str(item) for item in value) if isinstance(value, list) else ()


def _grants(row: Document, field: str) -> Document:
    value = row.get(field)
    return value if isinstance(value, dict) else {}


def procedure(row: Document) -> ProcedureInfo:
    return ProcedureInfo(
        name=_text(row, "name"),
        version=_number(row, "version"),
        enabled=_flag(row, "enabled", fallback=True),
        description=_optional_text(row, "description"),
        source=_optional_text(row, "source"),
        raw=row,
    )


def trigger(row: Document) -> TriggerInfo:
    return TriggerInfo(
        name=_text(row, "name"),
        collection=_optional_text(row, "collection"),
        events=_list(row, "events"),
        procedure_name=_text(row, "procedureName"),
        timing=_optional_text(row, "timing") or "AFTER",
        mode=_optional_text(row, "mode") or "DOCUMENT",
        timeout_ms=_number(row, "timeoutMs"),
        enabled=_flag(row, "enabled", fallback=True),
        version=_number(row, "version"),
        definer=_optional_text(row, "definer"),
        raw=row,
    )


def schedule(row: Document) -> ScheduleInfo:
    return ScheduleInfo(
        name=_text(row, "name"),
        procedure_name=_text(row, "procedureName"),
        cron=_optional_text(row, "cron"),
        interval_ms=_optional_number(row, "intervalMs"),
        enabled=_flag(row, "enabled", fallback=True),
        version=_number(row, "version"),
        definer=_optional_text(row, "definer"),
        next_run_at=_optional_number(row, "nextRunAt"),
        raw=row,
    )


def entrypoint(row: Document) -> EntrypointInfo:
    return EntrypointInfo(
        name=_text(row, "name"),
        method=_text(row, "method"),
        path=_text(row, "path"),
        url=_text(row, "url"),
        procedure_name=_text(row, "procedureName"),
        timeout_ms=_number(row, "timeoutMs"),
        enabled=_flag(row, "enabled", fallback=True),
        version=_number(row, "version"),
        definer=_optional_text(row, "definer"),
        description=_optional_text(row, "description"),
        disabled_reason=_optional_text(row, "disabledReason"),
        live=_flag(row, "live", fallback=False),
        raw=row,
    )


def _optional_list(row: Document, field: str) -> tuple[str, ...] | None:
    return _list(row, field) if field in row else None


def _methods(row: Document) -> tuple[EntrypointMethod, ...] | None:
    names = _optional_list(row, "methods")
    return None if names is None else tuple(_METHODS[name] for name in names if name in _METHODS)


def _targets(row: Document) -> tuple[MiddlewareTarget, ...] | None:
    names = _optional_list(row, "targets")
    return None if names is None else tuple(_TARGETS[name] for name in names if name in _TARGETS)


def _criteria(row: Document) -> MiddlewareCriteria:
    return MiddlewareCriteria(
        methods=_methods(row),
        path_prefix=_optional_text(row, "pathPrefix"),
        entrypoints=_optional_list(row, "entrypoints"),
        targets=_targets(row),
    )


def _match(row: Document) -> MiddlewareMatch | None:
    value = row.get("match")
    if not isinstance(value, dict):
        return None
    excluded = value.get("exclude")
    exclude = (
        tuple(_criteria(entry) for entry in excluded if isinstance(entry, dict)) if isinstance(excluded, list) else None
    )
    return MiddlewareMatch(
        methods=_methods(value),
        path_prefix=_optional_text(value, "pathPrefix"),
        entrypoints=_optional_list(value, "entrypoints"),
        exclude=exclude,
        targets=_targets(value),
    )


def middleware(row: Document) -> MiddlewareInfo:
    return MiddlewareInfo(
        name=_text(row, "name"),
        phase=_text(row, "phase"),
        order=_number(row, "order"),
        match=_match(row),
        procedure_name=_text(row, "procedureName"),
        timeout_ms=_number(row, "timeoutMs"),
        enabled=_flag(row, "enabled", fallback=True),
        version=_number(row, "version"),
        definer=_optional_text(row, "definer"),
        description=_optional_text(row, "description"),
        disabled_reason=_optional_text(row, "disabledReason"),
        raw=row,
    )


def static_mount(row: Document) -> StaticMountInfo:
    return StaticMountInfo(
        name=_text(row, "name"),
        path_prefix=_text(row, "pathPrefix"),
        directory=_text(row, "directory"),
        index_file=_optional_text(row, "indexFile"),
        fallback_file=_optional_text(row, "fallbackFile"),
        cache_control=_text(row, "cacheControl"),
        serve_hidden=_flag(row, "serveHidden", fallback=False),
        enabled=_flag(row, "enabled", fallback=True),
        url=_text(row, "url"),
        version=_number(row, "version"),
        definer=_optional_text(row, "definer"),
        description=_optional_text(row, "description"),
        created_at=_number(row, "createdAt"),
        updated_at=_number(row, "updatedAt"),
        updated_by=_optional_text(row, "updatedBy"),
        disabled_reason=_optional_text(row, "disabledReason"),
        raw=row,
    )


def shared_module(row: Document) -> SharedModuleInfo:
    return SharedModuleInfo(
        name=_text(row, "name"),
        description=_optional_text(row, "description"),
        all_projects=_flag(row, "allProjects", fallback=False),
        projects=_list(row, "projects"),
        version=_number(row, "version"),
        enabled=_flag(row, "enabled", fallback=True),
        source_hash=_optional_text(row, "sourceHash"),
        source=_optional_text(row, "source"),
        created_at=_number(row, "createdAt"),
        updated_at=_number(row, "updatedAt"),
        updated_by=_optional_text(row, "updatedBy"),
        raw=row,
    )


def _optional_integer(row: Document, field: str) -> int | None:
    number = _optional_number(row, field)
    return None if number is None else int(number)


def _service_options(row: Document) -> ServiceOptions | None:
    value = row.get("options")
    if not isinstance(value, dict):
        return None
    return ServiceOptions(
        idle_timeout_ms=_optional_integer(value, "idleTimeoutMs"),
        call_timeout_ms=_optional_integer(value, "callTimeoutMs"),
        max_pending_calls=_optional_integer(value, "maxPendingCalls"),
    )


def _service_instance(row: Document) -> ServiceInstanceInfo | None:
    value = row.get("instance")
    if not isinstance(value, dict):
        return None
    return ServiceInstanceInfo(
        state=_text(value, "state"),
        started_at=_optional_number(value, "startedAt"),
        pending_call_count=_number(value, "pendingCallCount"),
        last_error=_optional_text(value, "lastError"),
    )


def resource(row: Document) -> ResourceInfo:
    return ResourceInfo(
        name=_text(row, "name"),
        kind=_text(row, "kind"),
        description=_optional_text(row, "description"),
        enabled=_flag(row, "enabled", fallback=True),
        version=_number(row, "version"),
        created_at=_number(row, "createdAt"),
        updated_at=_number(row, "updatedAt"),
        updated_by=_optional_text(row, "updatedBy"),
        disabled_reason=_optional_text(row, "disabledReason"),
        value=row.get("value"),
        has_value=_flag(row, "hasValue", fallback=False),
        source=_optional_text(row, "source"),
        options=_service_options(row),
        exports=_list(row, "exports"),
        definer=_optional_text(row, "definer"),
        instance=_service_instance(row),
        raw=row,
    )


def user(row: Document) -> UserInfo:
    return UserInfo(
        username=_text(row, "_id"),
        admin=_flag(row, "admin", fallback=False),
        global_permissions=_list(row, "globalPermissions"),
        project_permissions=_grants(row, "projectPermissions"),
        collection_permissions=_grants(row, "collectionPermissions"),
        script_permissions=_grants(row, "scriptPermissions"),
        owned_projects=_list(row, "ownedProjects"),
        raw=row,
    )


def transaction(row: Document) -> TransactionInfo:
    return TransactionInfo(
        transaction_id=_text(row, "transactionId"),
        coordinator=_optional_text(row, "coordinator"),
        coordinator_reachable=_flag(row, "coordinatorReachable", fallback=False),
        participants=_list(row, "participants"),
        age_ms=_number(row, "ageMs"),
        raw=row,
    )


def script_run(row: Document) -> ScriptRun:
    return ScriptRun(
        run_id=_text(row, "runId"),
        node_id=_optional_text(row, "nodeId"),
        kind=_text(row, "kind"),
        project=_optional_text(row, "project"),
        name=_optional_text(row, "name"),
        username=_optional_text(row, "username"),
        age_ms=_number(row, "ageMs"),
        raw=row,
    )


def trigger_run(row: Document) -> TriggerRun:
    return TriggerRun(
        trigger_run_id=_text(row, "triggerRunId"),
        status=_text(row, "status"),
        project=_optional_text(row, "project"),
        collection=_optional_text(row, "collection"),
        trigger_name=_optional_text(row, "triggerName"),
        procedure_name=_optional_text(row, "procedureName"),
        event=_optional_text(row, "event"),
        attempts=_number(row, "attempts"),
        last_error=_optional_text(row, "lastError"),
        raw=row,
    )


def server(row: Document) -> ServerInfo:
    return ServerInfo(state=_optional_text(row, "state"), version=_optional_text(row, "version"), raw=row)


def script_result(reply: JsonObject) -> ScriptResult:
    result = reply.get("result")
    return ScriptResult(
        value=None if result is None else decode_value(result),
        logs=strings(reply.get("logs")),
        logs_truncated=boolean_of(reply.get("logsTruncated"), fallback=False),
        run_id=text_of(reply.get("runId")),
    )


def quota_limits(reply: JsonObject) -> dict[ProjectQuota, QuotaLimit]:
    quotas = document(reply, "quotas") or {}
    return {
        _QUOTAS[name]: QuotaLimit(
            limit=int(_number(row, "limit")),
            unlimited=_flag(row, "unlimited", fallback=False),
            overridden=_flag(row, "overridden", fallback=False),
        )
        for name, row in quotas.items()
        if name in _QUOTAS and isinstance(row, dict)
    }
