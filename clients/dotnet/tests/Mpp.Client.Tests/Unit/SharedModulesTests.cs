using System;
using System.Linq;
using System.Text.Json.Nodes;
using System.Threading.Tasks;
using Mpp.Client.Protocol;
using Mpp.Client.Scripting;
using Mpp.Client.Tests.Support;
using Xunit;

namespace Mpp.Client.Tests.Unit;

public sealed class SharedModulesTests
{
    private readonly Recorder _recorder = new();

    private SharedModules Modules => _recorder.SharedModules;

    [Fact]
    public async Task SavingSendsOnlyTheFieldsSetAndReadsTheVersion()
    {
        ReplyWith("ok.save_shared_module");
        var saved = await Modules.SaveAsync(new SharedModuleDefinition("pg", "export const one = 1;") { Projects = ["shop"] });
        Assert.Equal(new SharedModuleSaved(1), saved);
        Assert.Equal(Operation.SaveSharedModule, _recorder.Channel.Operations[^1]);
        Assert.Equal(
            """{"type":"SAVE_SHARED_MODULE","name":"pg","script":"export const one = 1;","projects":["shop"]}""",
            _recorder.Channel.Last.ToJsonString());
        await Modules.SaveAsync(new SharedModuleDefinition("pg", "export const one = 1;") { AllProjects = true, Projects = [], Enabled = false });
        var everywhere = _recorder.Channel.Last;
        Assert.True(everywhere["allProjects"]!.GetValue<bool>());
        Assert.False(everywhere["enabled"]!.GetValue<bool>());
        Assert.Null(everywhere["projects"]);
        Assert.Null(everywhere["description"]);
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Equal(new SharedModuleSaved(0), await Modules.SaveAsync(new SharedModuleDefinition("pg", "x") { AllProjects = true }));
        await Assert.ThrowsAsync<ArgumentNullException>(() => Modules.SaveAsync(null!));
    }

    [Fact]
    public async Task SavingNeedsExactlyOneOfAllProjectsAndProjects()
    {
        var sent = _recorder.Channel.Requests.Count;
        SharedModuleDefinition[] refused =
        [
            new("pg", "x"),
            new("pg", "x") { Projects = [] },
            new("pg", "x") { AllProjects = false },
            new("pg", "x") { AllProjects = true, Projects = ["shop"] },
        ];
        foreach (var definition in refused)
        {
            var error = await Assert.ThrowsAsync<ArgumentException>(() => Modules.SaveAsync(definition));
            Assert.Equal("module", error.ParamName);
        }
        Assert.Equal(sent, _recorder.Channel.Requests.Count);
        await Modules.SaveAsync(new SharedModuleDefinition("pg", "x") { AllProjects = false, Projects = ["shop"] });
        Assert.Equal("""["shop"]""", _recorder.Channel.Last["projects"]!.ToJsonString());
    }

    [Fact]
    public async Task DeletingSendsTheName()
    {
        await Modules.DeleteAsync("pg");
        Assert.Equal(Operation.DeleteSharedModule, _recorder.Channel.Operations[^1]);
        Assert.Equal("""{"type":"DELETE_SHARED_MODULE","name":"pg"}""", _recorder.Channel.Last.ToJsonString());
    }

    [Fact]
    public async Task ListingSendsTheProjectAndSourceOnlyWhenAsked()
    {
        await Modules.ListAsync();
        Assert.Equal(Operation.ListSharedModules, _recorder.Channel.Operations[^1]);
        Assert.Equal("""{"type":"LIST_SHARED_MODULES"}""", _recorder.Channel.Last.ToJsonString());
        await Modules.ListAsync("shop");
        Assert.Equal("""{"type":"LIST_SHARED_MODULES","projectName":"shop"}""", _recorder.Channel.Last.ToJsonString());
        await Modules.ListAsync(includeSource: true);
        Assert.Equal("""{"type":"LIST_SHARED_MODULES","includeSource":true}""", _recorder.Channel.Last.ToJsonString());
        var sent = _recorder.Channel.Requests.Count;
        await Assert.ThrowsAsync<ArgumentException>(() => Modules.ListAsync("x"));
        Assert.Equal(sent, _recorder.Channel.Requests.Count);
    }

    [Fact]
    public async Task ListingDecodesEveryField()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject
        {
            ["sharedModules"] = new JsonArray(new JsonObject
            {
                ["name"] = "pg",
                ["description"] = "driver",
                ["allProjects"] = true,
                ["projects"] = new JsonArray("shop", "billing"),
                ["sourceHash"] = "9f2",
                ["source"] = "export const one = 1;",
                ["version"] = 3,
                ["enabled"] = false,
                ["createdAt"] = 1000,
                ["updatedAt"] = 2000,
                ["updatedBy"] = "admin",
            }),
        });
        var module = (await Modules.ListAsync("shop", true)).Single();
        Assert.Equal(("pg", "driver", true), (module.Name, module.Description, module.AllProjects));
        Assert.Equal(["shop", "billing"], module.Projects);
        Assert.Equal((3L, false), (module.Version, module.Enabled));
        Assert.Equal(("9f2", "export const one = 1;", "admin"), (module.SourceHash, module.Source, module.UpdatedBy));
        Assert.Equal((DateTimeOffset.FromUnixTimeMilliseconds(1000), DateTimeOffset.FromUnixTimeMilliseconds(2000)), (module.CreatedAt, module.UpdatedAt));
        Assert.Equal("pg", module.Raw.GetString("name"));
    }

    [Fact]
    public async Task ListingFillsDefaultsForMissingFields()
    {
        ReplyWith("ok.list_shared_modules");
        var postgres = (await Modules.ListAsync()).Single();
        Assert.Equal(("postgres", 1L, true, false), (postgres.Name, postgres.Version, postgres.Enabled, postgres.AllProjects));
        Assert.Equal(["shop"], postgres.Projects);
        Assert.Equal(((string?)null, (string?)null, (string?)null), (postgres.SourceHash, postgres.Source, postgres.Description));
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject { ["sharedModules"] = new JsonArray(new JsonObject()) });
        var empty = (await Modules.ListAsync()).Single();
        Assert.Equal((string.Empty, false, true, 0L), (empty.Name, empty.AllProjects, empty.Enabled, empty.Version));
        Assert.Empty(empty.Projects);
        Assert.Equal((DateTimeOffset.UnixEpoch, DateTimeOffset.UnixEpoch), (empty.CreatedAt, empty.UpdatedAt));
        Assert.Null(empty.UpdatedBy);
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Empty(await Modules.ListAsync());
    }

    private void ReplyWith(string fixture)
    {
        var frame = ProtocolFixtures.Responses().Single(response => response.Name == fixture).Body["frame"]!.AsObject();
        _recorder.Channel.Replies = _ => (JsonObject)frame.DeepClone();
    }
}
