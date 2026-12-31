using System;
using System.Collections.Concurrent;
using System.Linq;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Mpp.Client.Debugging;
using Mpp.Client.Errors;
using Mpp.Client.Tests.Fixtures;
using Mpp.Client.Tests.Support;
using Mpp.Client.Tests.Unit.Internal;
using Xunit;

namespace Mpp.Client.Tests.Unit;

public sealed class DebugSessionTests : IAsyncLifetime
{
    private const string SessionId = "s-1";

    private readonly ConcurrentQueue<string> _events = new();
    private FakeServer _server = null!;
    private FakeSession? _debugConnection;
    private Action<JsonObject, FakeSession>? _onAttach;

    public ValueTask InitializeAsync()
    {
        _server = FakeServer.Start((request, session) =>
        {
            switch (request["type"]!.GetValue<string>())
            {
                case "DEBUG_ATTACH":
                    _debugConnection = session;
                    (_onAttach ?? ((r, s) => s.Send(AttachReply(r))))(request, session);
                    return;
                case "DEBUG_CONFIGURE":
                case "DEBUG_SET_BREAKPOINTS":
                    session.Send(RecordingChannel.Ok(request, new JsonObject { ["nodeIds"] = new JsonArray("a", "b") }));
                    return;
                default:
                    session.Send(RecordingChannel.Ok(request));
                    return;
            }
        });
        return ValueTask.CompletedTask;
    }

    public ValueTask DisposeAsync() => _server.DisposeAsync();

    private static JsonObject AttachReply(JsonObject request) =>
        RecordingChannel.Ok(request, new JsonObject { ["sessionId"] = SessionId, ["nodeIds"] = new JsonArray("local") });

    private static JsonObject Event(string name, string runId = "r-1") => new()
    {
        ["type"] = "DEBUG_ATTACH",
        ["status"] = "OK",
        ["message"] = "Debug event",
        ["errorCode"] = null,
        ["sessionId"] = SessionId,
        ["isEvent"] = true,
        ["event"] = name,
        ["runId"] = runId,
    };

    private static JsonObject SessionEnded() => new()
    {
        ["type"] = "DEBUG_ATTACH",
        ["status"] = "NOT_FOUND",
        ["message"] = "The debug session ended",
        ["errorCode"] = "410-2",
        ["sessionId"] = SessionId,
    };

    private Task<MppClient> Connect() => MppClient.ConnectAsync(_server.Settings(settings => settings with { PoolSize = 1 }));

    private DebugOptions Recording(Func<DebugEvent, ValueTask>? onEvent = null) => new()
    {
        OnEvent = onEvent ?? (debugEvent =>
        {
            _events.Enqueue($"{debugEvent.Event}:{debugEvent.RunId}");
            return ValueTask.CompletedTask;
        }),
        OnEnded = reason =>
        {
            _events.Enqueue($"ended:{reason.GetType().Name}:{reason.RawCode}");
            return ValueTask.CompletedTask;
        },
        OnError = error =>
        {
            _events.Enqueue($"error:{error.Message}");
            return ValueTask.CompletedTask;
        },
    };

    [Fact]
    public async Task AttachUsesADedicatedConnectionAndDeliversEventsInOrder()
    {
        await using var client = await Connect();
        await using var session = await client.Project("shop").DebugAsync(Recording() with
        {
            Kinds = [DebugRunKind.CallProcedure, DebugRunKind.BeforeTrigger],
            PauseOnThrow = true,
        });
        var attach = await _server.NextRequestAsync("DEBUG_ATTACH");
        Assert.Equal("""["CALL_PROCEDURE","BEFORE_TRIGGER"]""", attach["kinds"]!.ToJsonString());
        Assert.True(attach["pauseOnThrow"]!.GetValue<bool>());
        Assert.Equal((SessionId, true), (session.Id, session.IsActive));
        Assert.Equal(["local"], session.NodeIds);
        Assert.Equal(2, _server.Sessions.Count);
        _debugConnection!.Send(Event("stopped"));
        _debugConnection.Send(Event("continued"));
        await WireConnectionTests.Eventually(() => _events.Count == 2);
        Assert.Equal(["stopped:r-1", "continued:r-1"], _events);
    }

    [Fact]
    public async Task AnEventPushedRightAfterTheAttachReplyIsDelivered()
    {
        _onAttach = (request, session) =>
        {
            session.Send(AttachReply(request));
            session.Send(Event("output", "early"));
        };
        await using var client = await Connect();
        await using var session = await client.Project("shop").DebugAsync(Recording());
        await WireConnectionTests.Eventually(() => _events.Contains("output:early"));
    }

