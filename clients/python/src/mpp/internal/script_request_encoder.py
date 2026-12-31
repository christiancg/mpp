from __future__ import annotations

from collections.abc import Mapping, Sequence

from mpp.admin_types import Permissions, TransactionDecision, TriggerRunDecision, TriggerRunStatus
from mpp.internal.request_encoder import RequestEncoder, request
from mpp.internal.values_codec import Json, JsonObject
from mpp.query.types import PipelineStep
from mpp.scripting_types import (
    EntrypointDefinition,
    MiddlewareCriteria,
    MiddlewareDefinition,
    MiddlewareMatch,
    ProcedureDefinition,
    ScheduleDefinition,
    TriggerDefinition,
    TriggerEvent,
)


def _optional(**fields: Json) -> JsonObject:
    return dict[str, Json]((name, value) for name, value in fields.items() if value is not None)


def _grants(granted: Mapping[str, str]) -> JsonObject:
    return dict[str, Json]((key, str(value)) for key, value in granted.items())


def _permissions(granted: Permissions) -> JsonObject:
    global_permissions = list[Json](str(permission) for permission in granted.global_permissions)
    return {
        "admin": granted.admin,
        "globalPermissions": global_permissions,
        "projectPermissions": _grants(granted.project_permissions),
        "collectionPermissions": _grants(granted.collection_permissions),
        "scriptPermissions": _grants(granted.script_permissions),
    }


def _text(value: str | None) -> str | None:
    return None if value is None else str(value)


def _inline_procedure(procedure: ProcedureDefinition) -> JsonObject:
    return {
        "name": procedure.name,
        "source": procedure.source,
        **_optional(description=procedure.description, enabled=procedure.enabled, ifVersion=procedure.if_version),
    }


def _target(kind: str, procedure_name: str | None, procedure: ProcedureDefinition | None) -> JsonObject:
    if (procedure_name is None) == (procedure is None):
        raise ValueError(f"{kind} takes exactly one of procedure_name and procedure")
    if procedure is not None:
        return {"procedure": _inline_procedure(procedure)}
    return {"procedureName": str(procedure_name)}


def _names(values: Sequence[str] | None) -> list[Json] | None:
    return None if values is None else list[Json](str(value) for value in values)


def _criteria(criteria: MiddlewareCriteria | MiddlewareMatch) -> JsonObject:
    return _optional(
        methods=_names(criteria.methods),
        pathPrefix=criteria.path_prefix,
        entrypoints=_names(criteria.entrypoints),
        targets=_names(criteria.targets),
    )


def _match(match: MiddlewareMatch | None) -> JsonObject:
    if match is None:
        return {}
    exclude = None if match.exclude is None else list[Json](_criteria(entry) for entry in match.exclude)
    return {"match": {**_criteria(match), **_optional(exclude=exclude)}}


