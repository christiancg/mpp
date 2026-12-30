using System.Linq;
using System.Threading.Tasks;
using Mpp.Client.Errors;
using Mpp.Client.IntegrationTests.Support;
using Xunit;

namespace Mpp.Client.IntegrationTests;

public sealed class DataIT(DefaultServer fixture) : IClassFixture<DefaultServer>
{
    private async Task<Collection<Document>> Orders(string name)
    {
        var project = fixture.Client.Project("data_it");
        if (!(await fixture.Client.ListProjectsAsync()).Contains("data_it"))
        {
            await project.CreateAsync();
        }
        var orders = project.Collection(name);
        await orders.CreateAsync();
        return orders;
    }

    [Fact]
    public async Task SaveFindUpsertAndDelete()
    {
        var orders = await Orders("orders");
        var created = await orders.SaveAsync(Document.Of("_id", "o-1", "status", "new", "total", 10));
        Assert.Equal(new SaveResult("o-1", true), created);
        var generated = await orders.SaveAsync(Document.Of("status", "draft"));
        Assert.True(generated.Inserted);
        Assert.False(string.IsNullOrEmpty(generated.Id));
        var updated = await orders.SaveAsync(Document.Of("_id", "o-1", "status", "paid", "total", 12));
        Assert.False(updated.Inserted);
        var found = await orders.FindByIdAsync("o-1");
        Assert.Equal("paid", found!.GetString("status"));
        Assert.Equal(12, found.GetDouble("total"));
        Assert.Equal("paid", (await orders.FindByIdAsync("o-1", dirtyRead: true))!.GetString("status"));
        await orders.DeleteAsync("o-1");
        Assert.Null(await orders.FindByIdAsync("o-1"));
    }

    [Fact]
    public async Task DeleteWhereRemovesEveryMatchAndReportsTheCount()
    {
        var orders = await Orders("delete_where");
        await orders.BulkSaveAsync([
            Document.Of("_id", "dw-1", "status", "archived", "total", 10),
            Document.Of("_id", "dw-2", "status", "archived", "total", 500),
            Document.Of("_id", "dw-3", "status", "active", "total", 10),
        ]);
        Assert.Equal(1, await orders.DeleteWhereAsync(
            Query.Filters.And(Query.Filters.Field("status").Eq("archived"), Query.Filters.Field("total").Lt(100))));
        Assert.Null(await orders.FindByIdAsync("dw-1"));
        Assert.NotNull(await orders.FindByIdAsync("dw-2"));
        Assert.NotNull(await orders.FindByIdAsync("dw-3"));
        Assert.Equal(0, await orders.DeleteWhereAsync(Query.Filters.Field("status").Eq("never")));
    }

    [Fact]
    public async Task UpdateWhereMergesTheFieldsIntoEveryMatchAndReportsTheCount()
    {
        var orders = await Orders("update_where");
        await orders.BulkSaveAsync([
            Document.Of("_id", "uw-1", "status", "pending", "total", 10, "note", "keep"),
            Document.Of("_id", "uw-2", "status", "pending", "total", 500),
            Document.Of("_id", "uw-3", "status", "active", "total", 10),
        ]);
        Assert.Equal(1, await orders.UpdateWhereAsync(
            Query.Filters.And(Query.Filters.Field("status").Eq("pending"), Query.Filters.Field("total").Lt(100)),
            new { Status = "expired", ExpiredBy = "sweeper" }));
        var updated = await orders.FindByIdAsync("uw-1");
        Assert.Equal(
            ("expired", "sweeper", 10.0, "keep"),
            (updated!.GetString("status"), updated.GetString("expiredBy"), updated.GetDouble("total"), updated.GetString("note")));
        Assert.Equal("pending", (await orders.FindByIdAsync("uw-2"))!.GetString("status"));
        Assert.False((await orders.FindByIdAsync("uw-3"))!.Has("expiredBy"));
        Assert.Equal(0, await orders.UpdateWhereAsync(Query.Filters.Field("status").Eq("never"), new { Status = "lost" }));
        var refused = await Assert.ThrowsAsync<MppException>(
            () => orders.UpdateWhereAsync(Query.Filters.Field("status").Eq("active"), new { Id = "uw-9", Status = "lost" }));
        Assert.Equal("400-1", refused.RawCode);
        Assert.Equal("active", (await orders.FindByIdAsync("uw-3"))!.GetString("status"));
    }

