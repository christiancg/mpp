using System;
using System.Collections.Generic;
using System.Threading.Tasks;
using Mpp.Client.Admin;
using Mpp.Client.Files;
using Mpp.Client.Internal;
using Mpp.Client.Scripting;
using static Mpp.Client.Query.Filters;

namespace Mpp.Client.Tests.Fixtures;

internal static class WireFixtureAdminCases
{
    private const string ListenId = "550e8400-e29b-41d4-a716-446655440000";
    private const string RunId = "8f0e1a2b";
    private static readonly string[] RequiredFields = ["status"];

    public static void Add(Dictionary<string, FixtureCall> cases)
    {
        Ddl(cases);
        ListenAndTransactions(cases);
        Procedures(cases);
        SharedModules(cases);
        Resources(cases);
        TriggersAndSchedules(cases);
        Entrypoints(cases);
        Middlewares(cases);
        Files(cases);
        AdminScripts(cases);
        Users(cases);
    }

    private static void Ddl(Dictionary<string, FixtureCall> cases)
    {
        cases["ddl.list_projects"] = r => r.Raw(RequestEncoder.Request("LIST_PROJECTS"));
        cases["ddl.create_project"] = r => r.Shop.CreateAsync();
        cases["ddl.create_project_with_quotas"] = r => r.Shop.CreateAsync(new Dictionary<ProjectQuota, long>
        {
            [ProjectQuota.Services] = 4,
            [ProjectQuota.DataBytes] = 1073741824,
        });
        cases["ddl.set_project_quotas"] = r => r.Shop.SetQuotasAsync(new Dictionary<ProjectQuota, long?>
        {
            [ProjectQuota.Services] = 8,
            [ProjectQuota.DataBytes] = null,
        });
        cases["ddl.drop_project"] = r => r.Shop.DropAsync();
        cases["ddl.list_collections"] = r => r.Shop.ListCollectionsAsync();
        cases["ddl.create_collection"] = r => r.Orders.CreateAsync();
        cases["ddl.drop_collection"] = r => r.Orders.DropAsync();
        cases["indexes.create_one"] = r => r.Orders.Indexes().CreateAsync("email");
        cases["indexes.create_many"] = r => r.Orders.Indexes().CreateAsync("email", "status");
        cases["indexes.create_compound"] = r => r.Orders.Indexes().CreateCompoundAsync("tenantId", "email");
        cases["indexes.create_unique"] = r => r.Orders.Indexes().CreateUniqueAsync("email");
        cases["indexes.create_unique_compound"] = r => r.Orders.Indexes().CreateUniqueAsync("tenantId", "email");
        cases["indexes.create_text"] = r => r.Orders.Indexes().CreateTextAsync("title");
        cases["indexes.drop"] = r => r.Orders.Indexes().DropAsync("email");
        cases["indexes.drop_text"] = r => r.Orders.Indexes().DropTextAsync("title");
        cases["indexes.reindex_all"] = r => r.Orders.Indexes().ReindexAsync();
        cases["indexes.reindex_fields"] = r => r.Orders.Indexes().ReindexAsync("email");
        cases["indexes.reindex_primary_key"] = r => r.Orders.Indexes().ReindexPrimaryKeyAsync();
        cases["schema.save"] = r => r.Orders.Schema().SaveAsync(Document.Of(
            "type", "object",
            "required", RequiredFields,
            "properties", Document.Of("status", Document.Of("type", "string"))));
        cases["schema.get"] = r => r.Orders.Schema().GetAsync();
        cases["schema.delete"] = r => r.Orders.Schema().DeleteAsync();
        cases["info.server_info"] = r => r.Raw(RequestEncoder.Request("SERVER_INFO"));
        cases["info.project_stats_all"] = r => r.Raw(RequestEncoder.Request("GET_PROJECT_STATS"));
        cases["info.close_connection"] = r => r.Raw(RequestEncoder.Request("CLOSE_CONNECTION"));
    }

