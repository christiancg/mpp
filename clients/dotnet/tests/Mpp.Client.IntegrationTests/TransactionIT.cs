using System;
using System.Threading.Tasks;
using Mpp.Client.Errors;
using Mpp.Client.IntegrationTests.Support;
using Mpp.Client.Linq;
using Mpp.Client.Query;
using Xunit;
using static Mpp.Client.Query.Filters;

namespace Mpp.Client.IntegrationTests;

public sealed class TransactionIT(TransactionIT.Server fixture) : IClassFixture<TransactionIT.Server>
{
    private Collection<Document> Accounts => fixture.Client.Project("tx_it").Collection("accounts");

    [Fact]
    public async Task ACommitIsVisibleAndReadsInsideSeeTheirOwnWrites()
    {
        var seen = await fixture.Client.TransactionAsync(async (transaction, ct) =>
        {
            var inside = transaction.Collection("tx_it", "accounts");
            await inside.SaveAsync(Document.Of("_id", "a1", "balance", 100), ct);
            await inside.BulkSaveAsync([Document.Of("_id", "a2", "balance", 50)], ct);
            Assert.Null(await Accounts.FindByIdAsync("a1", dirtyRead: true, ct));
            Assert.Equal(1, await inside.Query().Filter(Field("_id").Eq("a2")).CountAsync(ct));
            var typed = transaction.Collection<Account>("tx_it", "accounts");
            Assert.Equal(2, await typed.AsQueryable().CountAsync(a => a.Balance >= 50, ct));
            return (await inside.FindByIdAsync("a1", ct))!.GetDouble("balance");
        });
        Assert.Equal(100, seen);
        Assert.NotNull(await Accounts.FindByIdAsync("a1"));
        Assert.NotNull(await Accounts.FindByIdAsync("a2"));
    }

    [Fact]
    public async Task ARollbackAThrowingBodyAndADisposalLeaveNothing()
    {
        await using (var transaction = await fixture.Client.BeginTransactionAsync())
        {
            await transaction.Collection("tx_it", "accounts").SaveAsync(Document.Of("_id", "r1"));
            await transaction.RollbackAsync();
        }
        Assert.Null(await Accounts.FindByIdAsync("r1"));
        await Assert.ThrowsAsync<InvalidOperationException>(() => fixture.Client.TransactionAsync(async (transaction, ct) =>
        {
            await transaction.Collection("tx_it", "accounts").SaveAsync(Document.Of("_id", "r2"), ct);
            throw new InvalidOperationException("abort");
        }));
        Assert.Null(await Accounts.FindByIdAsync("r2"));
        await using (var disposed = await fixture.Client.BeginTransactionAsync())
        {
            await disposed.Collection("tx_it", "accounts").SaveAsync(Document.Of("_id", "r3"));
        }
        Assert.Null(await Accounts.FindByIdAsync("r3"));
    }

    [Fact]
    public async Task UpdatesAddUpInsideATransactionAndFollowItsOutcome()
    {
        await Accounts.SaveAsync(Document.Of("_id", "u1", "balance", 10, "note", "keep"));
        await using (var rolledBack = await fixture.Client.BeginTransactionAsync())
        {
            var inside = rolledBack.Collection("tx_it", "accounts");
            await inside.UpdateByIdAsync("u1", Update.Empty.Increment("balance", 5));
            Assert.Equal(15, (await inside.FindByIdAsync("u1"))!.GetDouble("balance"));
            await rolledBack.RollbackAsync();
        }
        Assert.Equal(10, (await Accounts.FindByIdAsync("u1"))!.GetDouble("balance"));
        await fixture.Client.TransactionAsync(async (transaction, ct) =>
        {
            var inside = transaction.Collection("tx_it", "accounts");
            await inside.UpdateByIdAsync("u1", Update.Empty.Increment("balance", 5), ct);
            Assert.Equal(1, await inside.UpdateAsync(Field("balance").Eq(15), Update.Empty.Increment("balance", 1).Copy("was", "balance"), ct));
            Assert.Equal(0, await inside.UpdateAsync(Field("balance").Eq(-1), Update.Empty.Unset("note"), ct));
            await Assert.ThrowsAsync<NotFoundException>(() => inside.UpdateByIdAsync("u-none", Update.Empty.Unset("note"), ct));
            var refused = await Assert.ThrowsAsync<MppException>(() => inside.UpdateByIdAsync("u1", Update.Empty.Increment("note", 1), ct));
            Assert.True(refused.HasCode(ErrorCode.UpdateNotApplicable));
            return 0;
        });
        Assert.Equal(Document.Of("_id", "u1", "balance", 16, "note", "keep", "was", 15), await Accounts.FindByIdAsync("u1"));
    }

    [Fact]
    public async Task AnIdleTransactionIsRolledBackByTheServer()
    {
        var transaction = await fixture.Client.BeginTransactionAsync();
        var inside = transaction.Collection("tx_it", "accounts");
        await inside.SaveAsync(Document.Of("_id", "idle"));
        await Task.Delay(TimeSpan.FromSeconds(3));
        var error = await Assert.ThrowsAnyAsync<MppException>(() => inside.SaveAsync(Document.Of("_id", "idle2")));
        Assert.True(error.RawCode == "409-16" || error is ConnectionLostException or ServerClosedConnectionException, error.ToString());
        try
        {
            await transaction.DisposeAsync();
        }
        catch (MppException)
        {
        }
        Assert.Null(await Accounts.FindByIdAsync("idle"));
    }

    [Fact]
    public async Task TwoTransactionsUseTheirOwnConnections()
    {
        var first = await fixture.Client.BeginTransactionAsync();
        var second = await fixture.Client.BeginTransactionAsync();
        await first.Collection("tx_it", "accounts").SaveAsync(Document.Of("_id", "s1"));
        await second.RollbackAsync();
        await first.CommitAsync();
        Assert.NotNull(await Accounts.FindByIdAsync("s1"));
    }

    public sealed class Account
    {
        public string? Id { get; set; }

        public double Balance { get; set; }
    }

    public sealed class Server : ServerFixture
    {
        protected override System.Collections.Generic.IReadOnlyDictionary<string, string> Config =>
            new System.Collections.Generic.Dictionary<string, string> { ["transactionIdleTimeoutMs"] = "1500" };

        protected override async Task SeedAsync()
        {
            var project = Client.Project("tx_it");
            await project.CreateAsync();
            await project.Collection("accounts").CreateAsync();
        }
    }
}
