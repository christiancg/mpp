using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.Json.Nodes;
using System.Threading.Tasks;
using Mpp.Client.Admin;
using Mpp.Client.Errors;
using Mpp.Client.Query;
using Mpp.Client.Tests.Support;
using Mpp.Client.Values;
using Xunit;

namespace Mpp.Client.Tests.Unit;

public sealed class FacadeTests
{
    private readonly Recorder _recorder = new();

    private void Reply(string field, JsonNode value) =>
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject { [field] = value.DeepClone() });

    [Fact]
    public async Task DeleteWhereSendsTheConditionAndReadsTheCount()
    {
        Reply("deletedCount", JsonValue.Create(3));
        Assert.Equal(3, await _recorder.Orders.DeleteWhereAsync(Filters.Field("status").Eq("archived")));
        var condition = _recorder.Channel.Last["condition"]!;
        Assert.Equal("EQUALS", condition["fieldOperatorType"]!.GetValue<string>());
        Assert.Equal("status", condition["field"]!.GetValue<string>());
        Assert.Equal(3, await _recorder.TypedOrders.DeleteWhereAsync(order => order.Total < 100));
        Assert.Equal("SMALLER_THAN", _recorder.Channel.Last["condition"]!["fieldOperatorType"]!.GetValue<string>());
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Equal(0, await _recorder.Orders.DeleteWhereAsync(Filters.Field("status").Eq("archived")));
        await Assert.ThrowsAsync<ArgumentNullException>(() => _recorder.Orders.DeleteWhereAsync((Filter)null!));
        await Assert.ThrowsAsync<NotSupportedException>(
            () => _recorder.TypedOrders.DeleteWhereAsync(order => order.Total < order.Discount));
    }

    [Fact]
    public async Task UpdateWhereSendsTheConditionAndTheFieldsAndReadsTheCount()
    {
        Reply("updatedCount", JsonValue.Create(2));
        Assert.Equal(2, await _recorder.Orders.UpdateWhereAsync(Filters.Field("status").Eq("pending"), new { Status = "expired", Id = "x" }));
        Assert.Equal("SAVE", _recorder.Channel.Last["type"]!.GetValue<string>());
        Assert.Equal("EQUALS", _recorder.Channel.Last["condition"]!["fieldOperatorType"]!.GetValue<string>());
        Assert.Equal("""{"status":"expired","_id":"x"}""", _recorder.Channel.Last["document"]!.ToJsonString());
        Assert.Equal(2, await _recorder.TypedOrders.UpdateWhereAsync(order => order.Total < 100, Document.Of("paid", true)));
        Assert.Equal("SMALLER_THAN", _recorder.Channel.Last["condition"]!["fieldOperatorType"]!.GetValue<string>());
        Assert.Equal("""{"paid":true}""", _recorder.Channel.Last["document"]!.ToJsonString());
        await _recorder.Orders.UpdateWhereAsync(Filters.Field("paid").Eq(true), new Dictionary<string, object?> { ["Status"] = "done" });
        Assert.Equal("""{"Status":"done"}""", _recorder.Channel.Last["document"]!.ToJsonString());
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Equal(0, await _recorder.Orders.UpdateWhereAsync(Filters.Field("status").Eq("pending"), new { Paid = true }));
    }

    [Fact]
    public async Task UpdateWhereRefusesWhatCannotBeSent()
    {
        var pending = Filters.Field("status").Eq("pending");
        await Assert.ThrowsAsync<ArgumentNullException>(() => _recorder.Orders.UpdateWhereAsync((Filter)null!, new { Paid = true }));
        await Assert.ThrowsAsync<ArgumentNullException>(() => _recorder.Orders.UpdateWhereAsync(pending, null!));
        await Assert.ThrowsAsync<MappingException>(() => _recorder.Orders.UpdateWhereAsync(pending, "expired"));
        var cycle = new Dictionary<string, object?>();
        cycle["self"] = cycle;
        await Assert.ThrowsAsync<MappingException>(() => _recorder.Orders.UpdateWhereAsync(pending, cycle));
        await Assert.ThrowsAsync<MappingException>(() => _recorder.Orders.UpdateWhereAsync(pending, new { Big = 9007199254740993L }));
        await Assert.ThrowsAsync<NotSupportedException>(
            () => _recorder.TypedOrders.UpdateWhereAsync(order => order.Total < order.Discount, new { Paid = true }));
        Assert.Empty(_recorder.Channel.Requests);
    }

    [Fact]
    public async Task InsertSendsFailOnUpdateAndReadsTheSaveReply()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject { ["_id"] = "o-3", ["inserted"] = true });
        var inserted = await _recorder.Orders.InsertAsync(Document.Of("_id", "o-3", "status", "new"));
        Assert.Equal(("o-3", true), (inserted.Id, inserted.Inserted));
        Assert.Equal("SAVE", _recorder.Channel.Last["type"]!.GetValue<string>());
        Assert.True(_recorder.Channel.Last["failOnUpdate"]!.GetValue<bool>());
        Assert.Equal("""{"_id":"o-3","status":"new"}""", _recorder.Channel.Last["document"]!.ToJsonString());
        await _recorder.Orders.SaveAsync(Document.Of("_id", "o-3"));
        Assert.Null(_recorder.Channel.Last["failOnUpdate"]);
        _recorder.Channel.Replies = _ => new JsonObject
        {
            ["type"] = "SAVE",
            ["status"] = "ERROR",
            ["message"] = "A document with this _id already exists",
            ["errorCode"] = "409-18",
        };
        var refused = await Assert.ThrowsAsync<ConflictException>(() => _recorder.Orders.InsertAsync(Document.Of("_id", "o-3")));
        Assert.True(refused.HasCode(ErrorCode.DocumentAlreadyExists));
        Assert.False(ErrorCode.DocumentAlreadyExists.IsRetryable);
    }

    [Fact]
    public async Task BulkInsertSendsFailOnUpdateAndSurfacesTheConflict()
    {
        Reply("insertedIds", new JsonArray("a", "b"));
        var result = await _recorder.Orders.BulkInsertAsync([Document.Of("_id", "a"), Document.Of("_id", "b")]);
        Assert.Equal(["a", "b"], result.InsertedIds);
        Assert.Empty(result.UpdatedIds);
        Assert.True(_recorder.Channel.Last["failOnUpdate"]!.GetValue<bool>());
        await _recorder.Orders.BulkSaveAsync([Document.Of("_id", "a")]);
        Assert.Null(_recorder.Channel.Last["failOnUpdate"]);
        _recorder.Channel.Replies = _ => new JsonObject
        {
            ["type"] = "BULK_SAVE",
            ["status"] = "ERROR",
            ["message"] = "A document with this _id already exists: a",
            ["errorCode"] = "409-18",
        };
        var refused = await Assert.ThrowsAsync<ConflictException>(() => _recorder.Orders.BulkInsertAsync([Document.Of("_id", "a")]));
        Assert.Contains("already exists: a", refused.Message, StringComparison.Ordinal);
    }

    [Fact]
    public async Task AdminListsDecodeTheirRows()
    {
        Reply("users", new JsonArray(new JsonObject
        {
            ["_id"] = "bob",
            ["admin"] = true,
            ["globalPermissions"] = new JsonArray("CREATE_PROJECT"),
            ["projectPermissions"] = new JsonObject { ["shop"] = "READ" },
            ["ownedProjects"] = new JsonArray("shop"),
        }));
        var user = (await _recorder.Admin.Users().ListAsync()).Single();
        Assert.Equal("bob", user.Username);
        Assert.True(user.Admin);
        Assert.Equal(["CREATE_PROJECT"], user.GlobalPermissions);
        Assert.Equal("READ", user.ProjectPermissions.GetString("shop"));
        Assert.Equal(Document.Empty, user.CollectionPermissions);
        Assert.Equal(["shop"], user.OwnedProjects);
        Reply("transactions", new JsonArray(new JsonObject { ["transactionId"] = "d", ["coordinator"] = "n1", ["participants"] = new JsonArray("n2"), ["ageMs"] = 5 }));
        var transaction = (await _recorder.Admin.Transactions().ListAsync()).Single();
        Assert.Equal(("d", "n1", false, 5L), (transaction.TransactionId, transaction.Coordinator, transaction.CoordinatorReachable, transaction.AgeMs));
        Reply("runs", new JsonArray(new JsonObject { ["runId"] = "r", ["nodeId"] = "n1", ["kind"] = "RUN_SCRIPT", ["project"] = "shop", ["username"] = "bob" }));
        var run = (await _recorder.Admin.ScriptRuns().ListAsync()).Single();
        Assert.Equal(("r", "n1", "RUN_SCRIPT", "shop", "bob", 0L), (run.RunId, run.NodeId, run.Kind, run.Project, run.Username, run.AgeMs));
        Reply("runs", new JsonArray(new JsonObject { ["triggerRunId"] = "t", ["status"] = "DEAD_LETTERED", ["attempts"] = 3, ["lastError"] = "boom", ["triggerName"] = "audit", ["procedureName"] = "recalc" }));
        var triggerRun = (await _recorder.Admin.TriggerRuns().ListAsync()).Single();
        Assert.Equal(("t", "DEAD_LETTERED", 3L, "boom", "audit", "recalc"), (triggerRun.TriggerRunId, triggerRun.Status, triggerRun.Attempts, triggerRun.LastError, triggerRun.TriggerName, triggerRun.ProcedureName));
        Reply("resolved", true);
        Assert.True(await _recorder.Admin.TriggerRuns().ResolveAsync("t", TriggerRunDecision.Replay));
        Reply("cancelled", true);
        Assert.True(await _recorder.Admin.ScriptRuns().CancelAsync("r"));
    }

    [Fact]
    public async Task DescriptorsFillDefaultsForMissingFields()
    {
        Reply("triggers", new JsonArray(new JsonObject { ["name"] = "t", ["timing"] = "BEFORE", ["mode"] = "BATCH", ["enabled"] = false, ["collection"] = "orders" }));
        var trigger = (await _recorder.Shop.ListTriggersAsync()).Single();
        Assert.Equal(("BEFORE", "BATCH", false, "orders"), (trigger.Timing, trigger.Mode, trigger.Enabled, trigger.Collection));
        Assert.Equal(string.Empty, trigger.ProcedureName);
        Reply("schedules", new JsonArray(new JsonObject { ["name"] = "s", ["cron"] = "* * * * *", ["enabled"] = false }));
        var schedule = (await _recorder.Shop.Schedules().ListAsync(true)).Single();
        Assert.Equal(("* * * * *", false, null, null), (schedule.Cron, schedule.Enabled, schedule.IntervalMs, schedule.NextRunAt));
        Reply("procedures", new JsonArray(new JsonObject()));
        var procedure = (await _recorder.Shop.Procedures().ListAsync()).Single();
        Assert.Equal((string.Empty, 0L, true, null), (procedure.Name, procedure.Version, procedure.Enabled, procedure.Description));
        Reply("users", new JsonArray(new JsonObject { ["_id"] = "x", ["globalPermissions"] = new JsonArray(1, null) }));
        var user = (await _recorder.Admin.Users().ListAsync()).Single();
        Assert.False(user.Admin);
        Assert.Equal(["1", "null"], user.GlobalPermissions);
        Reply("transactions", new JsonArray(new JsonObject { ["coordinatorReachable"] = true }));
        Assert.True((await _recorder.Admin.Transactions().ListAsync()).Single().CoordinatorReachable);
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Empty(await _recorder.Admin.ScriptRuns().ListAsync());
        Assert.False(await _recorder.Admin.ScriptRuns().CancelAsync("r"));
        Assert.Equal(0, await _recorder.Shop.Procedures().SaveAsync(new Scripting.ProcedureDefinition("p", "s")));
        Assert.Equal(string.Empty, (await _recorder.Orders.Triggers().SaveAsync(new Scripting.TriggerDefinition("t", "p", [Scripting.TriggerEvent.Created]))).Definer);
        var result = await _recorder.Shop.Procedures().CallAsync("p");
        Assert.Null(result.Value);
        Assert.Empty(result.Logs);
    }

    [Fact]
    public async Task AnEmptyUserListIsAnEmptyList()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Error(request, "NOT_FOUND", "404-5");
        Assert.Empty(await _recorder.Admin.Users().ListAsync());
        _recorder.Channel.Replies = request => RecordingChannel.Error(request, "FORBIDDEN", "403-1");
        await Assert.ThrowsAsync<ForbiddenException>(() => _recorder.Admin.Users().ListAsync());
    }

    [Fact]
    public async Task ScriptingDescriptorsDecodeTheirRows()
    {
        Reply("procedures", new JsonArray(new JsonObject { ["name"] = "p", ["version"] = 2, ["enabled"] = false, ["source"] = "x" }));
        var procedure = (await _recorder.Shop.Procedures().ListAsync(true)).Single();
        Assert.Equal(("p", 2L, false, "x"), (procedure.Name, procedure.Version, procedure.Enabled, procedure.Source));
        Reply("triggers", new JsonArray(new JsonObject { ["name"] = "t", ["events"] = new JsonArray("CREATED"), ["procedureName"] = "p" }));
        var trigger = (await _recorder.Orders.Triggers().ListAsync()).Single();
        Assert.Equal(("t", "AFTER", "DOCUMENT", true), (trigger.Name, trigger.Timing, trigger.Mode, trigger.Enabled));
        Assert.Equal(["CREATED"], trigger.Events);
        Reply("schedules", new JsonArray(new JsonObject { ["name"] = "s", ["procedureName"] = "p", ["intervalMs"] = 60000, ["nextRunAt"] = 1_700_000_000_000 }));
        var schedule = (await _recorder.Shop.Schedules().ListAsync()).Single();
        Assert.Equal(60_000, schedule.IntervalMs);
        Assert.Equal(DateTimeOffset.FromUnixTimeMilliseconds(1_700_000_000_000), schedule.NextRunAt);
        Reply("version", 4);
        Assert.Equal(4, await _recorder.Shop.Procedures().SaveAsync(new Scripting.ProcedureDefinition("p", "s")));
        Assert.Equal(4, await _recorder.Shop.Schedules().SaveAsync(new Scripting.ScheduleDefinition("s", "p") { Cron = "* * * * *" }));
        Assert.Equal(4, (await _recorder.Orders.Triggers().SaveAsync(new Scripting.TriggerDefinition("t", "p", [Scripting.TriggerEvent.Created]))).Version);
    }

    [Fact]
    public async Task ScriptResultsDecodeTheirValue()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject
        {
            ["result"] = new JsonObject { ["at"] = "#geo(1,2)" },
            ["logs"] = new JsonArray("hello"),
            ["logsTruncated"] = true,
            ["runId"] = "r-1",
        });
        var result = await _recorder.Shop.RunScriptAsync("return 1;");
        Assert.Equal(new GeoPoint(1, 2), ((Document)result.Value!).GetGeoPoint("at"));
        Assert.Equal(["hello"], result.Logs);
        Assert.True(result.LogsTruncated);
        Assert.Equal("r-1", result.RunId);
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject
        {
            ["decision"] = "ACCEPT",
            ["document"] = new JsonObject { ["_id"] = "o" },
            ["logs"] = new JsonArray(),
        });
        var test = await _recorder.Orders.Triggers().TestAsync("t", Scripting.TriggerEvent.Updated, Document.Of("_id", "o"));
        Assert.Equal("ACCEPT", test.Decision);
        Assert.Equal("o", test.Document!.Id);
        Assert.Null(test.Reason);
        Assert.Empty(test.Stack);
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject
        {
            ["decision"] = "REJECT",
            ["document"] = null,
            ["reason"] = "total missing",
            ["logs"] = new JsonArray(),
            ["stack"] = new JsonArray("default (main:2:33)", "main"),
        });
        var rejected = await _recorder.Orders.Triggers().TestAsync("t", Scripting.TriggerEvent.Created, Document.Of("_id", "o"));
        Assert.Equal(("REJECT", "total missing"), (rejected.Decision, rejected.Reason));
        Assert.Null(rejected.Document);
        Assert.Equal(["default (main:2:33)", "main"], rejected.Stack);
    }

    [Fact]
    public async Task DataCallsDecodeTheirReplies()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject
        {
            ["_id"] = "o-1",
            ["inserted"] = true,
            ["updatedIds"] = new JsonArray("a"),
            ["document"] = new JsonObject { ["_id"] = "o-1", ["total"] = 1 },
            ["rebuiltFields"] = new JsonArray("email"),
            ["primaryKeyEntryCount"] = 9,
            ["warnings"] = new JsonArray("w"),
            ["schema"] = new JsonObject { ["type"] = "object" },
            ["collections"] = new JsonArray("orders"),
            ["stats"] = new JsonObject { ["documents"] = 3 },
        });
        Assert.Equal(new SaveResult("o-1", true), await _recorder.Orders.SaveAsync(Document.Empty));
        Assert.Equal(["a"], (await _recorder.Orders.BulkSaveAsync([Document.Empty])).UpdatedIds);
        Assert.Equal(1, (await _recorder.TypedOrders.FindByIdAsync("o-1"))!.Total);
        Assert.Equal(9, (await _recorder.Orders.Indexes().ReindexPrimaryKeyAsync()).PrimaryKeyEntryCount);
        Assert.Equal(["email"], (await _recorder.Orders.Indexes().ReindexAsync("email")).RebuiltFields);
        Assert.Equal(["w"], await _recorder.Orders.Schema().SaveAsync(Document.Of("type", "object")));
        Assert.Equal("object", (await _recorder.Orders.Schema().GetAsync())!.GetString("type"));
        Assert.Equal(["orders"], await _recorder.Shop.ListCollectionsAsync());
        Assert.Equal(3, (await _recorder.Shop.StatsAsync()).GetDouble("documents"));
        Assert.Equal("shop", _recorder.Orders.ProjectName);
        Assert.Equal("orders", _recorder.Orders.Name);
        Assert.Equal("shop", _recorder.Shop.Name);
        _recorder.Channel.Replies = request => RecordingChannel.Error(request, "NOT_FOUND", "404-2");
        Assert.Null(await _recorder.Orders.FindByIdAsync("missing", dirtyRead: true));
        _recorder.Channel.Replies = request => RecordingChannel.Error(request, "NOT_FOUND", "404-8");
        Assert.Null(await _recorder.Orders.Schema().GetAsync());
        await Assert.ThrowsAsync<ArgumentException>(() => _recorder.Orders.SaveAsync(Document.Of("_id", "bad id")));
        await Assert.ThrowsAsync<ArgumentException>(() => _recorder.Orders.Indexes().CreateAsync([]));
        await Assert.ThrowsAsync<ArgumentNullException>(() => _recorder.Orders.Indexes().CreateTextAsync(null!));
        await Assert.ThrowsAsync<ArgumentNullException>(() => _recorder.Orders.Indexes().DropTextAsync(null!));
    }

    [Fact]
    public async Task SchedulesAndTriggersCheckTheirDefinitions()
    {
        await Assert.ThrowsAsync<ArgumentException>(() => _recorder.Shop.Schedules().SaveAsync(new Scripting.ScheduleDefinition("s", "p")));
        await Assert.ThrowsAsync<ArgumentException>(() => _recorder.Shop.Schedules().SaveAsync(
            new Scripting.ScheduleDefinition("s", "p") { Cron = "*", Interval = TimeSpan.FromSeconds(1) }));
        await Assert.ThrowsAsync<ArgumentException>(() => _recorder.Orders.Triggers().SaveAsync(new Scripting.TriggerDefinition("t", "p", [])));
    }

    [Fact]
    public async Task EntrypointsDecodeSavesAndLists()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject { ["version"] = 2, ["procedureVersion"] = 5 });
        var entrypoints = _recorder.Shop.Entrypoints();
        var saved = await entrypoints.SaveAsync(new Scripting.EntrypointDefinition("ping", Scripting.EntrypointMethod.Options, "/ping") { ProcedureName = "noop" });
        Assert.Equal(new Scripting.EntrypointSaved(2, 5), saved);
        Assert.Equal("OPTIONS", _recorder.Channel.Last["method"]!.GetValue<string>());
        Assert.Null(_recorder.Channel.Last["procedure"]);
        Reply("entrypoints", new JsonArray(new JsonObject
        {
            ["name"] = "ping",
            ["method"] = "GET",
            ["path"] = "/ping",
            ["url"] = "/shop/ping",
            ["procedureName"] = "noop",
            ["timeoutMs"] = 5000,
            ["enabled"] = false,
            ["version"] = 3,
            ["definer"] = "alice",
            ["description"] = "d",
            ["disabledReason"] = "definer deleted",
        }));
        var entrypoint = (await entrypoints.ListAsync()).Single();
        Assert.Equal(("ping", "GET", "/ping", "/shop/ping", "noop"), (entrypoint.Name, entrypoint.Method, entrypoint.Path, entrypoint.Url, entrypoint.ProcedureName));
        Assert.Equal((5000L, false, 3L), (entrypoint.TimeoutMs, entrypoint.Enabled, entrypoint.Version));
        Assert.Equal(("alice", "d", "definer deleted"), (entrypoint.Definer, entrypoint.Description, entrypoint.DisabledReason));
        Assert.Equal("noop", entrypoint.Raw.GetString("procedureName"));
    }

    [Fact]
    public async Task EntrypointDescriptorFillsDefaultsForMissingFields()
    {
        Reply("entrypoints", new JsonArray(new JsonObject()));
        var entrypoint = (await _recorder.Shop.Entrypoints().ListAsync()).Single();
        Assert.Equal((string.Empty, string.Empty, string.Empty, string.Empty, string.Empty), (entrypoint.Name, entrypoint.Method, entrypoint.Path, entrypoint.Url, entrypoint.ProcedureName));
        Assert.Equal((0L, true, 0L), (entrypoint.TimeoutMs, entrypoint.Enabled, entrypoint.Version));
        Assert.Equal(((string?)null, (string?)null, (string?)null), (entrypoint.Definer, entrypoint.Description, entrypoint.DisabledReason));
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Empty(await _recorder.Shop.Entrypoints().ListAsync());
        var saved = await _recorder.Shop.Entrypoints().SaveAsync(new Scripting.EntrypointDefinition("p", Scripting.EntrypointMethod.Get, "/p")
        {
            Procedure = new Scripting.ProcedureDefinition("p", "return 1;"),
        });
        Assert.Equal(new Scripting.EntrypointSaved(0, 0), saved);
        Assert.Equal("""{"name":"p","source":"return 1;"}""", _recorder.Channel.Last["procedure"]!.ToJsonString());
        Assert.Null(_recorder.Channel.Last["procedureName"]);
    }

    [Fact]
    public async Task EntrypointsCheckTheirDefinitions()
    {
        var entrypoints = _recorder.Shop.Entrypoints();
        var neither = await Assert.ThrowsAsync<ArgumentException>(() => entrypoints.SaveAsync(
            new Scripting.EntrypointDefinition("e", Scripting.EntrypointMethod.Get, "/e")));
        Assert.Equal("entrypoint", neither.ParamName);
        await Assert.ThrowsAsync<ArgumentException>(() => entrypoints.SaveAsync(new Scripting.EntrypointDefinition("e", Scripting.EntrypointMethod.Get, "/e")
        {
            ProcedureName = "p",
            Procedure = new Scripting.ProcedureDefinition("p", "return 1;"),
        }));
        Assert.Empty(_recorder.Channel.Requests);
        await entrypoints.SaveAsync(new Scripting.EntrypointDefinition("e", Scripting.EntrypointMethod.Get, "/e")
        {
            Procedure = new Scripting.ProcedureDefinition("p", "return 1;") { IfVersion = 0 },
        });
        Assert.Equal("""{"name":"p","source":"return 1;","ifVersion":0}""", _recorder.Channel.Last["procedure"]!.ToJsonString());
        Assert.Null(_recorder.Channel.Last["ifVersion"]);
    }

    [Fact]
    public async Task MiddlewaresDecodeSavesAndLists()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject { ["version"] = 4, ["procedureVersion"] = 7 });
        var middlewares = _recorder.Shop.Middlewares();
        var saved = await middlewares.SaveAsync(new Scripting.MiddlewareDefinition("audit", Scripting.MiddlewarePhase.Egress)
        {
            ProcedureName = "audit",
            Match = new Scripting.MiddlewareMatch { Entrypoints = ["getOrder"] },
        });
        Assert.Equal(new Scripting.MiddlewareSaved(4, 7), saved);
        Assert.Equal("EGRESS", _recorder.Channel.Last["phase"]!.GetValue<string>());
        Assert.Equal("""{"entrypoints":["getOrder"]}""", _recorder.Channel.Last["match"]!.ToJsonString());
        Assert.Null(_recorder.Channel.Last["order"]);
        Assert.Null(_recorder.Channel.Last["procedure"]);
        Reply("middlewares", new JsonArray(new JsonObject
        {
            ["name"] = "auth",
            ["phase"] = "INGRESS",
            ["order"] = 10,
            ["match"] = new JsonObject { ["pathPrefix"] = "/orders" },
            ["procedureName"] = "checkToken",
            ["timeoutMs"] = 2000,
            ["enabled"] = false,
            ["version"] = 3,
            ["definer"] = "alice",
            ["description"] = "d",
            ["disabledReason"] = "definer deleted",
        }));
        var middleware = (await middlewares.ListAsync()).Single();
        Assert.Equal(("auth", "INGRESS", 10, "checkToken"), (middleware.Name, middleware.Phase, middleware.Order, middleware.ProcedureName));
        Assert.Equal("/orders", middleware.Match!.PathPrefix);
        Assert.Equal((2000L, false, 3L), (middleware.TimeoutMs, middleware.Enabled, middleware.Version));
        Assert.Equal(("alice", "d", "definer deleted"), (middleware.Definer, middleware.Description, middleware.DisabledReason));
        Assert.Equal("checkToken", middleware.Raw.GetString("procedureName"));
    }

    [Fact]
    public async Task MiddlewareDescriptorFillsDefaultsForMissingFields()
    {
        Reply("middlewares", new JsonArray(new JsonObject()));
        var middleware = (await _recorder.Shop.Middlewares().ListAsync()).Single();
        Assert.Equal((string.Empty, string.Empty, 0, string.Empty), (middleware.Name, middleware.Phase, middleware.Order, middleware.ProcedureName));
        Assert.Equal((0L, true, 0L), (middleware.TimeoutMs, middleware.Enabled, middleware.Version));
        Assert.Null(middleware.Match);
        Assert.Equal(((string?)null, (string?)null, (string?)null), (middleware.Definer, middleware.Description, middleware.DisabledReason));
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Empty(await _recorder.Shop.Middlewares().ListAsync());
        var saved = await _recorder.Shop.Middlewares().SaveAsync(new Scripting.MiddlewareDefinition("m", Scripting.MiddlewarePhase.Ingress)
        {
            Procedure = new Scripting.ProcedureDefinition("m", "return 1;"),
            Match = new Scripting.MiddlewareMatch { Exclude = [new Scripting.MiddlewareCriteria { Methods = [Scripting.EntrypointMethod.Get], PathPrefix = "/public" }] },
        });
        Assert.Equal(new Scripting.MiddlewareSaved(0, 0), saved);
        Assert.Equal("""{"name":"m","source":"return 1;"}""", _recorder.Channel.Last["procedure"]!.ToJsonString());
        Assert.Equal("""{"exclude":[{"methods":["GET"],"pathPrefix":"/public"}]}""", _recorder.Channel.Last["match"]!.ToJsonString());
        Assert.Null(_recorder.Channel.Last["procedureName"]);
    }

    [Fact]
    public async Task MiddlewaresCheckTheirDefinitions()
    {
        var middlewares = _recorder.Shop.Middlewares();
        var neither = await Assert.ThrowsAsync<ArgumentException>(() => middlewares.SaveAsync(
            new Scripting.MiddlewareDefinition("m", Scripting.MiddlewarePhase.Ingress)));
        Assert.Equal("middleware", neither.ParamName);
        Assert.Contains("a middleware", neither.Message, StringComparison.Ordinal);
        await Assert.ThrowsAsync<ArgumentException>(() => middlewares.SaveAsync(new Scripting.MiddlewareDefinition("m", Scripting.MiddlewarePhase.Ingress)
        {
            ProcedureName = "p",
            Procedure = new Scripting.ProcedureDefinition("p", "return 1;"),
        }));
        Assert.Empty(_recorder.Channel.Requests);
        await middlewares.SaveAsync(new Scripting.MiddlewareDefinition("m", Scripting.MiddlewarePhase.Egress)
        {
            Procedure = new Scripting.ProcedureDefinition("p", "return 1;") { IfVersion = 0 },
        });
        Assert.Equal("""{"name":"p","source":"return 1;","ifVersion":0}""", _recorder.Channel.Last["procedure"]!.ToJsonString());
        Assert.Null(_recorder.Channel.Last["ifVersion"]);
    }

    [Fact]
    public void EveryExceptionHasTheStandardConstructors()
    {
        foreach (var type in typeof(MppException).Assembly.GetExportedTypes().Where(typeof(MppException).IsAssignableFrom))
        {
            var empty = (MppException)Activator.CreateInstance(type)!;
            var message = (MppException)Activator.CreateInstance(type, "m")!;
            var inner = (MppException)Activator.CreateInstance(type, "m", new InvalidOperationException())!;
            var full = (MppException)Activator.CreateInstance(type, "m", "400-1", Protocol.Status.Error, "SAVE", null)!;
            Assert.Null(empty.RawCode);
            Assert.Equal("m", message.Message);
            Assert.IsType<InvalidOperationException>(inner.InnerException);
            Assert.Equal(ErrorCode.ValidationError, full.Code);
            Assert.True(full.HasCode(ErrorCode.ValidationError));
            Assert.Equal("SAVE", full.Operation);
        }
        Assert.Equal("VALIDATION_ERROR (400-1)", ErrorCode.ValidationError.ToString());
        Assert.Null(ErrorCode.Of("999-9"));
        Assert.Equal(Protocol.Operation.Save, Protocol.Operation.Of("SAVE"));
        Assert.Null(Protocol.Operation.Of(null));
        Assert.Equal("SAVE", Protocol.Operation.Save.ToString());
    }

    [Fact]
    public async Task UnknownStatusesAndCodesStillRaise()
    {
        _recorder.Channel.Replies = _ => new JsonObject { ["type"] = "SAVE", ["status"] = "WEIRD" };
        var error = await Assert.ThrowsAsync<MppException>(() => _recorder.Orders.SaveAsync(Document.Empty));
        Assert.Equal("request failed", error.Message);
        _recorder.Channel.Replies = _ => new JsonObject { ["type"] = "SAVE", ["status"] = "FORBIDDEN" };
        await Assert.ThrowsAsync<ForbiddenException>(() => _recorder.Orders.SaveAsync(Document.Empty));
        _recorder.Channel.Replies = _ => new JsonObject { ["type"] = "SAVE", ["status"] = "UNAUTHENTICATED", ["errorCode"] = "999-1" };
        await Assert.ThrowsAsync<AuthenticationException>(() => _recorder.Orders.SaveAsync(Document.Empty));
        _recorder.Channel.Replies = _ => new JsonObject { ["type"] = "SAVE", ["status"] = "NOT_FOUND", ["message"] = new JsonObject() };
        await Assert.ThrowsAsync<NotFoundException>(() => _recorder.Orders.SaveAsync(Document.Empty));
        _recorder.Channel.Replies = _ => new JsonObject { ["type"] = "SAVE", ["status"] = "ERROR", ["errorCode"] = "400-2" };
        Assert.Contains("Document size", (await Assert.ThrowsAsync<MppException>(() => _recorder.Orders.SaveAsync(Document.Empty))).Message, StringComparison.Ordinal);
    }
}