    private static void ListenAndTransactions(Dictionary<string, FixtureCall> cases)
    {
        cases["listen.filter"] = r => r.Raw(r.Encoder.Listen("shop", "orders", r.Orders.Query().Filter(Field("status").Eq("pending")).Steps));
        cases["listen.all"] = r => r.Raw(r.Encoder.Listen("shop", "orders", r.Orders.Query().Steps));
        cases["listen.stop"] = r => r.Raw(RequestEncoder.StopListen(ListenId));
        cases["transactions.start"] = r => r.Raw(RequestEncoder.Request("START_TRANSACTION"));
        cases["transactions.commit"] = r => r.Raw(RequestEncoder.Request("COMMIT_TRANSACTION"));
        cases["transactions.rollback"] = r => r.Raw(RequestEncoder.Request("ROLLBACK_TRANSACTION"));
        cases["transactions.list"] = r => r.Admin.Transactions().ListAsync();
        cases["transactions.resolve_commit"] = r => r.Admin.Transactions().ResolveAsync(ListenId, TransactionDecision.Commit);
        cases["transactions.resolve_abort"] = r => r.Admin.Transactions().ResolveAsync(ListenId, TransactionDecision.Abort);
    }

    private static void Procedures(Dictionary<string, FixtureCall> cases)
    {
        cases["scripting.run_script"] = r => r.Shop.RunScriptAsync("return 1;", Document.Of("id", "o-1"));
        cases["scripting.run_script_no_args"] = r => r.Shop.RunScriptAsync("return 1;");
        cases["scripting.save_procedure"] = r => r.Shop.Procedures().SaveAsync(
            new ProcedureDefinition("recalc", "return 1;") { Description = "totals", Enabled = true, IfVersion = 3 });
        cases["scripting.save_procedure_minimal"] = r => r.Shop.Procedures().SaveAsync(new ProcedureDefinition("recalc", "return 1;"));
        cases["scripting.delete_procedure"] = r => r.Shop.Procedures().DeleteAsync("recalc");
        cases["scripting.list_procedures"] = r => r.Shop.Procedures().ListAsync(true);
        cases["scripting.list_procedures_default"] = r => r.Shop.Procedures().ListAsync();
        cases["scripting.call_procedure"] = r => r.Shop.Procedures().CallAsync("recalc", Document.Of("id", "o-1"));
        cases["scripting.call_procedure_no_args"] = r => r.Shop.Procedures().CallAsync("recalc");
    }

    private static void SharedModules(Dictionary<string, FixtureCall> cases)
    {
        cases["scripting.save_shared_module"] = r => r.SharedModules.SaveAsync(new SharedModuleDefinition("postgres", "export const one = 1;")
        {
            Description = "driver",
            Projects = ["shop", "billing"],
            Enabled = true,
            IfVersion = 2,
        });
        cases["scripting.save_shared_module_all_projects"] = r => r.SharedModules.SaveAsync(
            new SharedModuleDefinition("text", "export const one = 1;") { AllProjects = true });
        cases["scripting.delete_shared_module"] = r => r.SharedModules.DeleteAsync("postgres");
        cases["scripting.list_shared_modules"] = r => r.SharedModules.ListAsync("shop", includeSource: true);
        cases["scripting.list_shared_modules_default"] = r => r.SharedModules.ListAsync();
    }

    private static void Resources(Dictionary<string, FixtureCall> cases)
    {
        cases["scripting.save_resource_config"] = r => r.Shop.Resources().SaveAsync(
            new ResourceDefinition("featureFlags", ResourceKind.Config) { Value = Document.Of("beta", true), Description = "flags" });
        cases["scripting.save_resource_secret"] = r => r.Shop.Resources().SaveAsync(
            new ResourceDefinition("stripeKey", ResourceKind.Secret) { Value = "sk_live_123" });
        cases["scripting.save_resource_service"] = r => r.Shop.Resources().SaveAsync(new ResourceDefinition("pgPool", ResourceKind.Service)
        {
            Description = "Postgres pool",
            Source = "export async function query(sql, params) { return [sql, params]; }",
            Options = new ServiceOptions { IdleTimeout = TimeSpan.FromMinutes(5), CallTimeout = TimeSpan.FromSeconds(5), MaxPendingCalls = 256 },
            IfVersion = 3,
            Enabled = true,
        });
        cases["scripting.delete_resource"] = r => r.Shop.Resources().DeleteAsync("pgPool");
        cases["scripting.list_resources"] = r => r.Shop.Resources().ListAsync(["pgPool"], includeValues: true);
        cases["scripting.list_resources_default"] = r => r.Shop.Resources().ListAsync();
    }

