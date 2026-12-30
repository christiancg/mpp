package io.github.christiancg.mpp.client;

import static io.github.christiancg.mpp.client.query.Filters.field;

import io.github.christiancg.mpp.client.admin.DataPermission;
import io.github.christiancg.mpp.client.admin.GlobalPermission;
import io.github.christiancg.mpp.client.admin.Permissions;
import io.github.christiancg.mpp.client.admin.ScriptPermission;
import io.github.christiancg.mpp.client.admin.TransactionDecision;
import io.github.christiancg.mpp.client.admin.TriggerRunDecision;
import io.github.christiancg.mpp.client.admin.TriggerRunStatus;
import io.github.christiancg.mpp.client.quotas.ProjectQuota;
import io.github.christiancg.mpp.client.quotas.ProjectQuotaChanges;
import io.github.christiancg.mpp.client.scripting.EntrypointDefinition;
import io.github.christiancg.mpp.client.scripting.EntrypointMethod;
import io.github.christiancg.mpp.client.scripting.MiddlewareCriteria;
import io.github.christiancg.mpp.client.scripting.MiddlewareDefinition;
import io.github.christiancg.mpp.client.scripting.MiddlewareMatch;
import io.github.christiancg.mpp.client.scripting.MiddlewarePhase;
import io.github.christiancg.mpp.client.scripting.MiddlewareTarget;
import io.github.christiancg.mpp.client.scripting.ProcedureDefinition;
import io.github.christiancg.mpp.client.scripting.ScheduleDefinition;
import io.github.christiancg.mpp.client.scripting.TriggerDefinition;
import io.github.christiancg.mpp.client.scripting.TriggerEvent;
import io.github.christiancg.mpp.client.scripting.TriggerMode;
import io.github.christiancg.mpp.client.scripting.TriggerTiming;
import io.github.christiancg.mpp.client.shared.SharedModuleDefinition;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class WireFixtureAdminCases {
    private static final String LISTEN_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String RUN_ID = "8f0e1a2b";

    private WireFixtureAdminCases() {
    }

    static void add(Map<String, Consumer<Recorder>> cases) {
        ddl(cases);
        listenAndTransactions(cases);
        scripting(cases);
        sharedModules(cases);
        entrypoints(cases);
        middlewares(cases);
        users(cases);
    }

    private static void ddl(Map<String, Consumer<Recorder>> cases) {
        cases.put("ddl.list_projects", r -> r.channel.send(null, r.encoder.listProjects()));
        cases.put("ddl.create_project", r -> r.shop.create());
        cases.put("ddl.create_project_with_quotas", r -> r.shop.create(ProjectQuotaChanges.create()
                .set(ProjectQuota.SERVICES, 4).set(ProjectQuota.DATA_BYTES, 1_073_741_824L)));
        cases.put("ddl.set_project_quotas", r -> r.shop
                .setQuotas(ProjectQuotaChanges.create().set(ProjectQuota.SERVICES, 8).reset(ProjectQuota.DATA_BYTES)));
        cases.put("ddl.drop_project", r -> r.shop.drop());
        cases.put("ddl.list_collections", r -> r.shop.listCollections());
        cases.put("ddl.create_collection", r -> r.orders.create());
        cases.put("ddl.drop_collection", r -> r.orders.drop());
        cases.put("indexes.create_one", r -> r.orders.indexes().create("email"));
        cases.put("indexes.create_many", r -> r.orders.indexes().create("email", "status"));
        cases.put("indexes.create_compound", r -> r.orders.indexes().createCompound("tenantId", "email"));
        cases.put("indexes.create_unique", r -> r.orders.indexes().createUnique("email"));
        cases.put("indexes.create_unique_compound", r -> r.orders.indexes().createUnique("tenantId", "email"));
        cases.put("indexes.create_text", r -> r.orders.indexes().createText("title"));
        cases.put("indexes.drop", r -> r.orders.indexes().drop("email"));
        cases.put("indexes.drop_text", r -> r.orders.indexes().dropText("title"));
        cases.put("indexes.reindex_all", r -> r.orders.indexes().reindex());
        cases.put("indexes.reindex_fields", r -> r.orders.indexes().reindex("email"));
        cases.put("indexes.reindex_primary_key", r -> r.orders.indexes().reindexPrimaryKey());
        cases.put("schema.save", r -> r.orders.schema().save(Document.of("type", "object", "required",
                List.of("status"), "properties", Document.of("status", Document.of("type", "string")))));
        cases.put("schema.get", r -> r.orders.schema().get());
        cases.put("schema.delete", r -> r.orders.schema().delete());
        cases.put("info.server_info", r -> r.channel.send(null, r.encoder.serverInfo()));
        cases.put("info.project_stats_all", r -> r.channel.send(null, r.encoder.projectStats()));
        cases.put("info.close_connection", r -> r.channel.send(null, r.encoder.closeConnection()));
    }

    private static void listenAndTransactions(Map<String, Consumer<Recorder>> cases) {
        cases.put("listen.filter", r -> r.channel.send(null,
                r.encoder.listen("shop", "orders", r.orders.query().filter(field("status").eq("pending")).steps())));
        cases.put("listen.all",
                r -> r.channel.send(null, r.encoder.listen("shop", "orders", r.orders.query().steps())));
        cases.put("listen.stop", r -> r.channel.send(null, r.encoder.stopListen(LISTEN_ID)));
        cases.put("transactions.start", r -> r.channel.send(null, r.encoder.startTransaction()));
        cases.put("transactions.commit", r -> r.channel.send(null, r.encoder.commitTransaction()));
        cases.put("transactions.rollback", r -> r.channel.send(null, r.encoder.rollbackTransaction()));
        cases.put("transactions.list", r -> r.admin.transactions().list());
        cases.put("transactions.resolve_commit",
                r -> r.admin.transactions().resolve(LISTEN_ID, TransactionDecision.COMMIT));
        cases.put("transactions.resolve_abort",
                r -> r.admin.transactions().resolve(LISTEN_ID, TransactionDecision.ABORT));
    }

    private static void scripting(Map<String, Consumer<Recorder>> cases) {
        cases.put("scripting.run_script", r -> r.shop.runScript("return 1;", Document.of("id", "o-1")));
        cases.put("scripting.run_script_no_args", r -> r.shop.runScript("return 1;"));
        cases.put("scripting.save_procedure", r -> r.shop.procedures().save(ProcedureDefinition
                .builder("recalc", "return 1;").description("totals").enabled(true).ifVersion(3).build()));
        cases.put("scripting.save_procedure_minimal",
                r -> r.shop.procedures().save(ProcedureDefinition.builder("recalc", "return 1;").build()));
        cases.put("scripting.delete_procedure", r -> r.shop.procedures().delete("recalc"));
        cases.put("scripting.list_procedures", r -> r.shop.procedures().list(true));
        cases.put("scripting.list_procedures_default", r -> r.shop.procedures().list());
        cases.put("scripting.call_procedure", r -> r.shop.procedures().call("recalc", Document.of("id", "o-1")));
        cases.put("scripting.call_procedure_no_args", r -> r.shop.procedures().call("recalc"));
        cases.put("scripting.save_trigger", r -> r.orders.triggers().save(TriggerDefinition.builder("audit", "recalc")
                .events(TriggerEvent.CREATED, TriggerEvent.UPDATED, TriggerEvent.DELETED).timing(TriggerTiming.AFTER)
                .mode(TriggerMode.DOCUMENT).allowCascade(false).enabled(true).ifVersion(1).build()));
        cases.put("scripting.save_trigger_before", r -> r.orders.triggers().save(TriggerDefinition
                .builder("normalize", "normalize").events(TriggerEvent.CREATED).timing(TriggerTiming.BEFORE).build()));
        cases.put("scripting.save_trigger_batch", r -> r.orders.triggers().save(TriggerDefinition
                .builder("rollup", "rollup").events(TriggerEvent.CREATED).mode(TriggerMode.BATCH).build()));
        cases.put("scripting.save_trigger_timeout",
                r -> r.orders.triggers().save(TriggerDefinition.builder("notify", "sendReceipt")
                        .events(TriggerEvent.CREATED).timeout(Duration.ofSeconds(15)).build()));
        cases.put("scripting.delete_trigger", r -> r.orders.triggers().delete("audit"));
        cases.put("scripting.list_triggers_collection", r -> r.orders.triggers().list());
        cases.put("scripting.list_triggers_project", r -> r.shop.listTriggers());
        cases.put("scripting.test_trigger",
                r -> r.orders.triggers().test("normalize", TriggerEvent.CREATED, Document.of("_id", "o-1", "qty", 2)));
        cases.put("scripting.save_schedule_cron",
                r -> r.shop.schedules()
                        .save(ScheduleDefinition.builder("nightly", "rollup").cron("0 3 * * *")
                                .args(Document.of("days", 1)).timeout(Duration.ofSeconds(60)).description("rollup")
                                .enabled(true).ifVersion(2).build()));
        cases.put("scripting.save_schedule_interval", r -> r.shop.schedules()
                .save(ScheduleDefinition.builder("poll", "poll").interval(Duration.ofMinutes(1)).build()));
        cases.put("scripting.delete_schedule", r -> r.shop.schedules().delete("nightly"));
        cases.put("scripting.list_schedules", r -> r.shop.schedules().list(true));
        cases.put("scripting.list_schedules_default", r -> r.shop.schedules().list());
        cases.put("scripting.list_script_runs", r -> r.admin.scriptRuns().list());
        cases.put("scripting.cancel_script_run",
                r -> r.admin.scriptRuns().cancel("3f6c1e2a-8b47-4d90-9a11-5c2e7d0b4f83"));
        cases.put("scripting.list_trigger_runs", r -> r.admin.triggerRuns().list());
        cases.put("scripting.list_trigger_runs_dead_lettered",
                r -> r.admin.triggerRuns().list(TriggerRunStatus.DEAD_LETTERED));
        cases.put("scripting.resolve_trigger_run_replay",
                r -> r.admin.triggerRuns().resolve(RUN_ID, TriggerRunDecision.REPLAY));
        cases.put("scripting.resolve_trigger_run_discard",
                r -> r.admin.triggerRuns().resolve(RUN_ID, TriggerRunDecision.DISCARD));
    }

    private static void sharedModules(Map<String, Consumer<Recorder>> cases) {
        cases.put("scripting.save_shared_module",
                r -> r.sharedModules.save(SharedModuleDefinition.builder("postgres", "export const one = 1;")
                        .description("driver").sharedWith("shop", "billing").enabled(true).ifVersion(2).build()));
        cases.put("scripting.save_shared_module_all_projects", r -> r.sharedModules
                .save(SharedModuleDefinition.builder("text", "export const one = 1;").sharedWithAllProjects().build()));
        cases.put("scripting.delete_shared_module", r -> r.sharedModules.delete("postgres"));
        cases.put("scripting.list_shared_modules", r -> r.sharedModules.list("shop", true));
        cases.put("scripting.list_shared_modules_default", r -> r.sharedModules.list());
    }

    private static void entrypoints(Map<String, Consumer<Recorder>> cases) {
        cases.put("scripting.save_entrypoint",
                r -> r.shop.entrypoints()
                        .save(EntrypointDefinition.builder("getOrder", EntrypointMethod.GET, "/orders/{id}")
                                .procedureName("getOrder").timeout(Duration.ofSeconds(5)).description("Order by id")
                                .enabled(true).ifVersion(2).build()));
        cases.put("scripting.save_entrypoint_inline", r -> r.shop.entrypoints().save(EntrypointDefinition
                .builder("createOrder", EntrypointMethod.POST, "/orders")
                .procedure(ProcedureDefinition
                        .builder("createOrder", "import args from \"args\";\nreturn {status: 201, body: args.body};")
                        .description("Creates an order").enabled(true).build())
                .build()));
        cases.put("scripting.save_entrypoint_inline_if_version",
                r -> r.shop.entrypoints()
                        .save(EntrypointDefinition.builder("createOrder", EntrypointMethod.POST, "/orders")
                                .procedure(ProcedureDefinition.builder("createOrder", "return 1;").ifVersion(0).build())
                                .ifVersion(0).build()));
        cases.put("scripting.delete_entrypoint", r -> r.shop.entrypoints().delete("getOrder"));
        cases.put("scripting.list_entrypoints", r -> r.shop.entrypoints().list());
        cases.put("scripting.save_entrypoint_live",
                r -> r.shop.entrypoints()
                        .save(EntrypointDefinition.builder("orderLive", EntrypointMethod.GET, "/orders/{id}/live")
                                .procedureName("orderLive").live(true).build()));
        cases.put("scripting.close_live_streams", r -> r.shop.entrypoints().closeLiveStreams("orderLive"));
        cases.put("scripting.close_live_streams_project", r -> r.shop.entrypoints().closeLiveStreams());
    }

    private static void middlewares(Map<String, Consumer<Recorder>> cases) {
        cases.put("scripting.save_middleware",
                r -> r.shop
                        .middlewares().save(
                                MiddlewareDefinition
                                        .builder("auth", MiddlewarePhase.INGRESS).order(
                                                10)
                                        .match(MiddlewareMatch.of(
                                                MiddlewareCriteria.builder()
                                                        .methods(EntrypointMethod.POST, EntrypointMethod.DELETE)
                                                        .pathPrefix("/orders").build(),
                                                MiddlewareCriteria.builder().entrypoints("listOrders").build()))
                                        .procedureName("checkToken").timeout(Duration.ofSeconds(2))
                                        .description("Bearer-token filter").enabled(true).ifVersion(2).build()));
        cases.put("scripting.save_middleware_targets", r -> r.shop.middlewares().save(MiddlewareDefinition
                .builder("adminOnly", MiddlewarePhase.INGRESS).order(10)
                .match(MiddlewareMatch.of(
                        MiddlewareCriteria.builder().targets(MiddlewareTarget.FILE).pathPrefix("/admin").build(),
                        MiddlewareCriteria.builder().targets(MiddlewareTarget.FILE).pathPrefix("/admin/public")
                                .build()))
                .procedureName("requireSession").build()));
        cases.put("scripting.save_middleware_inline",
                r -> r.shop.middlewares()
                        .save(MiddlewareDefinition.builder("cors", MiddlewarePhase.EGRESS)
                                .procedure(ProcedureDefinition
                                        .builder("cors",
                                                "import { next } from \"middleware\";\n"
                                                        + "next({headers: {\"access-control-allow-origin\": \"*\"}});")
                                        .description("Adds CORS headers").enabled(true).build())
                                .build()));
        cases.put("scripting.save_middleware_inline_if_version",
                r -> r.shop.middlewares().save(MiddlewareDefinition.builder("cors", MiddlewarePhase.EGRESS)
                        .procedure(ProcedureDefinition.builder("cors", "return 1;").ifVersion(4).build()).build()));
        cases.put("scripting.delete_middleware", r -> r.shop.middlewares().delete("auth"));
        cases.put("scripting.list_middlewares", r -> r.shop.middlewares().list());
    }

    private static void users(Map<String, Consumer<Recorder>> cases) {
        cases.put("users.authenticate", r -> r.channel.send(null, r.encoder.authenticate("alice", "Secret-1234")));
        cases.put("users.create", r -> r.admin.users().create("bob", "Secret-1234",
                Permissions.builder().admin(false).global(GlobalPermission.CREATE_PROJECT)
                        .project("shop", DataPermission.READ_WRITE).collection("shop", "orders", DataPermission.READ)
                        .script("shop", ScriptPermission.MANAGE).build()));
        cases.put("users.create_minimal", r -> r.admin.users().create("bob", "Secret-1234"));
        cases.put("users.delete", r -> r.admin.users().delete("bob"));
        cases.put("users.change_permissions", r -> r.admin.users().changePermissions("bob", Permissions.builder()
                .project("shop", DataPermission.READ).script("shop", ScriptPermission.RUN).build()));
        cases.put("users.set_password_own",
                r -> r.channel.send(null, r.scripts.setPassword("alice", "Secret-1234", "Secret-5678")));
        cases.put("users.set_password_admin", r -> r.admin.users().setPassword("bob", "Secret-5678"));
        cases.put("users.list", r -> r.admin.users().list());
        cases.put("users.list_filtered", r -> r.admin.users().list(field("admin").eq(true)));
        cases.put("users.set_project_owners", r -> r.shop.setOwners(List.of("alice", "bob")));
    }
}
