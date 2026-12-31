from __future__ import annotations

from mpp import (
    DataPermission,
    Document,
    EntrypointDefinition,
    EntrypointMethod,
    GlobalPermission,
    MiddlewareCriteria,
    MiddlewareDefinition,
    MiddlewareMatch,
    MiddlewarePhase,
    MiddlewareTarget,
    Permissions,
    ProcedureDefinition,
    ProjectQuota,
    ResourceDefinition,
    ResourceKind,
    ScheduleDefinition,
    ScriptPermission,
    ServiceOptions,
    SharedModuleDefinition,
    TransactionDecision,
    TriggerDefinition,
    TriggerEvent,
    TriggerMode,
    TriggerRunDecision,
    TriggerRunStatus,
    TriggerTiming,
    field,
)
from tests.fixtures.recorder import FixtureCall

LISTEN_ID = "550e8400-e29b-41d4-a716-446655440000"
TRIGGER_RUN_ID = "8f0e1a2b"
NIGHTLY_ARGS: Document = {"days": 1}
SERVICE_SOURCE = "export async function query(sql, params) { return [sql, params]; }"


def _ddl(cases: dict[str, FixtureCall]) -> None:
    cases["ddl.list_projects"] = lambda r: r.raw(r.encoder.list_projects())
    cases["ddl.create_project"] = lambda r: r.shop.create()
    cases["ddl.create_project_with_quotas"] = lambda r: r.shop.create(
        {ProjectQuota.SERVICES: 4, ProjectQuota.DATA_BYTES: 1073741824}
    )
    cases["ddl.set_project_quotas"] = lambda r: r.shop.set_quotas(
        {ProjectQuota.SERVICES: 8, ProjectQuota.DATA_BYTES: None}
    )
    cases["ddl.drop_project"] = lambda r: r.shop.drop()
    cases["ddl.list_collections"] = lambda r: r.shop.list_collections()
    cases["ddl.create_collection"] = lambda r: r.orders.create()
    cases["ddl.drop_collection"] = lambda r: r.orders.drop()
    cases["indexes.create_one"] = lambda r: r.orders.indexes().create("email")
    cases["indexes.create_many"] = lambda r: r.orders.indexes().create("email", "status")
    cases["indexes.create_compound"] = lambda r: r.orders.indexes().create_compound("tenantId", "email")
    cases["indexes.create_unique"] = lambda r: r.orders.indexes().create_unique("email")
    cases["indexes.create_unique_compound"] = lambda r: r.orders.indexes().create_unique("tenantId", "email")
    cases["indexes.create_text"] = lambda r: r.orders.indexes().create_text("title")
    cases["indexes.drop"] = lambda r: r.orders.indexes().drop("email")
    cases["indexes.drop_text"] = lambda r: r.orders.indexes().drop_text("title")
    cases["indexes.reindex_all"] = lambda r: r.orders.indexes().reindex()
    cases["indexes.reindex_fields"] = lambda r: r.orders.indexes().reindex("email")
    cases["indexes.reindex_primary_key"] = lambda r: r.orders.indexes().reindex_primary_key()
    cases["schema.save"] = lambda r: r.orders.schema().save(
        {"type": "object", "required": ["status"], "properties": {"status": {"type": "string"}}}
    )
    cases["schema.get"] = lambda r: r.orders.schema().get()
    cases["schema.delete"] = lambda r: r.orders.schema().delete()
    cases["info.server_info"] = lambda r: r.raw(r.encoder.server_info())
    cases["info.project_stats_all"] = lambda r: r.raw(r.encoder.project_stats())
    cases["info.close_connection"] = lambda r: r.raw(r.encoder.close_connection())


def _listen_and_transactions(cases: dict[str, FixtureCall]) -> None:
    cases["listen.filter"] = lambda r: r.raw(
        r.encoder.listen("shop", "orders", r.orders.query().filter(field("status").eq("pending")).steps)
    )
    cases["listen.all"] = lambda r: r.raw(r.encoder.listen("shop", "orders", r.orders.query().steps))
    cases["listen.stop"] = lambda r: r.raw(r.encoder.stop_listen(LISTEN_ID))
    cases["transactions.start"] = lambda r: r.raw(r.encoder.start_transaction())
    cases["transactions.commit"] = lambda r: r.raw(r.encoder.commit_transaction())
    cases["transactions.rollback"] = lambda r: r.raw(r.encoder.rollback_transaction())
    cases["transactions.list"] = lambda r: r.admin.transactions().list()
    cases["transactions.resolve_commit"] = lambda r: r.admin.transactions().resolve(
        LISTEN_ID, TransactionDecision.COMMIT
    )
    cases["transactions.resolve_abort"] = lambda r: r.admin.transactions().resolve(LISTEN_ID, TransactionDecision.ABORT)


