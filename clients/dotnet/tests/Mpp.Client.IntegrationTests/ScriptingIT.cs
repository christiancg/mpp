using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;
using Mpp.Client.Admin;
using Mpp.Client.Errors;
using Mpp.Client.IntegrationTests.Support;
using Mpp.Client.Scripting;
using Xunit;

namespace Mpp.Client.IntegrationTests;

public sealed class ScriptingIT(ScriptingIT.Server fixture) : IClassFixture<ScriptingIT.Server>
{
    private Project Shop => fixture.Client.Project("script_it");

    [Fact]
    public async Task RunScriptReturnsItsValueAndLogs()
    {
        var result = await Shop.RunScriptAsync(
            "import args from \"args\";\nconsole.log(\"hi \" + args.name);\nreturn { greeting: \"hello \" + args.name };",
            Document.Of("name", "Ana"));
        Assert.Equal("hello Ana", ((Document)result.Value!).GetString("greeting"));
        Assert.Equal("hi Ana", result.Logs[0]);
        Assert.Equal(2.0, (await Shop.RunScriptAsync("return 1 + 1;")).Value);
    }

    [Fact]
    public async Task ProceduresAreSavedListedCalledAndDeleted()
    {
        var procedures = Shop.Procedures();
        var version = await procedures.SaveAsync(new ProcedureDefinition("double_it", "import args from \"args\";\nreturn args.n * 2;") { Description = "doubles" });
        Assert.True(version > 0);
        Assert.Contains(await procedures.ListAsync(), procedure => procedure.Name == "double_it");
        Assert.NotNull((await procedures.ListAsync(true)).Single(procedure => procedure.Name == "double_it").Source);
        Assert.Equal(42.0, (await procedures.CallAsync("double_it", Document.Of("n", 21))).Value);
        await Assert.ThrowsAnyAsync<MppException>(() => procedures.SaveAsync(new ProcedureDefinition("double_it", "return 0;") { IfVersion = version + 10 }));
        await procedures.DeleteAsync("double_it");
        await Assert.ThrowsAnyAsync<MppException>(() => procedures.CallAsync("double_it"));
    }

    [Fact]
    public async Task TriggersFireTestRejectAndList()
    {
        await Shop.Procedures().SaveAsync(new ProcedureDefinition(
            "audit_write",
            "import db from \"db\";\nimport args from \"args\";\ndb.save(db.name, \"audit\", { _id: args.id, event: args.event });\nreturn true;"));
        await Shop.Procedures().SaveAsync(new ProcedureDefinition(
            "require_total",
            "export default function (document) {\n  if (document.total == null) { throw new Error(\"total missing\"); }\n  return true;\n}"));
        var orders = Shop.Collection("orders");
        var saved = await orders.Triggers().SaveAsync(new TriggerDefinition("audit", "audit_write", [TriggerEvent.Created]));
        Assert.True(saved.Version > 0);
        await orders.Triggers().SaveAsync(new TriggerDefinition("guard", "require_total", [TriggerEvent.Created]) { Timing = TriggerTiming.Before });
        Assert.Equal(2, (await orders.Triggers().ListAsync()).Count);
        Assert.Contains("guard", (await Shop.ListTriggersAsync()).Select(trigger => trigger.Name));
        var rejected = await orders.Triggers().TestAsync("guard", TriggerEvent.Created, Document.Of("_id", "t1"));
        Assert.Equal("REJECT", rejected.Decision);
        Assert.Contains("total missing", rejected.Reason, StringComparison.Ordinal);
        var accepted = await orders.Triggers().TestAsync("guard", TriggerEvent.Created, Document.Of("_id", "t2", "total", 1));
        Assert.Equal(("ACCEPT", null), (accepted.Decision, accepted.Reason));
        Assert.Empty(accepted.Stack);
        var refused = await Assert.ThrowsAnyAsync<MppException>(() => orders.SaveAsync(Document.Of("_id", "o1")));
        Assert.Equal("400-21", refused.RawCode);
        Assert.Contains("total missing", refused.Message, StringComparison.Ordinal);
        await orders.SaveAsync(Document.Of("_id", "o2", "total", 5));
        await Eventually.Until(() => Shop.Collection("audit").FindByIdAsync("o2"), row => row is not null);
        await orders.Triggers().DeleteAsync("audit");
        await orders.Triggers().DeleteAsync("guard");
        Assert.Empty(await orders.Triggers().ListAsync());
    }

