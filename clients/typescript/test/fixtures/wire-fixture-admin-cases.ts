import {
    DataPermission,
    EntrypointMethod,
    field,
    GlobalPermission,
    MiddlewarePhase,
    MiddlewareTarget,
    ResourceKind,
    ScriptPermission,
    TransactionDecision,
    TriggerEvent,
    TriggerMode,
    TriggerRunDecision,
    TriggerRunStatus,
    TriggerTiming,
} from "../../src/index.js";
import type { FixtureCall } from "./recorder.js";

const LISTEN_ID = "550e8400-e29b-41d4-a716-446655440000";
const TRIGGER_RUN_ID = "8f0e1a2b";

function ddl(cases: Map<string, FixtureCall>): void {
    cases.set("ddl.list_projects", (r) => r.raw(r.encoder.listProjects()));
    cases.set("ddl.create_project", (r) => r.shop.create());
    cases.set("ddl.create_project_with_quotas", (r) => r.shop.create({ services: 4, dataBytes: 1073741824 }));
    cases.set("ddl.set_project_quotas", (r) => r.shop.setQuotas({ services: 8, dataBytes: null }));
    cases.set("ddl.drop_project", (r) => r.shop.drop());
    cases.set("ddl.list_collections", (r) => r.shop.listCollections());
    cases.set("ddl.create_collection", (r) => r.orders.create());
    cases.set("ddl.drop_collection", (r) => r.orders.drop());
    cases.set("indexes.create_one", (r) => r.orders.indexes().create("email"));
    cases.set("indexes.create_many", (r) => r.orders.indexes().create("email", "status"));
    cases.set("indexes.create_compound", (r) => r.orders.indexes().createCompound("tenantId", "email"));
    cases.set("indexes.create_unique", (r) => r.orders.indexes().createUnique("email"));
    cases.set("indexes.create_unique_compound", (r) => r.orders.indexes().createUnique("tenantId", "email"));
    cases.set("indexes.create_text", (r) => r.orders.indexes().createText("title"));
    cases.set("indexes.drop", (r) => r.orders.indexes().drop("email"));
    cases.set("indexes.drop_text", (r) => r.orders.indexes().dropText("title"));
    cases.set("indexes.reindex_all", (r) => r.orders.indexes().reindex());
    cases.set("indexes.reindex_fields", (r) => r.orders.indexes().reindex("email"));
    cases.set("indexes.reindex_primary_key", (r) => r.orders.indexes().reindexPrimaryKey());
    cases.set("schema.save", (r) =>
        r.orders.schema().save({ type: "object", required: ["status"], properties: { status: { type: "string" } } }),
    );
    cases.set("schema.get", (r) => r.orders.schema().get());
    cases.set("schema.delete", (r) => r.orders.schema().delete());
    cases.set("info.server_info", (r) => r.raw(r.encoder.serverInfo()));
    cases.set("info.project_stats_all", (r) => r.raw(r.encoder.projectStats()));
    cases.set("info.close_connection", (r) => r.raw(r.encoder.closeConnection()));
}

function listenAndTransactions(cases: Map<string, FixtureCall>): void {
    cases.set("listen.filter", (r) =>
        r.raw(r.encoder.listen("shop", "orders", r.orders.query().filter(field("status").eq("pending")).steps)),
    );
    cases.set("listen.all", (r) => r.raw(r.encoder.listen("shop", "orders", r.orders.query().steps)));
    cases.set("listen.stop", (r) => r.raw(r.encoder.stopListen(LISTEN_ID)));
    cases.set("transactions.start", (r) => r.raw(r.encoder.startTransaction()));
    cases.set("transactions.commit", (r) => r.raw(r.encoder.commitTransaction()));
    cases.set("transactions.rollback", (r) => r.raw(r.encoder.rollbackTransaction()));
    cases.set("transactions.list", (r) => r.admin.transactions().list());
    cases.set("transactions.resolve_commit", (r) =>
        r.admin.transactions().resolve(LISTEN_ID, TransactionDecision.COMMIT),
    );
    cases.set("transactions.resolve_abort", (r) =>
        r.admin.transactions().resolve(LISTEN_ID, TransactionDecision.ABORT),
    );
}