class ScriptRequestEncoder:
    __slots__ = ("_encoder",)

    def __init__(self, encoder: RequestEncoder) -> None:
        self._encoder = encoder

    def run_script(self, project: str, script: str, args: object) -> JsonObject:
        return {**request("RUN_SCRIPT", project), "script": script, **self._args(args)}

    @staticmethod
    def save_procedure(project: str, procedure: ProcedureDefinition) -> JsonObject:
        return {
            **request("SAVE_PROCEDURE", project),
            "name": procedure.name,
            "source": procedure.source,
            **_optional(description=procedure.description, enabled=procedure.enabled, ifVersion=procedure.if_version),
        }

    @staticmethod
    def delete_procedure(project: str, name: str) -> JsonObject:
        return {**request("DELETE_PROCEDURE", project), "name": name}

    @staticmethod
    def list_procedures(project: str, include_source: bool | None) -> JsonObject:
        return {**request("LIST_PROCEDURES", project), **_optional(includeSource=include_source)}

    def call_procedure(self, project: str, name: str, args: object) -> JsonObject:
        return {**request("CALL_PROCEDURE", project), "name": name, **self._args(args)}

    @staticmethod
    def save_trigger(project: str, collection: str, trigger: TriggerDefinition) -> JsonObject:
        if not trigger.events:
            raise ValueError("a trigger needs at least one event")
        events = list[Json](str(event) for event in trigger.events)
        return {
            **request("SAVE_TRIGGER", project, collection),
            "name": trigger.name,
            "events": events,
            "procedureName": trigger.procedure_name,
            **_optional(
                timing=_text(trigger.timing),
                mode=_text(trigger.mode),
                allowCascade=trigger.allow_cascade,
                timeoutMs=trigger.timeout_ms,
                enabled=trigger.enabled,
                ifVersion=trigger.if_version,
            ),
        }

    @staticmethod
    def delete_trigger(project: str, collection: str, name: str) -> JsonObject:
        return {**request("DELETE_TRIGGER", project, collection), "name": name}

    @staticmethod
    def list_triggers(project: str, collection: str | None) -> JsonObject:
        return request("LIST_TRIGGERS", project, collection)

    def test_trigger(
        self,
        project: str,
        collection: str,
        name: str,
        event: TriggerEvent,
        document: object,
    ) -> JsonObject:
        return {
            **request("TEST_TRIGGER", project, collection),
            "name": name,
            "event": str(event),
            "document": self._encoder.document(document),
        }

    def save_schedule(self, project: str, schedule: ScheduleDefinition) -> JsonObject:
        if (schedule.cron is None) == (schedule.interval_ms is None):
            raise ValueError("a schedule takes exactly one of cron and interval_ms")
        return {
            **request("SAVE_SCHEDULE", project),
            "name": schedule.name,
            "procedureName": schedule.procedure_name,
            **_optional(cron=schedule.cron, intervalMs=schedule.interval_ms),
            **self._args(schedule.args),
            **_optional(
                timeoutMs=schedule.timeout_ms,
                description=schedule.description,
                enabled=schedule.enabled,
                ifVersion=schedule.if_version,
            ),
        }

    @staticmethod
    def delete_schedule(project: str, name: str) -> JsonObject:
        return {**request("DELETE_SCHEDULE", project), "name": name}

    @staticmethod
    def list_schedules(project: str, include_args: bool | None) -> JsonObject:
        return {**request("LIST_SCHEDULES", project), **_optional(includeArgs=include_args)}

    @staticmethod
    def save_entrypoint(project: str, entrypoint: EntrypointDefinition) -> JsonObject:
        target = _target("an entrypoint", entrypoint.procedure_name, entrypoint.procedure)
        return {
            **request("SAVE_ENTRYPOINT", project),
            "name": entrypoint.name,
            "method": str(entrypoint.method),
            "path": entrypoint.path,
            **target,
            **_optional(
                timeoutMs=entrypoint.timeout_ms,
                description=entrypoint.description,
                enabled=entrypoint.enabled,
                ifVersion=entrypoint.if_version,
                live=entrypoint.live,
            ),
        }

    @staticmethod
    def delete_entrypoint(project: str, name: str) -> JsonObject:
        return {**request("DELETE_ENTRYPOINT", project), "name": name}

    @staticmethod
    def list_entrypoints(project: str) -> JsonObject:
        return request("LIST_ENTRYPOINTS", project)

    @staticmethod
    def save_middleware(project: str, middleware: MiddlewareDefinition) -> JsonObject:
        target = _target("a middleware", middleware.procedure_name, middleware.procedure)
        return {
            **request("SAVE_MIDDLEWARE", project),
            "name": middleware.name,
            "phase": str(middleware.phase),
            **_optional(order=middleware.order),
            **_match(middleware.match),
            **target,
            **_optional(
                timeoutMs=middleware.timeout_ms,
                description=middleware.description,
                enabled=middleware.enabled,
                ifVersion=middleware.if_version,
            ),
        }

    @staticmethod
    def delete_middleware(project: str, name: str) -> JsonObject:
        return {**request("DELETE_MIDDLEWARE", project), "name": name}

    @staticmethod
    def list_middlewares(project: str) -> JsonObject:
        return request("LIST_MIDDLEWARES", project)

    @staticmethod
    def list_script_runs() -> JsonObject:
        return request("LIST_SCRIPT_RUNS")

    @staticmethod
    def cancel_script_run(run_id: str) -> JsonObject:
        return {**request("CANCEL_SCRIPT_RUN"), "runId": run_id}

    @staticmethod
    def close_live_streams(project: str | None, entrypoint_name: str | None) -> JsonObject:
        return {**request("CLOSE_LIVE_STREAMS", project), **_optional(entrypointName=entrypoint_name)}

    @staticmethod
    def list_trigger_runs(status: TriggerRunStatus | None) -> JsonObject:
        return {**request("LIST_TRIGGER_RUNS"), **_optional(status=_text(status))}

    @staticmethod
    def resolve_trigger_run(trigger_run_id: str, decision: TriggerRunDecision) -> JsonObject:
        return {**request("RESOLVE_TRIGGER_RUN"), "triggerRunId": trigger_run_id, "decision": str(decision)}

    @staticmethod
    def list_transactions() -> JsonObject:
        return request("LIST_TRANSACTIONS")

    @staticmethod
    def resolve_transaction(transaction_id: str, decision: TransactionDecision) -> JsonObject:
        return {**request("RESOLVE_TRANSACTION"), "transactionId": transaction_id, "decision": str(decision)}

    @staticmethod
    def create_user(username: str, password: str, granted: Permissions | None) -> JsonObject:
        frame = {**request("CREATE_USER"), "username": username, "password": password}
        return frame if granted is None else {**frame, **_permissions(granted)}

    @staticmethod
    def delete_user(username: str) -> JsonObject:
        return {**request("DELETE_USER"), "username": username}

    @staticmethod
    def change_permissions(username: str, granted: Permissions) -> JsonObject:
        return {**request("CHANGE_PERMISSIONS"), "username": username, **_permissions(granted)}

    @staticmethod
    def set_password(username: str, current_password: str | None, new_password: str) -> JsonObject:
        return {
            **request("SET_PASSWORD"),
            "username": username,
            **_optional(currentPassword=current_password),
            "newPassword": new_password,
        }

    def list_users(self, steps: Sequence[PipelineStep]) -> JsonObject:
        if not steps:
            return request("LIST_USERS")
        return {**request("LIST_USERS"), "pipeline": self._encoder.pipeline.steps(steps)}

    def _args(self, args: object) -> JsonObject:
        if args is None:
            return {}
        return {"args": self._encoder.document(args)}