    [Fact]
    public async Task UpdateWhereTranslatesATypedPredicate()
    {
        await Orders("update_where_typed");
        var items = fixture.Client.Project("data_it").Collection<Item>("update_where_typed");
        await items.BulkSaveAsync([new Item { Id = "t-1", Total = 3 }, new Item { Id = "t-2", Total = 30 }]);
        Assert.Equal(1, await items.UpdateWhereAsync(item => item.Total < 10, new { Status = "cheap" }));
        var cheap = await items.FindByIdAsync("t-1");
        Assert.Equal(("cheap", 3.0), (cheap!.Status, cheap.Total));
        Assert.Null((await items.FindByIdAsync("t-2"))!.Status);
    }

    [Fact]
    public async Task UpdateChangesFieldsOfEveryMatchAndReportsTheCount()
    {
        var orders = await Orders("update");
        await orders.BulkSaveAsync([
            Document.Of("_id", "up-1", "status", "pending", "total", 10, "meta", Document.Of("draft", true, "views", 2), "note", "keep"),
            Document.Of("_id", "up-2", "status", "active", "total", 20),
        ]);
        Assert.Equal(1, await orders.UpdateAsync(
            Query.Filters.Field("status").Eq("pending"),
            Query.Update.Empty
                .Set("status", "sold")
                .Set("reason", null)
                .Set("shipping", new { City = "Rosario" })
                .Copy("oldTotal", "total")
                .Set("total", Query.MidOps.Multiply("total", 2))
                .Increment("meta.views", 1)
                .Unset("meta.draft", "missing")));
        Assert.Equal(
            Document.Parse("""{"_id":"up-1","status":"sold","total":20,"meta":{"views":3},"note":"keep","reason":null,"shipping":{"city":"Rosario"},"oldTotal":10}"""),
            await orders.FindByIdAsync("up-1"));
        Assert.Equal("active", (await orders.FindByIdAsync("up-2"))!.GetString("status"));
        Assert.Equal(0, await orders.UpdateAsync(Query.Filters.Field("status").Eq("never"), Query.Update.Empty.Increment("total", 1)));
    }

    [Fact]
    public async Task UpdateByIdIncrementsAtomicallyAndRefusesAMissingDocument()
    {
        var orders = await Orders("update_by_id");
        await orders.SaveAsync(Document.Of("_id", "c-1", "name", "home"));
        await Task.WhenAll(Enumerable.Range(0, 20).Select(_ => orders.UpdateByIdAsync("c-1", Query.Update.Empty.Increment("views", 1))));
        Assert.Equal(20, (await orders.FindByIdAsync("c-1"))!.GetDouble("views"));
        var missing = await Assert.ThrowsAsync<NotFoundException>(
            () => orders.UpdateByIdAsync("c-2", Query.Update.Empty.Increment("views", 1)));
        Assert.True(missing.HasCode(ErrorCode.DocumentNotFound));
        Assert.Null(await orders.FindByIdAsync("c-2"));
    }

    [Fact]
    public async Task AnUpdateThatCannotBeAppliedChangesNothing()
    {
        var orders = await Orders("update_refused");
        var before = Document.Of("_id", "ur-1", "status", "new", "stock", "many");
        await orders.SaveAsync(before);
        var refused = await Assert.ThrowsAsync<MppException>(
            () => orders.UpdateByIdAsync("ur-1", Query.Update.Empty.Set("status", "sold").Increment("stock", 1)));
        Assert.True(refused.HasCode(ErrorCode.UpdateNotApplicable));
        Assert.Equal(before, await orders.FindByIdAsync("ur-1"));
    }

    [Fact]
    public async Task UpdateTranslatesATypedPredicate()
    {
        await Orders("update_typed");
        var items = fixture.Client.Project("data_it").Collection<Item>("update_typed");
        await items.BulkSaveAsync([new Item { Id = "t-1", Total = 3, Qty = 1 }, new Item { Id = "t-2", Total = 30, Qty = 1 }]);
        Assert.Equal(1, await items.UpdateAsync(item => item.Total < 10, Query.Update.Empty.Increment("qty", 4)));
        Assert.Equal(5, (await items.FindByIdAsync("t-1"))!.Qty);
        Assert.Equal(1, (await items.FindByIdAsync("t-2"))!.Qty);
    }

    [Fact]
    public async Task InsertRefusesAnExistingIdAndWritesNothing()
    {
        var orders = await Orders("insert");
        Assert.Equal(new SaveResult("in-1", true), await orders.InsertAsync(Document.Of("_id", "in-1", "status", "new")));
        var refused = await Assert.ThrowsAsync<ConflictException>(
            () => orders.InsertAsync(Document.Of("_id", "in-1", "status", "replaced")));
        Assert.Equal("409-18", refused.RawCode);
        Assert.True(refused.HasCode(ErrorCode.DocumentAlreadyExists));
        Assert.Equal("new", (await orders.FindByIdAsync("in-1"))!.GetString("status"));
        var generated = await orders.InsertAsync(Document.Of("status", "draft"));
        Assert.True(generated.Inserted);
        Assert.Equal("draft", (await orders.FindByIdAsync(generated.Id!))!.GetString("status"));
    }