    private static void TriggersAndSchedules(Dictionary<string, FixtureCall> cases)
    {
        cases["scripting.save_trigger"] = r => r.Orders.Triggers().SaveAsync(
            new TriggerDefinition("audit", "recalc", [TriggerEvent.Created, TriggerEvent.Updated, TriggerEvent.Deleted])
            {
                Timing = TriggerTiming.After,
                Mode = TriggerMode.Document,
                AllowCascade = false,
                Enabled = true,
                IfVersion = 1,
            });
        cases["scripting.save_trigger_before"] = r => r.Orders.Triggers().SaveAsync(
            new TriggerDefinition("normalize", "normalize", [TriggerEvent.Created]) { Timing = TriggerTiming.Before });
        cases["scripting.save_trigger_batch"] = r => r.Orders.Triggers().SaveAsync(
            new TriggerDefinition("rollup", "rollup", [TriggerEvent.Created]) { Mode = TriggerMode.Batch });
        cases["scripting.save_trigger_timeout"] = r => r.Orders.Triggers().SaveAsync(
            new TriggerDefinition("notify", "sendReceipt", [TriggerEvent.Created]) { Timeout = TimeSpan.FromSeconds(15) });
        cases["scripting.delete_trigger"] = r => r.Orders.Triggers().DeleteAsync("audit");
        cases["scripting.list_triggers_collection"] = r => r.Orders.Triggers().ListAsync();
        cases["scripting.list_triggers_project"] = r => r.Shop.ListTriggersAsync();
        cases["scripting.test_trigger"] = r => r.Orders.Triggers().TestAsync("normalize", TriggerEvent.Created, Document.Of("_id", "o-1", "qty", 2));
        cases["scripting.save_schedule_cron"] = r => r.Shop.Schedules().SaveAsync(new ScheduleDefinition("nightly", "rollup")
        {
            Cron = "0 3 * * *",
            Args = Document.Of("days", 1),
            Timeout = TimeSpan.FromSeconds(60),
            Description = "rollup",
            Enabled = true,
            IfVersion = 2,
        });
        cases["scripting.save_schedule_interval"] = r => r.Shop.Schedules().SaveAsync(
            new ScheduleDefinition("poll", "poll") { Interval = TimeSpan.FromSeconds(60) });
        cases["scripting.delete_schedule"] = r => r.Shop.Schedules().DeleteAsync("nightly");
        cases["scripting.list_schedules"] = r => r.Shop.Schedules().ListAsync(true);
        cases["scripting.list_schedules_default"] = r => r.Shop.Schedules().ListAsync();
    }

    private static void Entrypoints(Dictionary<string, FixtureCall> cases)
    {
        cases["scripting.save_entrypoint"] = r => r.Shop.Entrypoints().SaveAsync(
            new EntrypointDefinition("getOrder", EntrypointMethod.Get, "/orders/{id}")
            {
                ProcedureName = "getOrder",
                Timeout = TimeSpan.FromSeconds(5),
                Description = "Order by id",
                Enabled = true,
                IfVersion = 2,
            });
        cases["scripting.save_entrypoint_inline"] = r => r.Shop.Entrypoints().SaveAsync(
            new EntrypointDefinition("createOrder", EntrypointMethod.Post, "/orders")
            {
                Procedure = new ProcedureDefinition("createOrder", "import args from \"args\";\nreturn {status: 201, body: args.body};")
                {
                    Description = "Creates an order",
                    Enabled = true,
                },
            });
        cases["scripting.save_entrypoint_inline_if_version"] = r => r.Shop.Entrypoints().SaveAsync(
            new EntrypointDefinition("createOrder", EntrypointMethod.Post, "/orders")
            {
                Procedure = new ProcedureDefinition("createOrder", "return 1;") { IfVersion = 0 },
                IfVersion = 0,
            });
        cases["scripting.delete_entrypoint"] = r => r.Shop.Entrypoints().DeleteAsync("getOrder");
        cases["scripting.save_entrypoint_live"] = r => r.Shop.Entrypoints().SaveAsync(
            new EntrypointDefinition("orderLive", EntrypointMethod.Get, "/orders/{id}/live") { ProcedureName = "orderLive", Live = true });
        cases["scripting.list_entrypoints"] = r => r.Shop.Entrypoints().ListAsync();
        cases["scripting.close_live_streams"] = r => r.Shop.Entrypoints().CloseLiveStreamsAsync("orderLive");
        cases["scripting.close_live_streams_project"] = r => r.Shop.Entrypoints().CloseLiveStreamsAsync();
    }

