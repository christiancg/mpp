using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Threading.Tasks;
using Mpp.Client.Errors;
using Mpp.Client.Files;
using Mpp.Client.IntegrationTests.Support;
using Xunit;

namespace Mpp.Client.IntegrationTests;

public sealed class FilesIT(FilesIT.Server fixture) : IClassFixture<FilesIT.Server>
{
    private const int ReadWindowBytes = 4 * 1024 * 1024;

    private ProjectFiles Files => fixture.Client.Project("files_it").Files();

    [Fact]
    public async Task BinaryAndTextContentRoundTrips()
    {
        var bytes = Enumerable.Range(0, 256).Select(value => (byte)value).ToArray();
        var written = await Files.WriteAsync("/round/all-bytes.bin", bytes);
        Assert.Equal(("/round/all-bytes.bin", 256L), (written.Path, written.SizeBytes));
        Assert.Equal(bytes, await Files.ReadAsync("/round/all-bytes.bin"));
        var window = await Files.ReadRangeAsync("/round/all-bytes.bin", 250, 100);
        Assert.Equal(bytes[250..], window.Content.ToArray());
        Assert.Equal((250L, 256L, true, written.Version), (window.Offset, window.SizeBytes, window.Eof, window.Version));
        var past = await Files.ReadRangeAsync("/round/all-bytes.bin", 1000);
        Assert.True(past.Content.IsEmpty && past.Eof);
        const string text = "héllo, wörld ✓ 🙂\n";
        await Files.WriteTextAsync("/round/greeting.txt", text);
        Assert.Equal(text, await Files.ReadTextAsync("/round/greeting.txt"));
        Assert.Equal("héllo", (await Files.ReadTextRangeAsync("/round/greeting.txt", 0, 6)).Content);
        var created = await Files.WriteTextAsync("/round/once.txt", "1", new FileWriteOptions { Mode = FileWriteMode.Create, IfVersion = "0" });
        var exists = await Assert.ThrowsAsync<ConflictException>(() => Files.WriteTextAsync("/round/once.txt", "2", new FileWriteOptions { Mode = FileWriteMode.Create }));
        Assert.True(exists.HasCode(ErrorCode.FileAlreadyExists));
        var stale = await Assert.ThrowsAsync<ConflictException>(() => Files.WriteTextAsync("/round/once.txt", "2", new FileWriteOptions { IfVersion = "1" }));
        Assert.True(stale.HasCode(ErrorCode.FileVersionConflict));
        await Files.WriteTextAsync("/round/once.txt", "3", new FileWriteOptions { IfVersion = created.Version });
        Assert.Equal("3", await Files.ReadTextAsync("/round/once.txt"));
    }

    [Fact]
    public async Task AppendsGrowTheFileAndStatDescribesIt()
    {
        await Files.AppendTextAsync("/logs/app.log", "started\n");
        var appended = await Files.AppendAsync("/logs/app.log", "stopped\n"u8.ToArray());
        Assert.Equal(16, appended.SizeBytes);
        Assert.Equal("started\nstopped\n", await Files.ReadTextAsync("/logs/app.log"));
        var file = await Files.StatAsync("/logs/app.log");
        Assert.Equal((FileKind.File, 16L, appended.Version), (file.Kind, file.SizeBytes, file.Version));
        Assert.True(file.UpdatedAt.ToUnixTimeMilliseconds() > 0);
        Assert.Equal(FileKind.Directory, (await Files.StatAsync("/logs")).Kind);
    }

    [Fact]
    public async Task ListingPagesThroughADirectory()
    {
        var made = await Files.MakeDirectoryAsync("/list/deep/er");
        Assert.Equal(3, made.CreatedCount);
        foreach (var name in new[] { "a", "b", "c", "d", "e" })
        {
            await Files.WriteTextAsync($"/list/{name}.txt", name);
        }
        var direct = await Collect(Files.ListAsync("/list", new FileListOptions { PageSize = 2 }));
        Assert.Equal(["/list/a.txt", "/list/b.txt", "/list/c.txt", "/list/d.txt", "/list/deep", "/list/e.txt"], direct.Select(entry => entry.Path).Order(StringComparer.Ordinal));
        Assert.Equal(6, direct.Select(entry => entry.Path).Distinct().Count());
        var all = await Collect(Files.ListAsync("/list", new FileListOptions { Recursive = true, PageSize = 3 }));
        Assert.Contains(all, entry => entry is { Path: "/list/deep/er", Kind: FileKind.Directory });
        Assert.Equal(7, all.Count);
        var resumed = await Collect(Files.ListAsync("/list", new FileListOptions { After = "/list/c.txt" }));
        Assert.DoesNotContain(resumed, entry => entry.Path is "/list/a.txt" or "/list/b.txt" or "/list/c.txt");
    }