function procedures(cases: Map<string, FixtureCall>): void {
    cases.set("scripting.run_script", (r) => r.shop.runScript("return 1;", { id: "o-1" }));
    cases.set("scripting.run_script_no_args", (r) => r.shop.runScript("return 1;"));
    cases.set("scripting.save_procedure", (r) =>
        r.shop
            .procedures()
            .save({ name: "recalc", source: "return 1;", description: "totals", enabled: true, ifVersion: 3 }),
    );
    cases.set("scripting.save_procedure_minimal", (r) =>
        r.shop.procedures().save({ name: "recalc", source: "return 1;" }),
    );
    cases.set("scripting.delete_procedure", (r) => r.shop.procedures().delete("recalc"));
    cases.set("scripting.list_procedures", (r) => r.shop.procedures().list({ includeSource: true }));
    cases.set("scripting.list_procedures_default", (r) => r.shop.procedures().list());
    cases.set("scripting.call_procedure", (r) => r.shop.procedures().call("recalc", { id: "o-1" }));
    cases.set("scripting.call_procedure_no_args", (r) => r.shop.procedures().call("recalc"));
}

function sharedModules(cases: Map<string, FixtureCall>): void {
    cases.set("scripting.save_shared_module", (r) =>
        r.sharedModules.save({
            name: "postgres",
            source: "export const one = 1;",
            description: "driver",
            projects: ["shop", "billing"],
            enabled: true,
            ifVersion: 2,
        }),
    );
    cases.set("scripting.save_shared_module_all_projects", (r) =>
        r.sharedModules.save({ name: "text", source: "export const one = 1;", allProjects: true }),
    );
    cases.set("scripting.delete_shared_module", (r) => r.sharedModules.delete("postgres"));
    cases.set("scripting.list_shared_modules", (r) => r.sharedModules.list({ project: "shop", includeSource: true }));
    cases.set("scripting.list_shared_modules_default", (r) => r.sharedModules.list());
}

function resources(cases: Map<string, FixtureCall>): void {
    cases.set("scripting.save_resource_config", (r) =>
        r.shop
            .resources()
            .save({ name: "featureFlags", kind: ResourceKind.CONFIG, value: { beta: true }, description: "flags" }),
    );
    cases.set("scripting.save_resource_secret", (r) =>
        r.shop.resources().save({ name: "stripeKey", kind: ResourceKind.SECRET, value: "sk_live_123" }),
    );
    cases.set("scripting.save_resource_service", (r) =>
        r.shop.resources().save({
            name: "pgPool",
            kind: ResourceKind.SERVICE,
            description: "Postgres pool",
            source: "export async function query(sql, params) { return [sql, params]; }",
            options: { idleTimeoutMs: 300000, callTimeoutMs: 5000, maxPendingCalls: 256 },
            ifVersion: 3,
            enabled: true,
        }),
    );
    cases.set("scripting.delete_resource", (r) => r.shop.resources().delete("pgPool"));
    cases.set("scripting.list_resources", (r) => r.shop.resources().list({ names: ["pgPool"], includeValues: true }));
    cases.set("scripting.list_resources_default", (r) => r.shop.resources().list());
}