def _procedures(cases: dict[str, FixtureCall]) -> None:
    cases["scripting.run_script"] = lambda r: r.shop.run_script("return 1;", {"id": "o-1"})
    cases["scripting.run_script_no_args"] = lambda r: r.shop.run_script("return 1;")
    cases["scripting.save_procedure"] = lambda r: r.shop.procedures().save(
        ProcedureDefinition("recalc", "return 1;", description="totals", enabled=True, if_version=3)
    )
    cases["scripting.save_procedure_minimal"] = lambda r: r.shop.procedures().save(
        ProcedureDefinition("recalc", "return 1;")
    )
    cases["scripting.delete_procedure"] = lambda r: r.shop.procedures().delete("recalc")
    cases["scripting.list_procedures"] = lambda r: r.shop.procedures().list(include_source=True)
    cases["scripting.list_procedures_default"] = lambda r: r.shop.procedures().list()
    cases["scripting.call_procedure"] = lambda r: r.shop.procedures().call("recalc", {"id": "o-1"})
    cases["scripting.call_procedure_no_args"] = lambda r: r.shop.procedures().call("recalc")


def _shared_modules(cases: dict[str, FixtureCall]) -> None:
    cases["scripting.save_shared_module"] = lambda r: r.shared_modules.save(
        SharedModuleDefinition(
            "postgres",
            "export const one = 1;",
            description="driver",
            projects=("shop", "billing"),
            enabled=True,
            if_version=2,
        )
    )
    cases["scripting.save_shared_module_all_projects"] = lambda r: r.shared_modules.save(
        SharedModuleDefinition("text", "export const one = 1;", all_projects=True)
    )
    cases["scripting.delete_shared_module"] = lambda r: r.shared_modules.delete("postgres")
    cases["scripting.list_shared_modules"] = lambda r: r.shared_modules.list("shop", include_source=True)
    cases["scripting.list_shared_modules_default"] = lambda r: r.shared_modules.list()


def _resources(cases: dict[str, FixtureCall]) -> None:
    cases["scripting.save_resource_config"] = lambda r: r.shop.resources().save(
        ResourceDefinition("featureFlags", ResourceKind.CONFIG, value={"beta": True}, description="flags")
    )
    cases["scripting.save_resource_secret"] = lambda r: r.shop.resources().save(
        ResourceDefinition("stripeKey", ResourceKind.SECRET, value="sk_live_123")
    )
    cases["scripting.save_resource_service"] = lambda r: r.shop.resources().save(
        ResourceDefinition(
            "pgPool",
            ResourceKind.SERVICE,
            source=SERVICE_SOURCE,
            options=ServiceOptions(idle_timeout_ms=300_000, call_timeout_ms=5000, max_pending_calls=256),
            description="Postgres pool",
            enabled=True,
            if_version=3,
        )
    )
    cases["scripting.delete_resource"] = lambda r: r.shop.resources().delete("pgPool")
    cases["scripting.list_resources"] = lambda r: r.shop.resources().list(["pgPool"], include_values=True)
    cases["scripting.list_resources_default"] = lambda r: r.shop.resources().list()


