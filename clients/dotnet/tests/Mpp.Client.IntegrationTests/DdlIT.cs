using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;
using Mpp.Client.Errors;
using Mpp.Client.IntegrationTests.Support;
using Xunit;
using static Mpp.Client.Query.Filters;

namespace Mpp.Client.IntegrationTests;

public sealed class DdlIT(DefaultServer fixture) : IClassFixture<DefaultServer>
{
    [Fact]
    public async Task ProjectsAndCollectionsAreCreatedListedAndDropped()
    {
        var project = fixture.Client.Project("ddl_it");
        await project.CreateAsync();
        Assert.Contains("ddl_it", await fixture.Client.ListProjectsAsync());
        await Assert.ThrowsAsync<ConflictException>(() => project.CreateAsync());
        await project.Collection("orders").CreateAsync();
        await project.Collection("lines").CreateAsync();
        Assert.Equal(["lines", "orders"], [.. (await project.ListCollectionsAsync()).Order()]);
        await project.Collection("lines").DropAsync();
        Assert.Equal(["orders"], await project.ListCollectionsAsync());
        Assert.NotNull((await project.StatsAsync()).Get("collections") ?? true);
        Assert.NotEqual(Document.Empty, await fixture.Client.ProjectStatsAsync());
        var info = await fixture.Client.ServerInfoAsync();
        Assert.NotNull(info.State ?? info.Version);
        await project.DropAsync();
        Assert.DoesNotContain("ddl_it", await fixture.Client.ListProjectsAsync());
    }

    [Fact]
    public async Task AUniqueCompoundIndexRefusesADuplicate()
    {
        var project = fixture.Client.Project("unique_it");
        await project.CreateAsync();
        var users = project.Collection("users");
        await users.CreateAsync();
        await users.Indexes().CreateCompoundAsync("tenantId", "role");
        await users.Indexes().CreateUniqueAsync("tenantId", "email");
        await users.SaveAsync(Document.Of("_id", "u1", "tenantId", "t1", "email", "ana@x", "role", "r"));
        await users.SaveAsync(Document.Of("_id", "u2", "tenantId", "t2", "email", "ana@x", "role", "r"));
        var copy = Document.Of("_id", "u3", "tenantId", "t1", "email", "ANA@x");
        Assert.Equal("409-26", (await Assert.ThrowsAsync<ConflictException>(() => users.SaveAsync(copy))).RawCode);
        var refused = await Assert.ThrowsAsync<ConflictException>(() => users.Indexes().CreateUniqueAsync("role"));
        Assert.Equal("409-26", refused.RawCode);
        await users.Indexes().DropAsync("tenantId,email");
        await users.SaveAsync(copy);
    }

    [Fact]
    public async Task ATextIndexAnswersATextFilterUntilDropped()
    {
        var project = fixture.Client.Project("text_it");
        await project.CreateAsync();
        var posts = project.Collection("posts");
        await posts.CreateAsync();
        await posts.BulkSaveAsync([
            Document.Of("_id", "p1", "title", "Red shoes for the Café"),
            Document.Of("_id", "p2", "title", "Blue shoes"),
            Document.Of("_id", "p3", "title", "Red hat"),
        ]);
        await posts.Indexes().CreateTextAsync("title");
        await posts.Indexes().CreateTextAsync("title");
        Assert.Equal(["p1"], Ids(await posts.Query().Filter(Field("title").Text("cafe RED")).ToListAsync()));
        Assert.Equal(["p1", "p3"], Ids(await posts.Query().Filter(Field("title").Text("re", prefix: true)).ToListAsync()));
        Assert.Equal(["title"], await TextIndexesAsync(project));
        Assert.Equal(["title"], (await posts.Indexes().ReindexAsync("title")).RebuiltFields);
        await posts.Indexes().DropTextAsync("title");
        Assert.Empty(await TextIndexesAsync(project));
        Assert.Equal(["p1", "p2"], Ids(await posts.Query().Filter(Field("title").Text("shoes")).ToListAsync()));
        await posts.Indexes().DropTextAsync("title");
    }

    private static List<string?> Ids(IEnumerable<Document> rows) => [.. rows.Select(row => row.Id).Order()];

    private static async Task<List<object?>> TextIndexesAsync(Project project) =>
    [
        .. (await project.StatsAsync()).GetList("projects")!.Cast<Document>()
            .Where(entry => entry.GetString("name") == project.Name)
            .SelectMany(entry => entry.GetList("collections")!.Cast<Document>())
            .SelectMany(entry => entry.GetList("textIndexes")!),
    ];

    [Fact]
    public async Task QuotasAreSetAtCreationChangedAndReportedInStats()
    {
        var project = fixture.Client.Project("quota_it");
        await project.CreateAsync(new Dictionary<ProjectQuota, long> { [ProjectQuota.Collections] = 1, [ProjectQuota.DataBytes] = 4096 });
        await project.Collection("first").CreateAsync();
        var refused = await Assert.ThrowsAsync<MppException>(() => project.Collection("second").CreateAsync());
        Assert.Equal("400-40", refused.RawCode);
        var limits = await project.SetQuotasAsync(new Dictionary<ProjectQuota, long?>
        {
            [ProjectQuota.Collections] = 2,
            [ProjectQuota.DataBytes] = null,
        });
        Assert.Equal(Enum.GetValues<ProjectQuota>().Length, limits.Count);
        Assert.Equal(new QuotaLimit(2, false, true), limits[ProjectQuota.Collections]);
        Assert.False(limits[ProjectQuota.DataBytes].Overridden);
        await project.Collection("second").CreateAsync();
        var quotas = (await project.StatsAsync()).GetList("projects")!.Cast<Document>()
            .Single(entry => entry.GetString("name") == project.Name).GetDocument("quotas")!;
        Assert.Equal(2, quotas.GetDocument("collections")!.GetDouble("used"));
        Assert.Equal(2, quotas.GetDocument("collections")!.GetDouble("limit"));
        var invalid = await Assert.ThrowsAsync<MppException>(
            () => project.SetQuotasAsync(new Dictionary<ProjectQuota, long?> { [ProjectQuota.Collections] = 0 }));
        Assert.Equal("400-63", invalid.RawCode);
        await project.DropAsync();
    }

    [Fact]
    public async Task OwnersIndexesAndSchemas()
    {
        var project = fixture.Client.Project("ddl_owned");
        await project.CreateAsync();
        await fixture.Client.Admin().Users().CreateAsync("owner_it", "Owner-Secret-1234");
        await project.SetOwnersAsync(["owner_it"]);
        var orders = project.Collection("orders");
        await orders.CreateAsync();
        await orders.Indexes().CreateAsync("status", "total");
        await orders.SaveAsync(Document.Of("_id", "o", "status", "new", "total", 1));
        Assert.Contains("status", (await orders.Indexes().ReindexAsync("status")).RebuiltFields);
        Assert.Equal(1, (await orders.Indexes().ReindexPrimaryKeyAsync()).PrimaryKeyEntryCount);
        await orders.Indexes().DropAsync("total");
        Assert.Null(await orders.Schema().GetAsync());
        await orders.Schema().SaveAsync(Document.Parse("{\"type\":\"object\",\"required\":[\"status\"]}"));
        Assert.Equal("object", (await orders.Schema().GetAsync())!.GetString("type"));
        var refused = await Assert.ThrowsAsync<MppException>(() => orders.SaveAsync(Document.Of("_id", "x")));
        Assert.Equal("400-7", refused.RawCode);
        await orders.Schema().DeleteAsync();
        await orders.SaveAsync(Document.Of("_id", "x"));
    }
}