    [Fact]
    public async Task MovesRenameAndRecursiveDeletesRemoveTrees()
    {
        await Files.WriteTextAsync("/mv/from/x.txt", "x");
        await Files.WriteTextAsync("/mv/from/sub/y.txt", "y");
        var moved = await Files.MoveAsync("/mv/from", "/mv/to");
        Assert.Equal(("/mv/to", 4L), (moved.Path, moved.MovedCount));
        Assert.Equal("y", await Files.ReadTextAsync("/mv/to/sub/y.txt"));
        var notEmpty = await Assert.ThrowsAsync<ConflictException>(() => Files.DeleteAsync("/mv"));
        Assert.True(notEmpty.HasCode(ErrorCode.DirectoryNotEmpty));
        Assert.Equal(5, await Files.DeleteAsync("/mv", true));
        Assert.Equal(0, await Files.DeleteAsync("/mv", true));
        var gone = await Assert.ThrowsAsync<NotFoundException>(() => Files.StatAsync("/mv/to/x.txt"));
        Assert.True(gone.HasCode(ErrorCode.FileNotFound));
    }

    [Fact]
    public async Task AChunkedUploadAndAWindowedDownloadKeepEveryByte()
    {
        var content = new byte[9 * 1024 * 1024 + 123];
        RandomNumberGenerator.Fill(content);
        await Files.WriteTextAsync("/big/blob.bin", "old");
        using (var source = new MemoryStream(content))
        {
            var uploaded = await Files.UploadAsync("/big/blob.bin", source);
            Assert.Equal(("/big/blob.bin", (long)content.Length), (uploaded.Path, uploaded.SizeBytes));
        }
        Assert.Equal(content.Length, (await Files.StatAsync("/big/blob.bin")).SizeBytes);
        using (var target = new MemoryStream())
        {
            Assert.Equal(content.Length, await Files.DownloadAsync("/big/blob.bin", target));
            Assert.True(content.AsSpan().SequenceEqual(target.ToArray()));
        }
        var read = await Files.ReadAsync("/big/blob.bin");
        Assert.True(content.AsSpan().SequenceEqual(read));
        Assert.Equal(["/big/blob.bin"], (await Collect(Files.ListAsync("/big"))).Select(entry => entry.Path));
    }

    [Fact]
    public async Task ADirectoryUploadMirrorsTheLocalTreeAndDeletesTheExtras()
    {
        var local = Directory.CreateTempSubdirectory("mpp-it-upload-");
        try
        {
            var big = new byte[9 * 1024 * 1024 + 7];
            RandomNumberGenerator.Fill(big);
            Directory.CreateDirectory(Path.Combine(local.FullName, "assets", "img"));
            Directory.CreateDirectory(Path.Combine(local.FullName, "empty"));
            await File.WriteAllBytesAsync(Path.Combine(local.FullName, "assets", "img", "big.bin"), big);
            await File.WriteAllTextAsync(Path.Combine(local.FullName, "assets", "app.js"), "run()");
            await File.WriteAllTextAsync(Path.Combine(local.FullName, "index.html"), "<h1>hi</h1>");
            var first = await Files.UploadDirectoryAsync(local.FullName, "/tree");
            Assert.Equal(new DirectoryUploadResult(3, 0), first);
            string[] expected = ["/tree/assets", "/tree/assets/app.js", "/tree/assets/img", "/tree/assets/img/big.bin", "/tree/empty", "/tree/index.html"];
            var listed = await Collect(Files.ListAsync("/tree", new FileListOptions { Recursive = true }));
            Assert.Equal(expected, listed.Select(entry => entry.Path).Order(StringComparer.Ordinal));
            Assert.Equal(FileKind.Directory, listed.Single(entry => entry.Path == "/tree/empty").Kind);
            var read = await Files.ReadAsync("/tree/assets/img/big.bin");
            Assert.True(big.AsSpan().SequenceEqual(read));
            await Files.WriteTextAsync("/tree/extra.txt", "extra");
            await Files.WriteTextAsync("/tree/gone/deep/x.txt", "x");
            var second = await Files.UploadDirectoryAsync(local.FullName, "tree/", new DirectoryUploadOptions { DeleteExtra = true });
            Assert.Equal(new DirectoryUploadResult(3, 4), second);
            var after = await Collect(Files.ListAsync("/tree", new FileListOptions { Recursive = true }));
            Assert.Equal(expected, after.Select(entry => entry.Path).Order(StringComparer.Ordinal));
            Assert.Equal("<h1>hi</h1>", await Files.ReadTextAsync("/tree/index.html"));
        }
        finally
        {
            local.Delete(true);
        }
    }