    [Fact]
    public async Task DeadLetteredTriggerRunsAreListedAndResolved()
    {
        await Shop.Procedures().SaveAsync(new ProcedureDefinition("always_fails", "throw new Error(\"boom\");"));
        var notes = Shop.Collection("notes");
        await notes.CreateAsync();
        await notes.Triggers().SaveAsync(new TriggerDefinition("failing", "always_fails", [TriggerEvent.Created]));
        await notes.SaveAsync(Document.Of("_id", "n1"));
        var runs = fixture.Client.Admin().TriggerRuns();
        var deadLettered = await Eventually.Until(() => runs.ListAsync(TriggerRunStatus.DeadLettered), list => list.Count > 0);
        Assert.True((await runs.ListAsync()).Count >= deadLettered.Count);
        Assert.True(await runs.ResolveAsync(deadLettered[0].RunId, TriggerRunDecision.Discard));
    }

    [Fact]
    public async Task SchedulesAreSavedListedAndDeleted()
    {
        await Shop.Procedures().SaveAsync(new ProcedureDefinition("noop", "return 0;"));
        var schedules = Shop.Schedules();
        Assert.True(await schedules.SaveAsync(new ScheduleDefinition("hourly", "noop") { Cron = "0 * * * *", Args = Document.Of("a", 1) }) > 0);
        await schedules.SaveAsync(new ScheduleDefinition("poll", "noop") { Interval = TimeSpan.FromMinutes(5) });
        Assert.Equal(2, (await schedules.ListAsync()).Count);
        Assert.Contains(await schedules.ListAsync(true), schedule => schedule.Raw.Has("args"));
        Assert.Contains(await schedules.ListAsync(), schedule => schedule.IntervalMs == 300_000);
        await schedules.DeleteAsync("hourly");
        await schedules.DeleteAsync("poll");
        Assert.Empty(await schedules.ListAsync());
    }

    [Fact]
    public async Task EntrypointsAreSavedListedRefusedAndDeleted()
    {
        await Shop.Procedures().SaveAsync(new ProcedureDefinition("noop", "return 0;"));
        var entrypoints = Shop.Entrypoints();
        var ping = await entrypoints.SaveAsync(new EntrypointDefinition("ping", EntrypointMethod.Get, "/ping") { ProcedureName = "noop" });
        Assert.Equal(1, ping.Version);
        var echo = await entrypoints.SaveAsync(new EntrypointDefinition("echo", EntrypointMethod.Post, "/echo")
        {
            Procedure = new ProcedureDefinition("echo_body", "import args from \"args\";\nreturn {status: 200, body: args.body};"),
        });
        Assert.Equal(1, echo.ProcedureVersion);
        Assert.Contains(await Shop.Procedures().ListAsync(), procedure => procedure.Name == "echo_body");
        var listed = await entrypoints.ListAsync();
        var taken = await Assert.ThrowsAsync<ConflictException>(
            () => entrypoints.SaveAsync(new EntrypointDefinition("echo_two", EntrypointMethod.Post, "/echo-two")
            {
                Procedure = new ProcedureDefinition("echo_body", "return 0;") { IfVersion = 0 },
            }));
        Assert.Equal("409-8", taken.RawCode);
        Assert.Contains("echo_body", taken.Message);
        Assert.Equal(2, listed.Count);
        var pingInfo = listed.Single(entrypoint => entrypoint.Name == "ping");
        Assert.Equal(("GET", "/ping", "/script_it/ping", "noop", true), (pingInfo.Method, pingInfo.Path, pingInfo.Url, pingInfo.ProcedureName, pingInfo.Enabled));
        var conflict = await Assert.ThrowsAsync<ConflictException>(
            () => entrypoints.SaveAsync(new EntrypointDefinition("ping_again", EntrypointMethod.Get, "/ping") { ProcedureName = "noop" }));
        Assert.True(conflict.HasCode(ErrorCode.EntrypointRouteConflict));
        await entrypoints.DeleteAsync("ping");
        await entrypoints.DeleteAsync("echo");
        Assert.Empty(await entrypoints.ListAsync());
        Assert.Contains(await Shop.Procedures().ListAsync(), procedure => procedure.Name == "echo_body");
    }