function triggersAndSchedules(cases: Map<string, FixtureCall>): void {
    cases.set("scripting.save_trigger", (r) =>
        r.orders.triggers().save({
            name: "audit",
            procedureName: "recalc",
            events: [TriggerEvent.CREATED, TriggerEvent.UPDATED, TriggerEvent.DELETED],
            timing: TriggerTiming.AFTER,
            mode: TriggerMode.DOCUMENT,
            allowCascade: false,
            enabled: true,
            ifVersion: 1,
        }),
    );
    cases.set("scripting.save_trigger_before", (r) =>
        r.orders.triggers().save({
            name: "normalize",
            procedureName: "normalize",
            events: [TriggerEvent.CREATED],
            timing: TriggerTiming.BEFORE,
        }),
    );
    cases.set("scripting.save_trigger_batch", (r) =>
        r.orders
            .triggers()
            .save({ name: "rollup", procedureName: "rollup", events: [TriggerEvent.CREATED], mode: TriggerMode.BATCH }),
    );
    cases.set("scripting.save_trigger_timeout", (r) =>
        r.orders.triggers().save({
            name: "notify",
            procedureName: "sendReceipt",
            events: [TriggerEvent.CREATED],
            timeoutMs: 15000,
        }),
    );
    cases.set("scripting.delete_trigger", (r) => r.orders.triggers().delete("audit"));
    cases.set("scripting.list_triggers_collection", (r) => r.orders.triggers().list());
    cases.set("scripting.list_triggers_project", (r) => r.shop.listTriggers());
    cases.set("scripting.test_trigger", (r) =>
        r.orders.triggers().test("normalize", TriggerEvent.CREATED, { _id: "o-1", qty: 2 }),
    );
    cases.set("scripting.save_schedule_cron", (r) =>
        r.shop.schedules().save({
            name: "nightly",
            procedureName: "rollup",
            cron: "0 3 * * *",
            args: { days: 1 },
            timeoutMs: 60_000,
            description: "rollup",
            enabled: true,
            ifVersion: 2,
        }),
    );
    cases.set("scripting.save_schedule_interval", (r) =>
        r.shop.schedules().save({ name: "poll", procedureName: "poll", intervalMs: 60_000 }),
    );
    cases.set("scripting.delete_schedule", (r) => r.shop.schedules().delete("nightly"));
    cases.set("scripting.list_schedules", (r) => r.shop.schedules().list({ includeArgs: true }));
    cases.set("scripting.list_schedules_default", (r) => r.shop.schedules().list());
}

function entrypoints(cases: Map<string, FixtureCall>): void {
    cases.set("scripting.save_entrypoint", (r) =>
        r.shop.entrypoints().save({
            name: "getOrder",
            method: EntrypointMethod.GET,
            path: "/orders/{id}",
            procedureName: "getOrder",
            timeoutMs: 5000,
            description: "Order by id",
            enabled: true,
            ifVersion: 2,
        }),
    );
    cases.set("scripting.save_entrypoint_inline", (r) =>
        r.shop.entrypoints().save({
            name: "createOrder",
            method: EntrypointMethod.POST,
            path: "/orders",
            procedure: {
                name: "createOrder",
                source: 'import args from "args";\nreturn {status: 201, body: args.body};',
                description: "Creates an order",
                enabled: true,
            },
        }),
    );
    cases.set("scripting.save_entrypoint_inline_if_version", (r) =>
        r.shop.entrypoints().save({
            name: "createOrder",
            method: EntrypointMethod.POST,
            path: "/orders",
            procedure: { name: "createOrder", source: "return 1;", ifVersion: 0 },
            ifVersion: 0,
        }),
    );
    cases.set("scripting.save_entrypoint_live", (r) =>
        r.shop.entrypoints().save({
            name: "orderLive",
            method: EntrypointMethod.GET,
            path: "/orders/{id}/live",
            procedureName: "orderLive",
            live: true,
        }),
    );
    cases.set("scripting.close_live_streams", (r) => r.shop.entrypoints().closeLiveStreams("orderLive"));
    cases.set("scripting.close_live_streams_project", (r) => r.shop.entrypoints().closeLiveStreams());
    cases.set("scripting.delete_entrypoint", (r) => r.shop.entrypoints().delete("getOrder"));
    cases.set("scripting.list_entrypoints", (r) => r.shop.entrypoints().list());
}

