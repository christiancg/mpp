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

public sealed class ResourcesIT(ResourcesIT.Server fixture) : IClassFixture<ResourcesIT.Server>
{
    private const string ProjectName = "resources_it";
    private const string Secret = "sk-test-0123456789";
    private const string ServiceSource = "export async function twice(n) { return n * 2; }";
    private const string ReaderPassword = "Dave-Secret-1234";

    private Project Project => fixture.Client.Project(ProjectName);

    private Resources Resources => Project.Resources();

    [Fact]
    public async Task ResourcesAreSavedListedReadByScriptsRefusedAndDeleted()
    {
        var flags = await Resources.SaveAsync(
            new ResourceDefinition("flags", ResourceKind.Config) { Value = Document.Of("beta", true), Description = "feature flags" });
        Assert.Equal(1, flags.Version);
        await Resources.SaveAsync(new ResourceDefinition("apiKey", ResourceKind.Secret) { Value = Secret });
        await Resources.SaveAsync(new ResourceDefinition("doubler", ResourceKind.Service)
        {
            Source = ServiceSource,
            Options = new ServiceOptions { CallTimeout = TimeSpan.FromSeconds(5) },
        });
        await AssertListed();
        await AssertReadByAScript();
        await AssertRefusals();
        await AssertReaderSeesNoValues();
        var resaved = await Resources.SaveAsync(new ResourceDefinition("apiKey", ResourceKind.Secret) { Description = "rotated never", IfVersion = 1 });
        Assert.Equal(2, resaved.Version);
        Assert.True((await Resources.ListAsync(["apiKey"])).Single().HasValue);
        foreach (var name in new[] { "flags", "apiKey", "doubler" })
        {
            await Resources.DeleteAsync(name);
        }
        Assert.Empty(await Resources.ListAsync());
        var missing = await Assert.ThrowsAsync<NotFoundException>(() => Resources.DeleteAsync("flags"));
        Assert.True(missing.HasCode(ErrorCode.ResourceNotFound));
    }

    private async Task AssertListed()
    {
        var listed = (await Resources.ListAsync()).ToDictionary(resource => resource.Name);
        Assert.Equal(["apiKey", "doubler", "flags"], listed.Keys.Order(StringComparer.Ordinal));
        var config = listed["flags"];
        Assert.Equal(("CONFIG", "feature flags", true, 1L), (config.Kind, config.Description, config.Enabled, config.Version));
        Assert.Null(config.Value);
        Assert.Equal(ServerProcess.Admin, config.UpdatedBy);
        Assert.True(config.CreatedAt.ToUnixTimeMilliseconds() > 0);
        var secret = listed["apiKey"];
        Assert.Equal(("SECRET", true, (object?)null), (secret.Kind, secret.HasValue, secret.Value));
        Assert.DoesNotContain(Secret, secret.Raw.ToJson(), StringComparison.Ordinal);
        var service = listed["doubler"];
        Assert.Equal(("SERVICE", ServerProcess.Admin, (string?)null), (service.Kind, service.Definer, service.Source));
        Assert.Equal(["twice"], service.Exports);
        Assert.Equal(TimeSpan.FromSeconds(5), service.Options!.CallTimeout);
        Assert.Equal("STOPPED", service.Instance!.State);
        var withValues = (await Resources.ListAsync(["flags", "doubler"], includeValues: true)).ToDictionary(resource => resource.Name);
        Assert.Equal(["doubler", "flags"], withValues.Keys.Order(StringComparer.Ordinal));
        Assert.Equal(Document.Of("beta", true), withValues["flags"].Value);
        Assert.Equal(ServiceSource, withValues["doubler"].Source);
    }

    private async Task AssertReadByAScript()
    {
        var result = await Project.RunScriptAsync(
            "import resources from \"resources\";\n"
            + "const key = resources.get(\"apiKey\");\n"
            + "return [resources.get(\"flags\").beta, key === \"" + Secret + "\", await resources.get(\"doubler\").twice(21)];");
        Assert.Equal<object?>([true, true, 42.0], Assert.IsType<IReadOnlyList<object?>>(result.Value, exactMatch: false));
        var service = (await Resources.ListAsync(["doubler"])).Single();
        Assert.Equal("RUNNING", service.Instance!.State);
        Assert.NotNull(service.Instance.StartedAt);
    }

    private async Task AssertRefusals()
    {
        var kindChange = await Assert.ThrowsAsync<MppException>(
            () => Resources.SaveAsync(new ResourceDefinition("flags", ResourceKind.Secret) { Value = "x-value" }));
        Assert.True(kindChange.HasCode(ErrorCode.InvalidResource));
        var secretWithoutValue = await Assert.ThrowsAsync<MppException>(
            () => Resources.SaveAsync(new ResourceDefinition("newKey", ResourceKind.Secret)));
        Assert.True(secretWithoutValue.HasCode(ErrorCode.InvalidResource));
        var stale = await Assert.ThrowsAsync<ConflictException>(
            () => Resources.SaveAsync(new ResourceDefinition("flags", ResourceKind.Config) { Value = 1, IfVersion = 7 }));
        Assert.True(stale.HasCode(ErrorCode.DefinitionVersionConflict));
    }

    private async Task AssertReaderSeesNoValues()
    {
        await fixture.Client.Admin().Users().CreateAsync("dave", ReaderPassword, new Permissions
        {
            ProjectPermissions = new Dictionary<string, DataPermission> { [ProjectName] = DataPermission.Read },
        });
        await using var reader = await MppClient.ConnectAsync(
            fixture.Settings(settings => settings with { Credentials = new Credentials("dave", ReaderPassword) }));
        var resources = reader.Project(ProjectName).Resources();
        Assert.Equal(3, (await resources.ListAsync()).Count);
        var values = await Assert.ThrowsAsync<ForbiddenException>(() => resources.ListAsync(includeValues: true));
        Assert.True(values.HasCode(ErrorCode.SourceRequiresManage));
        await Assert.ThrowsAsync<ForbiddenException>(
            () => resources.SaveAsync(new ResourceDefinition("readerFlags", ResourceKind.Config) { Value = true }));
    }

    public sealed class Server : ServerFixture
    {
        protected override async Task SeedAsync() => await Client.Project(ProjectName).CreateAsync();
    }
}