    private static void Middlewares(Dictionary<string, FixtureCall> cases)
    {
        cases["scripting.save_middleware"] = r => r.Shop.Middlewares().SaveAsync(
            new MiddlewareDefinition("auth", MiddlewarePhase.Ingress)
            {
                Order = 10,
                Match = new MiddlewareMatch
                {
                    Methods = [EntrypointMethod.Post, EntrypointMethod.Delete],
                    PathPrefix = "/orders",
                    Exclude = [new MiddlewareCriteria { Entrypoints = ["listOrders"] }],
                },
                ProcedureName = "checkToken",
                Timeout = TimeSpan.FromSeconds(2),
                Description = "Bearer-token filter",
                Enabled = true,
                IfVersion = 2,
            });
        cases["scripting.save_middleware_targets"] = r => r.Shop.Middlewares().SaveAsync(
            new MiddlewareDefinition("adminOnly", MiddlewarePhase.Ingress)
            {
                Order = 10,
                Match = new MiddlewareMatch
                {
                    Targets = [MiddlewareTarget.File],
                    PathPrefix = "/admin",
                    Exclude = [new MiddlewareCriteria { Targets = [MiddlewareTarget.File], PathPrefix = "/admin/public" }],
                },
                ProcedureName = "requireSession",
            });
        cases["scripting.save_middleware_inline"] = r => r.Shop.Middlewares().SaveAsync(
            new MiddlewareDefinition("cors", MiddlewarePhase.Egress)
            {
                Procedure = new ProcedureDefinition(
                    "cors",
                    "import { next } from \"middleware\";\nnext({headers: {\"access-control-allow-origin\": \"*\"}});")
                {
                    Description = "Adds CORS headers",
                    Enabled = true,
                },
            });
        cases["scripting.save_middleware_inline_if_version"] = r => r.Shop.Middlewares().SaveAsync(
            new MiddlewareDefinition("cors", MiddlewarePhase.Egress)
            {
                Procedure = new ProcedureDefinition("cors", "return 1;") { IfVersion = 4 },
            });
        cases["scripting.delete_middleware"] = r => r.Shop.Middlewares().DeleteAsync("auth");
        cases["scripting.list_middlewares"] = r => r.Shop.Middlewares().ListAsync();
    }

    private static void Files(Dictionary<string, FixtureCall> cases)
    {
        cases["files.write_file"] = r => r.Shop.Files().WriteAsync("/public/index.html", "<h1>hi</h1>"u8.ToArray());
        cases["files.write_file_text"] = r => r.Shop.Files().AppendTextAsync("/logs/app.log", "started\n");
        cases["files.write_file_conditional"] = r => r.Shop.Files().WriteAsync(
            "/config.json",
            "{}"u8.ToArray(),
            new FileWriteOptions { Mode = FileWriteMode.Create, CreateParents = false, IfVersion = "0" });
        cases["files.read_file"] = r => r.Shop.Files().ReadRangeAsync("/public/index.html", 0, 1048576);
        cases["files.read_file_text"] = r => r.Shop.Files().ReadTextRangeAsync("/logs/app.log", 8, 4096);
        cases["files.stat_file"] = r => r.Shop.Files().StatAsync("/public/index.html");
        cases["files.list_files"] = r => Drain(r.Shop.Files().ListAsync(
            "/public",
            new FileListOptions { Recursive = true, PageSize = 1000, After = "/public/app.js" }));
        cases["files.delete_file"] = r => r.Shop.Files().DeleteAsync("/public", true);
        cases["files.move_file"] = r => r.Shop.Files().MoveAsync("/public", "/www");
        cases["files.make_directory"] = r => r.Shop.Files().MakeDirectoryAsync("/assets/img");
        StaticMounts(cases);
    }