function middlewares(cases: Map<string, FixtureCall>): void {
    cases.set("scripting.save_middleware", (r) =>
        r.shop.middlewares().save({
            name: "auth",
            phase: MiddlewarePhase.INGRESS,
            order: 10,
            match: {
                methods: [EntrypointMethod.POST, EntrypointMethod.DELETE],
                pathPrefix: "/orders",
                exclude: [{ entrypoints: ["listOrders"] }],
            },
            procedureName: "checkToken",
            timeoutMs: 2000,
            description: "Bearer-token filter",
            enabled: true,
            ifVersion: 2,
        }),
    );
    cases.set("scripting.save_middleware_targets", (r) =>
        r.shop.middlewares().save({
            name: "adminOnly",
            phase: MiddlewarePhase.INGRESS,
            order: 10,
            match: {
                targets: [MiddlewareTarget.FILE],
                pathPrefix: "/admin",
                exclude: [{ targets: [MiddlewareTarget.FILE], pathPrefix: "/admin/public" }],
            },
            procedureName: "requireSession",
        }),
    );
    cases.set("scripting.save_middleware_inline", (r) =>
        r.shop.middlewares().save({
            name: "cors",
            phase: MiddlewarePhase.EGRESS,
            procedure: {
                name: "cors",
                source: 'import { next } from "middleware";\nnext({headers: {"access-control-allow-origin": "*"}});',
                description: "Adds CORS headers",
                enabled: true,
            },
        }),
    );
    cases.set("scripting.save_middleware_inline_if_version", (r) =>
        r.shop.middlewares().save({
            name: "cors",
            phase: MiddlewarePhase.EGRESS,
            procedure: { name: "cors", source: "return 1;", ifVersion: 4 },
        }),
    );
    cases.set("scripting.delete_middleware", (r) => r.shop.middlewares().delete("auth"));
    cases.set("scripting.list_middlewares", (r) => r.shop.middlewares().list());
}

function adminScripts(cases: Map<string, FixtureCall>): void {
    cases.set("scripting.list_script_runs", (r) => r.admin.scriptRuns().list());
    cases.set("scripting.cancel_script_run", (r) =>
        r.admin.scriptRuns().cancel("3f6c1e2a-8b47-4d90-9a11-5c2e7d0b4f83"),
    );
    cases.set("scripting.list_trigger_runs", (r) => r.admin.triggerRuns().list());
    cases.set("scripting.list_trigger_runs_dead_lettered", (r) =>
        r.admin.triggerRuns().list(TriggerRunStatus.DEAD_LETTERED),
    );
    cases.set("scripting.resolve_trigger_run_replay", (r) =>
        r.admin.triggerRuns().resolve(TRIGGER_RUN_ID, TriggerRunDecision.REPLAY),
    );
    cases.set("scripting.resolve_trigger_run_discard", (r) =>
        r.admin.triggerRuns().resolve(TRIGGER_RUN_ID, TriggerRunDecision.DISCARD),
    );
}

function users(cases: Map<string, FixtureCall>): void {
    cases.set("users.authenticate", (r) => r.raw(r.encoder.authenticate("alice", "Secret-1234")));
    cases.set("users.create", (r) =>
        r.admin.users().create("bob", "Secret-1234", {
            admin: false,
            globalPermissions: [GlobalPermission.CREATE_PROJECT],
            projectPermissions: { shop: DataPermission.READ_WRITE },
            collectionPermissions: { "shop|orders": DataPermission.READ },
            scriptPermissions: { shop: ScriptPermission.MANAGE },
        }),
    );
    cases.set("users.create_minimal", (r) => r.admin.users().create("bob", "Secret-1234"));
    cases.set("users.delete", (r) => r.admin.users().delete("bob"));
    cases.set("users.change_permissions", (r) =>
        r.admin.users().changePermissions("bob", {
            projectPermissions: { shop: DataPermission.READ },
            scriptPermissions: { shop: ScriptPermission.RUN },
        }),
    );
    cases.set("users.set_password_own", (r) => r.raw(r.scripts.setPassword("alice", "Secret-1234", "Secret-5678")));
    cases.set("users.set_password_admin", (r) => r.admin.users().setPassword("bob", "Secret-5678"));
    cases.set("users.list", (r) => r.admin.users().list());
    cases.set("users.list_filtered", (r) => r.admin.users().list(field("admin").eq(true)));
    cases.set("users.set_project_owners", (r) => r.shop.setOwners(["alice", "bob"]));
}

export function addAdminCases(cases: Map<string, FixtureCall>): void {
    ddl(cases);
    listenAndTransactions(cases);
    procedures(cases);
    sharedModules(cases);
    resources(cases);
    triggersAndSchedules(cases);
    entrypoints(cases);
    middlewares(cases);
    adminScripts(cases);
    users(cases);
}