def _triggers_and_schedules(cases: dict[str, FixtureCall]) -> None:
    cases["scripting.save_trigger"] = lambda r: r.orders.triggers().save(
        TriggerDefinition(
            "audit",
            "recalc",
            (TriggerEvent.CREATED, TriggerEvent.UPDATED, TriggerEvent.DELETED),
            timing=TriggerTiming.AFTER,
            mode=TriggerMode.DOCUMENT,
            allow_cascade=False,
            enabled=True,
            if_version=1,
        )
    )
    cases["scripting.save_trigger_before"] = lambda r: r.orders.triggers().save(
        TriggerDefinition("normalize", "normalize", (TriggerEvent.CREATED,), timing=TriggerTiming.BEFORE)
    )
    cases["scripting.save_trigger_batch"] = lambda r: r.orders.triggers().save(
        TriggerDefinition("rollup", "rollup", (TriggerEvent.CREATED,), mode=TriggerMode.BATCH)
    )
    cases["scripting.save_trigger_timeout"] = lambda r: r.orders.triggers().save(
        TriggerDefinition("notify", "sendReceipt", (TriggerEvent.CREATED,), timeout_ms=15000)
    )
    cases["scripting.delete_trigger"] = lambda r: r.orders.triggers().delete("audit")
    cases["scripting.list_triggers_collection"] = lambda r: r.orders.triggers().list()
    cases["scripting.list_triggers_project"] = lambda r: r.shop.list_triggers()
    cases["scripting.test_trigger"] = lambda r: r.orders.triggers().test(
        "normalize", TriggerEvent.CREATED, {"_id": "o-1", "qty": 2}
    )
    cases["scripting.save_schedule_cron"] = lambda r: r.shop.schedules().save(
        ScheduleDefinition(
            "nightly",
            "rollup",
            cron="0 3 * * *",
            args=NIGHTLY_ARGS,
            timeout_ms=60_000,
            description="rollup",
            enabled=True,
            if_version=2,
        )
    )
    cases["scripting.save_schedule_interval"] = lambda r: r.shop.schedules().save(
        ScheduleDefinition("poll", "poll", interval_ms=60_000)
    )
    cases["scripting.delete_schedule"] = lambda r: r.shop.schedules().delete("nightly")
    cases["scripting.list_schedules"] = lambda r: r.shop.schedules().list(include_args=True)
    cases["scripting.list_schedules_default"] = lambda r: r.shop.schedules().list()


def _entrypoints(cases: dict[str, FixtureCall]) -> None:
    cases["scripting.save_entrypoint"] = lambda r: r.shop.entrypoints().save(
        EntrypointDefinition(
            "getOrder",
            EntrypointMethod.GET,
            "/orders/{id}",
            procedure_name="getOrder",
            timeout_ms=5000,
            description="Order by id",
            enabled=True,
            if_version=2,
        )
    )
    cases["scripting.save_entrypoint_inline"] = lambda r: r.shop.entrypoints().save(
        EntrypointDefinition(
            "createOrder",
            EntrypointMethod.POST,
            "/orders",
            procedure=ProcedureDefinition(
                "createOrder",
                'import args from "args";\nreturn {status: 201, body: args.body};',
                description="Creates an order",
                enabled=True,
            ),
        )
    )
    cases["scripting.save_entrypoint_inline_if_version"] = lambda r: r.shop.entrypoints().save(
        EntrypointDefinition(
            "createOrder",
            EntrypointMethod.POST,
            "/orders",
            procedure=ProcedureDefinition("createOrder", "return 1;", if_version=0),
            if_version=0,
        )
    )
    cases["scripting.save_entrypoint_live"] = lambda r: r.shop.entrypoints().save(
        EntrypointDefinition(
            "orderLive", EntrypointMethod.GET, "/orders/{id}/live", procedure_name="orderLive", live=True
        )
    )
    cases["scripting.delete_entrypoint"] = lambda r: r.shop.entrypoints().delete("getOrder")
    cases["scripting.list_entrypoints"] = lambda r: r.shop.entrypoints().list()
    cases["scripting.close_live_streams"] = lambda r: r.shop.entrypoints().close_live_streams("orderLive")
    cases["scripting.close_live_streams_project"] = lambda r: r.shop.entrypoints().close_live_streams()