    private static void StaticMounts(Dictionary<string, FixtureCall> cases)
    {
        cases["files.save_static_mount"] = r => r.Shop.StaticMounts().SaveAsync(new StaticMountDefinition("site", "/", "/public")
        {
            IndexFile = "index.html",
            FallbackFile = "index.html",
            CacheControl = "no-cache",
            ServeHidden = false,
            Description = "The storefront",
            Enabled = true,
            IfVersion = 3,
        });
        cases["files.save_static_mount_no_index"] = r => r.Shop.StaticMounts().SaveAsync(
            new StaticMountDefinition("downloads", "/downloads", "/files") { IndexFile = string.Empty });
        cases["files.delete_static_mount"] = r => r.Shop.StaticMounts().DeleteAsync("site");
        cases["files.list_static_mounts"] = r => r.Shop.StaticMounts().ListAsync();
    }

    private static async Task Drain(IAsyncEnumerable<FileInfo> entries)
    {
        await foreach (var _ in entries)
        {
        }
    }

    private static void AdminScripts(Dictionary<string, FixtureCall> cases)
    {
        cases["scripting.list_script_runs"] = r => r.Admin.ScriptRuns().ListAsync();
        cases["scripting.cancel_script_run"] = r => r.Admin.ScriptRuns().CancelAsync("3f6c1e2a-8b47-4d90-9a11-5c2e7d0b4f83");
        cases["scripting.list_trigger_runs"] = r => r.Admin.TriggerRuns().ListAsync();
        cases["scripting.list_trigger_runs_dead_lettered"] = r => r.Admin.TriggerRuns().ListAsync(TriggerRunStatus.DeadLettered);
        cases["scripting.resolve_trigger_run_replay"] = r => r.Admin.TriggerRuns().ResolveAsync(RunId, TriggerRunDecision.Replay);
        cases["scripting.resolve_trigger_run_discard"] = r => r.Admin.TriggerRuns().ResolveAsync(RunId, TriggerRunDecision.Discard);
    }

    private static void Users(Dictionary<string, FixtureCall> cases)
    {
        cases["users.authenticate"] = r => r.Raw(RequestEncoder.Authenticate("alice", "Secret-1234"));
        cases["users.create"] = r => r.Admin.Users().CreateAsync("bob", "Secret-1234", new Permissions
        {
            Admin = false,
            GlobalPermissions = [GlobalPermission.CreateProject],
            ProjectPermissions = new Dictionary<string, DataPermission> { ["shop"] = DataPermission.ReadWrite },
            CollectionPermissions = new Dictionary<string, DataPermission> { [Permissions.CollectionKey("shop", "orders")] = DataPermission.Read },
            ScriptPermissions = new Dictionary<string, ScriptPermission> { ["shop"] = ScriptPermission.Manage },
        });
        cases["users.create_minimal"] = r => r.Admin.Users().CreateAsync("bob", "Secret-1234");
        cases["users.delete"] = r => r.Admin.Users().DeleteAsync("bob");
        cases["users.change_permissions"] = r => r.Admin.Users().ChangePermissionsAsync("bob", new Permissions
        {
            ProjectPermissions = new Dictionary<string, DataPermission> { ["shop"] = DataPermission.Read },
            ScriptPermissions = new Dictionary<string, ScriptPermission> { ["shop"] = ScriptPermission.Run },
        });
        cases["users.set_password_own"] = r => r.Raw(ScriptRequestEncoder.SetPassword("alice", "Secret-1234", "Secret-5678"));
        cases["users.set_password_admin"] = r => r.Admin.Users().SetPasswordAsync("bob", "Secret-5678");
        cases["users.list"] = r => r.Admin.Users().ListAsync();
        cases["users.list_filtered"] = r => r.Admin.Users().ListAsync(Field("admin").Eq(true));
        cases["users.set_project_owners"] = r => r.Shop.SetOwnersAsync(["alice", "bob"]);
    }
}