    [Fact]
    public async Task InsertInsideATransactionRefusesACommittedIdAndTheRestCommits()
    {
        var orders = await Orders("insert_tx");
        await orders.SaveAsync(Document.Of("_id", "it-1", "status", "committed"));
        await using (var transaction = await fixture.Client.BeginTransactionAsync())
        {
            var inside = transaction.Collection("data_it", "insert_tx");
            Assert.True((await inside.InsertAsync(Document.Of("_id", "it-2", "status", "new"))).Inserted);
            var refused = await Assert.ThrowsAsync<ConflictException>(
                () => inside.InsertAsync(Document.Of("_id", "it-1", "status", "replaced")));
            Assert.Equal("409-18", refused.RawCode);
            await transaction.CommitAsync();
        }
        Assert.Equal("committed", (await orders.FindByIdAsync("it-1"))!.GetString("status"));
        Assert.Equal("new", (await orders.FindByIdAsync("it-2"))!.GetString("status"));
    }

    [Fact]
    public async Task BulkInsertRefusesTheWholeBatchForOneExistingId()
    {
        var orders = await Orders("insert_all");
        var result = await orders.BulkInsertAsync([Document.Of("_id", "ia-1", "v", 1), Document.Of("_id", "ia-2", "v", 2)]);
        Assert.Equal(["ia-1", "ia-2"], result.InsertedIds);
        Assert.Empty(result.UpdatedIds);
        var refused = await Assert.ThrowsAsync<ConflictException>(
            () => orders.BulkInsertAsync([Document.Of("_id", "ia-3"), Document.Of("_id", "ia-2", "v", 9), Document.Of("v", 4)]));
        Assert.Equal("409-18", refused.RawCode);
        Assert.Contains("ia-2", refused.Message);
        Assert.Null(await orders.FindByIdAsync("ia-3"));
        Assert.Equal(2, (await orders.FindByIdAsync("ia-2"))!.GetDouble("v"));
        await using (var transaction = await fixture.Client.BeginTransactionAsync())
        {
            var inside = transaction.Collection("data_it", "insert_all");
            await inside.BulkInsertAsync([Document.Of("_id", "ia-4")]);
            await Assert.ThrowsAsync<ConflictException>(
                () => inside.BulkInsertAsync([Document.Of("_id", "ia-5"), Document.Of("_id", "ia-4")]));
            await transaction.CommitAsync();
        }
        Assert.NotNull(await orders.FindByIdAsync("ia-4"));
        Assert.Null(await orders.FindByIdAsync("ia-5"));
    }

    [Fact]
    public async Task BulkSaveReportsInsertedAndUpdatedIds()
    {
        var orders = await Orders("bulk");
        await orders.SaveAsync(Document.Of("_id", "b-1"));
        var result = await orders.BulkSaveAsync([Document.Of("_id", "b-1", "v", 2), Document.Of("_id", "b-2"), Document.Of("v", 3)]);
        Assert.Equal(["b-1"], result.UpdatedIds);
        Assert.Equal(2, result.InsertedIds.Count);
        Assert.Contains("b-2", result.InsertedIds);
        await Assert.ThrowsAsync<MppException>(() => orders.BulkSaveAsync([Document.Of("_id", "d"), Document.Of("_id", "d")]));
    }

    [Fact]
    public async Task ATypedCollectionMapsIdAndMembers()
    {
        await Orders("typed");
        var items = fixture.Client.Project("data_it").Collection<Item>("typed");
        await items.SaveAsync(new Item { Id = "i-1", Status = "new", Total = 3, Tags = ["a"] });
        var item = await items.FindByIdAsync("i-1");
        Assert.Equal(("i-1", "new", 3.0), (item!.Id, item.Status, item.Total));
        var raw = await fixture.Client.Project("data_it").Collection("typed").FindByIdAsync("i-1");
        Assert.Equal("new", raw!.GetString("status"));
        Assert.False(raw.Has("id"));
    }

    [Fact]
    public async Task AMissingCollectionAnswersNotFound()
    {
        await Orders("present");
        var missing = fixture.Client.Project("data_it").Collection("absent");
        var error = await Assert.ThrowsAsync<NotFoundException>(() => missing.SaveAsync(Document.Of("a", 1)));
        Assert.Equal("404-11", error.RawCode);
    }
}