    [Fact]
    public async Task TheServerEndingTheSessionCallsOnEndedOnceAndClosesItsConnection()
    {
        await using var client = await Connect();
        var session = await client.Project("shop").DebugAsync(Recording());
        _debugConnection!.Send(SessionEnded());
        await WireConnectionTests.Eventually(() => _events.Contains("ended:DebugSessionEndedException:410-2"));
        await _server.NextRequestAsync("CLOSE_CONNECTION");
        Assert.False(session.IsActive);
        await session.DetachAsync();
        Assert.Equal(0, _server.Count("DEBUG_DETACH"));
        Assert.Single(_events);
    }

    [Fact]
    public async Task ALostConnectionEndsTheSession()
    {
        await using var client = await Connect();
        await using var session = await client.Project("shop").DebugAsync(Recording());
        _debugConnection!.Close();
        await WireConnectionTests.Eventually(() => _events.Contains("ended:ConnectionLostException:"));
        Assert.False(session.IsActive);
    }

    [Fact]
    public async Task DetachingSendsDetachClosesTheConnectionAndReportsNoEnd()
    {
        await using var client = await Connect();
        var session = await client.Project("shop").DebugAsync(Recording());
        await session.DetachAsync();
        await session.DisposeAsync();
        Assert.Equal(SessionId, (await _server.NextRequestAsync("DEBUG_DETACH"))["sessionId"]!.GetValue<string>());
        await _server.NextRequestAsync("CLOSE_CONNECTION");
        Assert.Equal(1, _server.Count("DEBUG_DETACH"));
        Assert.False(session.IsActive);
        await Task.Delay(50);
        Assert.Empty(_events);
    }

    [Fact]
    public async Task AThrowingCallbackIsReportedToOnErrorAndTheSessionGoesOn()
    {
        await using var client = await Connect();
        await using var session = await client.Project("shop").DebugAsync(Recording(debugEvent =>
            debugEvent.RunId == "bad"
                ? throw new InvalidOperationException("handler bug")
                : ValueTask.CompletedTask));
        _debugConnection!.Send(Event("stopped", "bad"));
        _debugConnection.Send(Event("stopped", "good"));
        await WireConnectionTests.Eventually(() => _events.Contains("error:handler bug"));
        Assert.True(session.IsActive);
    }

    [Fact]
    public async Task AThrowingOnErrorDoesNotStopLaterEvents()
    {
        await using var client = await Connect();
        await using var session = await client.Project("shop").DebugAsync(Recording(debugEvent =>
        {
            _events.Enqueue(debugEvent.RunId!);
            return debugEvent.RunId == "bad" ? throw new InvalidOperationException("handler bug") : ValueTask.CompletedTask;
        }) with
        {
            OnError = _ => throw new InvalidOperationException("error handler bug"),
        });
        _debugConnection!.Send(Event("stopped", "bad"));
        _debugConnection.Send(Event("stopped", "good"));
        await WireConnectionTests.Eventually(() => _events.Contains("good"));
    }

    [Fact]
    public async Task AVariablesOptionsSendsOnlyWhatItSets()
    {
        var recorder = new Recorder();
        await WireFixtureDebugCases.Session(recorder).VariablesAsync("r-1", 7, new VariablesOptions { Count = 5 });
        Assert.Equal(5, recorder.Channel.Last["count"]!.GetValue<int>());
        Assert.Null(recorder.Channel.Last["filter"]);
        Assert.Null(recorder.Channel.Last["start"]);
        await WireFixtureDebugCases.Session(recorder).VariablesAsync("r-1", 7, new VariablesOptions { Filter = VariablesFilter.Named });
        Assert.Equal("named", recorder.Channel.Last["filter"]!.GetValue<string>());
    }

    [Fact]
    public async Task ARefusedAttachThrowsTheTypedErrorAndClosesItsConnection()
    {
        _onAttach = (request, session) => session.Send(RecordingChannel.Error(request, "FORBIDDEN", "403-7"));
        await using var client = await Connect();
        var refused = await Assert.ThrowsAsync<ForbiddenException>(() => client.Project("shop").DebugAsync());
        Assert.True(refused.HasCode(ErrorCode.DebuggingDisabled));
        await _server.NextRequestAsync("CLOSE_CONNECTION");
        _onAttach = (request, session) => session.Send(RecordingChannel.Error(request, "ERROR", "503-23"));
        var full = await Assert.ThrowsAsync<UnavailableException>(() => client.Project("shop").DebugAsync());
        Assert.True(full.Code!.IsRetryable);
    }

