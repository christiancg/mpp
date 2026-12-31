using System.Collections.Generic;
using System.Threading.Tasks;
using Mpp.Client.Admin;
using Mpp.Client.Errors;
using Mpp.Client.IntegrationTests.Support;
using Mpp.Client.Scripting;
using Xunit;

namespace Mpp.Client.IntegrationTests;

public sealed class SharedModulesIT(SharedModulesIT.Server fixture) : IClassFixture<SharedModulesIT.Server>
{
    private const string Project = "shared_it";
    private const string OtherProject = "shared_other";
    private const string Module = "it_util";
    private const string Source = "export const one = 1;";
    private const string ReaderPassword = "Carol-Secret-1234";

    private SharedModules Modules => fixture.Client.SharedModules();

    [Fact]
    public async Task SharedModulesAreSavedListedImportedRefusedAndDeleted()
    {
        var saved = await Modules.SaveAsync(new SharedModuleDefinition(Module, Source) { Description = "numbers", Projects = [Project] });
        Assert.Equal(1, saved.Version);
        var summary = Assert.Single(await Modules.ListAsync());
        Assert.Equal((Module, "numbers", false, 1L, true), (summary.Name, summary.Description, summary.AllProjects, summary.Version, summary.Enabled));
        Assert.Equal([Project], summary.Projects);
        Assert.Null(summary.Source);
        Assert.NotNull(summary.SourceHash);
        Assert.Equal(ServerProcess.Admin, summary.UpdatedBy);
        Assert.True(summary.CreatedAt.ToUnixTimeMilliseconds() > 0);
        var withSource = Assert.Single(await Modules.ListAsync(Project, includeSource: true));
        Assert.Equal((Source, summary.SourceHash), (withSource.Source, withSource.SourceHash));
        Assert.Empty(await Modules.ListAsync(OtherProject));
        var procedures = fixture.Client.Project(Project).Procedures();
        await procedures.SaveAsync(new ProcedureDefinition("uses_shared", $"import {{ one }} from \"shared/{Module}\";\nreturn one;"));
        Assert.Equal(1.0, (await procedures.CallAsync("uses_shared")).Value);
        await using (var reader = await AsReader())
        {
            var listed = Assert.Single(await reader.SharedModules().ListAsync());
            Assert.Equal((Module, (string?)null), (listed.Name, listed.SourceHash));
            var refused = await Assert.ThrowsAsync<ForbiddenException>(
                () => reader.SharedModules().SaveAsync(new SharedModuleDefinition("it_other", Source) { AllProjects = true }));
            Assert.True(refused.HasCode(ErrorCode.NoPermissions));
        }
        await procedures.DeleteAsync("uses_shared");
        await Modules.DeleteAsync(Module);
        Assert.Empty(await Modules.ListAsync());
    }

    private async Task<MppClient> AsReader()
    {
        await fixture.Client.Admin().Users().CreateAsync("carol", ReaderPassword, new Permissions
        {
            ProjectPermissions = new Dictionary<string, DataPermission> { [Project] = DataPermission.Read },
        });
        return await MppClient.ConnectAsync(fixture.Settings(settings => settings with { Credentials = new Credentials("carol", ReaderPassword) }));
    }

    public sealed class Server : ServerFixture
    {
        protected override async Task SeedAsync()
        {
            await Client.Project(Project).CreateAsync();
            await Client.Project(OtherProject).CreateAsync();
        }
    }
}