    [Fact]
    public async Task ReadingAMissingFileIsNotFound()
    {
        var missing = await Assert.ThrowsAsync<NotFoundException>(() => Files.ReadAsync("/nowhere/none.bin"));
        Assert.True(missing.HasCode(ErrorCode.FileNotFound));
        Assert.Equal("READ_FILE", missing.Operation);
    }

    [Fact]
    public async Task StaticMountsAreSavedListedRefusedAndDeleted()
    {
        var mounts = fixture.Client.Project("files_it").StaticMounts();
        await Files.WriteTextAsync("/site/index.html", "<h1>hi</h1>");
        var site = await mounts.SaveAsync(new StaticMountDefinition("site", "/", "/site") { FallbackFile = "index.html", Description = "The storefront" });
        Assert.Equal(1, site.Version);
        var downloads = await mounts.SaveAsync(new StaticMountDefinition("downloads", "/downloads", "/files")
        {
            IndexFile = string.Empty,
            CacheControl = "max-age=60",
        });
        Assert.Equal(1, downloads.Version);
        var listed = (await mounts.ListAsync()).OrderBy(mount => mount.Name, StringComparer.Ordinal).ToList();
        Assert.Equal(["downloads", "site"], listed.Select(mount => mount.Name));
        var siteInfo = listed[1];
        Assert.Equal(("/", "/site", "/files_it"), (siteInfo.PathPrefix, siteInfo.Directory, siteInfo.Url));
        Assert.Equal(("index.html", "index.html", "no-cache"), (siteInfo.IndexFile, siteInfo.FallbackFile, siteInfo.CacheControl));
        Assert.Equal((false, true, 1L, "The storefront"), (siteInfo.ServeHidden, siteInfo.Enabled, siteInfo.Version, siteInfo.Description));
        Assert.True(siteInfo.CreatedAt.ToUnixTimeMilliseconds() > 0);
        var downloadsInfo = listed[0];
        Assert.Equal(("/files_it/downloads", null, "max-age=60"), (downloadsInfo.Url, downloadsInfo.IndexFile, downloadsInfo.CacheControl));
        var taken = await Assert.ThrowsAsync<ConflictException>(() => mounts.SaveAsync(new StaticMountDefinition("other", "/downloads", "/site")));
        Assert.True(taken.HasCode(ErrorCode.StaticMountPrefixConflict));
        var stale = await Assert.ThrowsAsync<ConflictException>(() => mounts.SaveAsync(new StaticMountDefinition("site", "/", "/site") { IfVersion = 5 }));
        Assert.True(stale.HasCode(ErrorCode.DefinitionVersionConflict));
        var invalid = await Assert.ThrowsAsync<MppException>(() => mounts.SaveAsync(new StaticMountDefinition("bad", "/{id}", "/site")));
        Assert.True(invalid.HasCode(ErrorCode.InvalidStaticMount));
        await mounts.DeleteAsync("site");
        await mounts.DeleteAsync("downloads");
        Assert.Empty(await mounts.ListAsync());
        Assert.Equal("<h1>hi</h1>", await Files.ReadTextAsync("/site/index.html"));
    }

    private static async Task<List<Files.FileInfo>> Collect(IAsyncEnumerable<Files.FileInfo> entries)
    {
        var collected = new List<Files.FileInfo>();
        await foreach (var entry in entries)
        {
            collected.Add(entry);
        }
        return collected;
    }

    public sealed class Server : ServerFixture
    {
        protected override IReadOnlyDictionary<string, string> Config => new Dictionary<string, string>
        {
            ["filesMaxReadBytes"] = $"{ReadWindowBytes / (1024 * 1024)}Mb",
        };

        protected override Task SeedAsync() => Client.Project("files_it").CreateAsync();
    }
}