def _middlewares(cases: dict[str, FixtureCall]) -> None:
    cases["scripting.save_middleware"] = lambda r: r.shop.middlewares().save(
        MiddlewareDefinition(
            "auth",
            MiddlewarePhase.INGRESS,
            procedure_name="checkToken",
            order=10,
            match=MiddlewareMatch(
                methods=(EntrypointMethod.POST, EntrypointMethod.DELETE),
                path_prefix="/orders",
                exclude=(MiddlewareCriteria(entrypoints=("listOrders",)),),
            ),
            timeout_ms=2000,
            description="Bearer-token filter",
            enabled=True,
            if_version=2,
        )
    )
    cases["scripting.save_middleware_targets"] = lambda r: r.shop.middlewares().save(
        MiddlewareDefinition(
            "adminOnly",
            MiddlewarePhase.INGRESS,
            procedure_name="requireSession",
            order=10,
            match=MiddlewareMatch(
                targets=(MiddlewareTarget.FILE,),
                path_prefix="/admin",
                exclude=(MiddlewareCriteria(targets=(MiddlewareTarget.FILE,), path_prefix="/admin/public"),),
            ),
        )
    )
    cases["scripting.save_middleware_inline"] = lambda r: r.shop.middlewares().save(
        MiddlewareDefinition(
            "cors",
            MiddlewarePhase.EGRESS,
            procedure=ProcedureDefinition(
                "cors",
                'import { next } from "middleware";\nnext({headers: {"access-control-allow-origin": "*"}});',
                description="Adds CORS headers",
                enabled=True,
            ),
        )
    )
    cases["scripting.save_middleware_inline_if_version"] = lambda r: r.shop.middlewares().save(
        MiddlewareDefinition(
            "cors", MiddlewarePhase.EGRESS, procedure=ProcedureDefinition("cors", "return 1;", if_version=4)
        )
    )
    cases["scripting.delete_middleware"] = lambda r: r.shop.middlewares().delete("auth")
    cases["scripting.list_middlewares"] = lambda r: r.shop.middlewares().list()


def _admin_scripts(cases: dict[str, FixtureCall]) -> None:
    cases["scripting.list_script_runs"] = lambda r: r.admin.script_runs().list()
    cases["scripting.cancel_script_run"] = lambda r: r.admin.script_runs().cancel(
        "3f6c1e2a-8b47-4d90-9a11-5c2e7d0b4f83"
    )
    cases["scripting.list_trigger_runs"] = lambda r: r.admin.trigger_runs().list()
    cases["scripting.list_trigger_runs_dead_lettered"] = lambda r: r.admin.trigger_runs().list(
        TriggerRunStatus.DEAD_LETTERED
    )
    cases["scripting.resolve_trigger_run_replay"] = lambda r: r.admin.trigger_runs().resolve(
        TRIGGER_RUN_ID, TriggerRunDecision.REPLAY
    )
    cases["scripting.resolve_trigger_run_discard"] = lambda r: r.admin.trigger_runs().resolve(
        TRIGGER_RUN_ID, TriggerRunDecision.DISCARD
    )


def _users(cases: dict[str, FixtureCall]) -> None:
    cases["users.authenticate"] = lambda r: r.raw(r.encoder.authenticate("alice", "Secret-1234"))
    cases["users.create"] = lambda r: r.admin.users().create(
        "bob",
        "Secret-1234",
        Permissions(
            admin=False,
            global_permissions=(GlobalPermission.CREATE_PROJECT,),
            project_permissions={"shop": DataPermission.READ_WRITE},
            collection_permissions={"shop|orders": DataPermission.READ},
            script_permissions={"shop": ScriptPermission.MANAGE},
        ),
    )
    cases["users.create_minimal"] = lambda r: r.admin.users().create("bob", "Secret-1234")
    cases["users.delete"] = lambda r: r.admin.users().delete("bob")
    cases["users.change_permissions"] = lambda r: r.admin.users().change_permissions(
        "bob",
        Permissions(
            project_permissions={"shop": DataPermission.READ}, script_permissions={"shop": ScriptPermission.RUN}
        ),
    )
    cases["users.set_password_own"] = lambda r: r.raw(r.scripts.set_password("alice", "Secret-1234", "Secret-5678"))
    cases["users.set_password_admin"] = lambda r: r.admin.users().set_password("bob", "Secret-5678")
    cases["users.list"] = lambda r: r.admin.users().list()
    cases["users.list_filtered"] = lambda r: r.admin.users().list(field("admin").eq(True))
    cases["users.set_project_owners"] = lambda r: r.shop.set_owners(["alice", "bob"])


def add_admin_cases(cases: dict[str, FixtureCall]) -> None:
    _ddl(cases)
    _listen_and_transactions(cases)
    _procedures(cases)
    _shared_modules(cases)
    _resources(cases)
    _triggers_and_schedules(cases)
    _entrypoints(cases)
    _middlewares(cases)
    _admin_scripts(cases)
    _users(cases)
