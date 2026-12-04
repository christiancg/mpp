using System.Text.Json.Nodes;
using Mpp.Client.Internal;
using Xunit;

namespace Mpp.Client.Tests.Unit.Internal;

public sealed class FrameRouterTests
{
    [Fact]
    public void AListenUpdateIsAPush() =>
        Assert.Equal(Route.Push, FrameRouter.Of(new JsonObject { ["type"] = "LISTEN", ["isUpdate"] = true }, false));

    [Fact]
    public void AListenRegistrationReplyIsAResponse() =>
        Assert.Equal(Route.Response, FrameRouter.Of(new JsonObject { ["type"] = "LISTEN", ["listenId"] = "x" }, false));

    [Fact]
    public void AListenEndIsAPush()
    {
        var frame = new JsonObject { ["type"] = "LISTEN", ["errorCode"] = "410-1" };
        Assert.Equal(Route.Push, FrameRouter.Of(frame, false));
        Assert.True(FrameRouter.IsListenEnd(frame));
    }

    [Fact]
    public void AnUnaskedCloseIsAServerClose() =>
        Assert.Equal(Route.ServerClose, FrameRouter.Of(new JsonObject { ["type"] = "CLOSE_CONNECTION" }, false));

    [Fact]
    public void AnAskedCloseIsAResponse() =>
        Assert.Equal(Route.Response, FrameRouter.Of(new JsonObject { ["type"] = "CLOSE_CONNECTION" }, true));

    [Fact]
    public void EverythingElseIsAResponse() =>
        Assert.Equal(Route.Response, FrameRouter.Of(new JsonObject { ["type"] = "SAVE", ["isUpdate"] = true }, false));

    [Fact]
    public void ADebugEventIsAPush() =>
        Assert.Equal(Route.Push, FrameRouter.Of(new JsonObject { ["type"] = "DEBUG_ATTACH", ["isEvent"] = true }, false));

    [Fact]
    public void ADebugSessionEndIsAPush()
    {
        var frame = new JsonObject { ["type"] = "DEBUG_ATTACH", ["status"] = "NOT_FOUND", ["errorCode"] = "410-2" };
        Assert.Equal(Route.Push, FrameRouter.Of(frame, false));
        Assert.True(FrameRouter.IsDebugSessionEnd(frame));
        Assert.False(FrameRouter.IsListenEnd(frame));
    }

    [Fact]
    public void TheDebugAttachReplyIsAResponse()
    {
        Assert.Equal(Route.Response, FrameRouter.Of(new JsonObject { ["type"] = "DEBUG_ATTACH", ["sessionId"] = "s" }, false));
        Assert.Equal(Route.Response, FrameRouter.Of(new JsonObject { ["type"] = "DEBUG_ATTACH", ["isEvent"] = false }, false));
        Assert.Equal(Route.Response, FrameRouter.Of(new JsonObject { ["type"] = "DEBUG_ATTACH", ["errorCode"] = "403-7" }, false));
    }

    [Fact]
    public void AnEventFlagOnAnotherTypeIsAResponse() =>
        Assert.Equal(Route.Response, FrameRouter.Of(new JsonObject { ["type"] = "DEBUG_CONTROL", ["isEvent"] = true }, false));
}