    [Fact]
    public async Task ARetryableRefusalIsRetriedOnAFreshConnection()
    {
        var refusals = 0;
        _onAttach = (request, session) => session.Send(Interlocked.Increment(ref refusals) == 1
            ? RecordingChannel.Error(request, "ERROR", "503-23")
            : AttachReply(request));
        await using var client = await MppClient.ConnectAsync(_server.Settings(settings => settings with
        {
            PoolSize = 1,
            RetryPolicy = new RetryPolicy(2, TimeSpan.FromMilliseconds(1), TimeSpan.FromMilliseconds(1)),
        }));
        await using var session = await client.Project("shop").DebugAsync();
        Assert.Equal(SessionId, session.Id);
        Assert.Equal(2, _server.Count("DEBUG_ATTACH"));
    }

    [Fact]
    public async Task ConfigureAndBreakpointRepliesUpdateTheNodes()
    {
        await using var client = await Connect();
        await using var session = await client.Project("shop").DebugAsync();
        Assert.Equal(["a", "b"], await session.ConfigureAsync(pauseOnThrow: false));
        Assert.Equal(["a", "b"], session.NodeIds);
        var placed = await session.SetBreakpointsAsync("getOrder", [new Breakpoint(3)]);
        Assert.Equal(["a", "b"], placed.NodeIds);
        var scripted = await session.SetScriptBreakpointsAsync("return 1;", [new Breakpoint(1)]);
        Assert.Equal(["a", "b"], scripted.NodeIds);
        var configure = await _server.NextRequestAsync("DEBUG_CONFIGURE");
        Assert.Null(configure["kinds"]);
    }

    [Fact]
    public async Task DisposingTheClientClosesItsDebugConnections()
    {
        var client = await Connect();
        var session = await client.Project("shop").DebugAsync(Recording());
        await client.DisposeAsync();
        await WireConnectionTests.Eventually(() => _server.Count("CLOSE_CONNECTION") == 2);
        await WireConnectionTests.Eventually(() => !session.IsActive);
    }

    [Fact]
    public async Task OutsideAClientThereIsNoDebugger()
    {
        var recorder = new Recorder();
        await Assert.ThrowsAsync<InvalidOperationException>(() => recorder.Shop.DebugAsync());
    }

    [Fact]
    public async Task ASessionWithoutCallbacksIgnoresEventsAndItsEnd()
    {
        var closed = 0;
        var recorder = new Recorder();
        var session = new DebugSession(recorder.Channel, SessionId, [], new DebugOptions(), () =>
        {
            Interlocked.Increment(ref closed);
            return Task.CompletedTask;
        });
        await session.DeliverAsync(Event("stopped"));
        await session.DeliverAsync(SessionEnded());
        Assert.False(session.IsActive);
        Assert.Equal(1, closed);
        await session.DeliverAsync(Event("stopped"));
        await session.LostAsync(new ConnectionLostException("gone"));
        Assert.Empty(recorder.Channel.Requests);
    }

    [Fact]
    public async Task AThrowingCallbackWithoutOnErrorIsSwallowed()
    {
        var recorder = new Recorder();
        var session = WireFixtureDebugCases.Session(recorder, new DebugOptions
        {
            OnEvent = _ => throw new InvalidOperationException("ignored"),
            OnEnded = _ => throw new InvalidOperationException("ignored"),
        });
        await session.DeliverAsync(Event("stopped"));
        await session.LostAsync(new ConnectionLostException("gone"));
        Assert.False(session.IsActive);
    }

    [Fact]
    public async Task DisposingIgnoresARefusedDetachButStillCloses()
    {
        var closed = 0;
        var recorder = new Recorder
        {
            Channel = { Replies = request => RecordingChannel.Error(request, "NOT_FOUND", "404-15") },
        };
        var session = new DebugSession(recorder.Channel, SessionId, [], new DebugOptions(), () =>
        {
            Interlocked.Increment(ref closed);
            return Task.CompletedTask;
        });
        await session.DisposeAsync();
        Assert.Equal(1, closed);
        Assert.Equal("DEBUG_DETACH", recorder.Channel.Last["type"]!.GetValue<string>());
        await Assert.ThrowsAsync<ArgumentNullException>(() => session.ControlAsync(null!, DebugAction.Continue));
        await Assert.ThrowsAsync<ArgumentNullException>(() => session.SetBreakpointsAsync("p", null!));
        await Assert.ThrowsAsync<ArgumentNullException>(() => session.SetScriptBreakpointsAsync(null!, []));
        await Assert.ThrowsAsync<ArgumentNullException>(() => session.SetScriptBreakpointsAsync("return 1;", null!));
        Assert.Equal(["DEBUG_DETACH"], recorder.Channel.Requests.Select(request => request["type"]!.GetValue<string>()));
    }
}