    [Fact]
    public async Task MiddlewaresAreSavedListedRefusedAndDeleted()
    {
        await Shop.Procedures().SaveAsync(new ProcedureDefinition("pass_through", "import { next } from \"middleware\";\nnext();"));
        var middlewares = Shop.Middlewares();
        var auth = await middlewares.SaveAsync(new MiddlewareDefinition("auth", MiddlewarePhase.Ingress)
        {
            Order = 10,
            Match = new MiddlewareMatch
            {
                Methods = [EntrypointMethod.Post],
                PathPrefix = "/orders",
                Exclude = [new MiddlewareCriteria { Entrypoints = ["listOrders"] }],
            },
            ProcedureName = "pass_through",
        });
        Assert.Equal(1, auth.Version);
        var cors = await middlewares.SaveAsync(new MiddlewareDefinition("cors", MiddlewarePhase.Egress)
        {
            Procedure = new ProcedureDefinition(
                "cors_headers",
                "import { next } from \"middleware\";\nnext({headers: {\"access-control-allow-origin\": \"*\"}});"),
        });
        Assert.Equal((1L, 1L), (cors.Version, cors.ProcedureVersion));
        Assert.Contains(await Shop.Procedures().ListAsync(), procedure => procedure.Name == "cors_headers");
        var listed = await middlewares.ListAsync();
        Assert.Equal(["auth", "cors"], listed.Select(middleware => middleware.Name));
        var authInfo = listed[0];
        Assert.Equal(("INGRESS", 10, "pass_through", true), (authInfo.Phase, authInfo.Order, authInfo.ProcedureName, authInfo.Enabled));
        Assert.Equal("/orders", authInfo.Match!.GetString("pathPrefix"));
        Assert.Null(listed[1].Match);
        var stale = await Assert.ThrowsAsync<ConflictException>(() => middlewares.SaveAsync(
            new MiddlewareDefinition("auth", MiddlewarePhase.Ingress) { ProcedureName = "pass_through", IfVersion = 5 }));
        Assert.True(stale.HasCode(ErrorCode.DefinitionVersionConflict));
        await middlewares.DeleteAsync("auth");
        await middlewares.DeleteAsync("cors");
        Assert.Empty(await middlewares.ListAsync());
        Assert.Contains(await Shop.Procedures().ListAsync(), procedure => procedure.Name == "cors_headers");
    }

    [Fact]
    public async Task TriggerTimeoutIsSavedListedAndCapped()
    {
        await Shop.Procedures().SaveAsync(new ProcedureDefinition("slow_audit", "return true;"));
        var invoices = Shop.Collection("invoices");
        await invoices.CreateAsync();
        await invoices.Triggers().SaveAsync(new TriggerDefinition("notify", "slow_audit", [TriggerEvent.Created]) { Timeout = TimeSpan.FromSeconds(15) });
        await invoices.Triggers().SaveAsync(new TriggerDefinition("plain", "slow_audit", [TriggerEvent.Created]));
        var listed = await invoices.Triggers().ListAsync();
        Assert.Equal(15000L, listed.Single(trigger => trigger.Name == "notify").TimeoutMs);
        Assert.Equal(0L, listed.Single(trigger => trigger.Name == "plain").TimeoutMs);
        var refused = await Assert.ThrowsAnyAsync<MppException>(() => invoices.Triggers().SaveAsync(
            new TriggerDefinition("huge", "slow_audit", [TriggerEvent.Created]) { Timeout = TimeSpan.FromDays(1) }));
        Assert.True(refused.HasCode(ErrorCode.InvalidTrigger));
    }

    [Fact]
    public async Task MiddlewareTargetsAreSavedAndListed()
    {
        await Shop.Procedures().SaveAsync(new ProcedureDefinition("require_session", "import { next } from \"middleware\";\nnext();"));
        var middlewares = Shop.Middlewares();
        await middlewares.SaveAsync(new MiddlewareDefinition("admin_only", MiddlewarePhase.Ingress)
        {
            Match = new MiddlewareMatch
            {
                Targets = [MiddlewareTarget.File],
                PathPrefix = "/admin",
                Exclude = [new MiddlewareCriteria { Targets = [MiddlewareTarget.File], PathPrefix = "/admin/public" }],
            },
            ProcedureName = "require_session",
        });
        try
        {
            var match = (await middlewares.ListAsync()).Single(middleware => middleware.Name == "admin_only").Match!;
            Assert.Equal(["FILE"], match.GetList("targets")!.Select(target => target!.ToString()));
            var rule = Assert.IsType<Document>(match.GetList("exclude")!.Single());
            Assert.Equal(["FILE"], rule.GetList("targets")!.Select(target => target!.ToString()));
        }
        finally
        {
            await middlewares.DeleteAsync("admin_only");
        }
    }

    [Fact]
    public async Task LiveEntrypointsAreSavedListedClosedAndCounted()
    {
        await Shop.Procedures().SaveAsync(new ProcedureDefinition("live_feed", "return 0;"));
        var entrypoints = Shop.Entrypoints();
        try
        {
            await entrypoints.SaveAsync(new EntrypointDefinition("live_feed", EntrypointMethod.Get, "/live-feed") { ProcedureName = "live_feed", Live = true });
            var listed = await entrypoints.ListAsync();
            Assert.True(listed.Single(entrypoint => entrypoint.Name == "live_feed").Live);
            var refused = await Assert.ThrowsAnyAsync<MppException>(() => entrypoints.SaveAsync(
                new EntrypointDefinition("live_post", EntrypointMethod.Post, "/live-post") { ProcedureName = "live_feed", Live = true }));
            Assert.True(refused.HasCode(ErrorCode.InvalidEntrypoint));
            Assert.DoesNotContain(await entrypoints.ListAsync(), entrypoint => entrypoint.Name == "live_post");
            Assert.Equal(0, await entrypoints.CloseLiveStreamsAsync("live_feed"));
            Assert.Equal(0, await entrypoints.CloseLiveStreamsAsync());
            Assert.Equal(0, await fixture.Client.Admin().ScriptRuns().CloseLiveStreamsAsync());
            var missing = await Assert.ThrowsAsync<NotFoundException>(
                () => fixture.Client.Project("no_such_live").Entrypoints().CloseLiveStreamsAsync());
            Assert.True(missing.HasCode(ErrorCode.ProjectNotFound));
            var stats = await Shop.StatsAsync();
            var project = stats.GetList("projects")!.Cast<Document>().Single(entry => entry.GetString("name") == "script_it");
            Assert.Equal(0, project.GetDocument("liveStreams")!.GetDouble("open"));
            var node = stats.GetDocument("liveStreams")!;
            Assert.Equal(0, node.GetDouble("open"));
            Assert.True(node.GetDouble("capacity") > 0);
        }
        finally
        {
            await entrypoints.DeleteAsync("live_feed");
        }
    }

    [Fact]
    public async Task ALongScriptIsListedAndCancelled()
    {
        var running = Shop.RunScriptAsync("let i = 0;\nwhile (true) { i++; }");
        var scripts = await Eventually.Until(() => fixture.Client.Admin().ScriptRuns().ListAsync(), list => list.Count > 0);
        Assert.True(await fixture.Client.Admin().ScriptRuns().CancelAsync(scripts[0].RunId));
        await Assert.ThrowsAnyAsync<MppException>(() => running);
    }

    public sealed class Server : ServerFixture
    {
        protected override IReadOnlyDictionary<string, string> Config => new Dictionary<string, string>
        {
            ["triggersEnabled"] = "true",
            ["triggerMaxAttempts"] = "1",
            ["triggerRetryBackoffMs"] = "100",
        };

        protected override async Task SeedAsync()
        {
            var shop = Client.Project("script_it");
            await shop.CreateAsync();
            await shop.Collection("orders").CreateAsync();
            await shop.Collection("audit").CreateAsync();
        }
    }
}
