using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.Json.Nodes;
using System.Threading.Tasks;
using Mpp.Client.Errors;
using Mpp.Client.Files;
using Mpp.Client.Tests.Support;
using Xunit;

namespace Mpp.Client.Tests.Unit;

public sealed class DirectoryUploadTests : IDisposable
{
    private readonly Recorder _recorder = new();
    private readonly DirectoryInfo _local = Directory.CreateTempSubdirectory("mpp-upload-");

    private ProjectFiles Files => _recorder.Shop.Files();

    public void Dispose() => _local.Delete(true);

    [Fact]
    public async Task DirectoriesAreCreatedInOrderBeforeEveryFileIsUploadedInOrder()
    {
        Write("b.txt", "b");
        Write("a/x.txt", "x");
        Write("a/y/z.bin", "z");
        Write(".hidden", "h");
        Directory.CreateDirectory(Path.Combine(_local.FullName, "empty"));
        var result = await Files.UploadDirectoryAsync(_local.FullName, "site/");
        Assert.Equal(new DirectoryUploadResult(4, 0), result);
        Assert.Equal(["/site", "/site/a", "/site/a/y", "/site/empty"], PathsOf("MAKE_DIRECTORY"));
        Assert.All(Sent("MAKE_DIRECTORY"), request => Assert.True(request["createParents"]!.GetValue<bool>()));
        Assert.Equal(["/site/.hidden", "/site/a/x.txt", "/site/a/y/z.bin", "/site/b.txt"], Sent("MOVE_FILE").Select(request => Text(request, "to")));
        Assert.All(Sent("MOVE_FILE"), request => Assert.True(request["overwrite"]!.GetValue<bool>()));
        Assert.Equal(["h", "x", "z", "b"], Sent("WRITE_FILE").Select(request => Encoding.UTF8.GetString(Convert.FromBase64String(Text(request, "content")))));
        var types = _recorder.Channel.Requests.Select(request => Text(request, "type")).ToList();
        Assert.Equal(4, types.FindLastIndex(type => type == "MAKE_DIRECTORY") + 1);
        Assert.Equal(["WRITE_FILE", "MOVE_FILE"], types.Skip(4).Take(2));
        Assert.DoesNotContain("LIST_FILES", types);
    }

    [Fact]
    public async Task TheRemoteDirectoryIsNormalizedAndTheRootTakesNoExtraSlash()
    {
        Write("f.txt", "f");
        await Files.UploadDirectoryAsync(_local.FullName, "/");
        Assert.Equal(["/"], PathsOf("MAKE_DIRECTORY"));
        Assert.Equal(["/f.txt"], Sent("MOVE_FILE").Select(request => Text(request, "to")));
        _recorder.Channel.Requests.Clear();
        await Files.UploadDirectoryAsync(_local.FullName, "//site//", new DirectoryUploadOptions());
        Assert.Equal(["/site"], PathsOf("MAKE_DIRECTORY"));
        Assert.Equal(["/site/f.txt"], Sent("MOVE_FILE").Select(request => Text(request, "to")));
        _recorder.Channel.Requests.Clear();
        await Files.UploadDirectoryAsync(_local.FullName, string.Empty);
        await Files.UploadDirectoryAsync(_local.FullName, "./x/../y");
        await Files.UploadDirectoryAsync(_local.FullName, "/x/..");
        await Files.UploadDirectoryAsync(_local.FullName, "../../up/./a/..");
        Assert.Equal(["/", "/y", "/", "/../../up"], PathsOf("MAKE_DIRECTORY"));
        Assert.Equal("/y/f.txt", Text(Sent("MOVE_FILE").ElementAt(1), "to"));
    }

    [Fact]
    public async Task ALocalPathThatIsNoDirectoryFailsBeforeAnyRequest()
    {
        var file = Write("plain.txt", "p");
        await Assert.ThrowsAsync<ArgumentException>(() => Files.UploadDirectoryAsync(file, "/r"));
        await Assert.ThrowsAsync<ArgumentException>(() => Files.UploadDirectoryAsync(Path.Combine(_local.FullName, "missing"), "/r"));
        await Assert.ThrowsAsync<ArgumentException>(() => Files.UploadDirectoryAsync(string.Empty, "/r"));
        await Assert.ThrowsAsync<ArgumentNullException>(() => Files.UploadDirectoryAsync(_local.FullName, null!));
        Assert.Empty(_recorder.Channel.Requests);
    }

    [Fact]
    public async Task DeleteExtraDeletesOnlyTheTopMostExtrasAndSumsTheirCounts()
    {
        Write("a.txt", "a");
        Write("keep/k.txt", "k");
        var pages = new Queue<JsonObject>([
            Page("/r/zzz", ("/r/a.txt", "FILE"), ("/r/extra", "DIRECTORY"), ("/r/extra-file.txt", "FILE"), ("/r/zzz", "FILE")),
            Page(null, ("/r/extra/inner.txt", "FILE"), ("/r/extra/deep", "DIRECTORY"), ("/r/keep", "DIRECTORY"), ("/r/keep/old.txt", "FILE"), ("/elsewhere", "FILE"), ("/r/", "DIRECTORY")),
        ]);
        var deletions = new Dictionary<string, long> { ["/r/extra"] = 3, ["/r/extra-file.txt"] = 1, ["/r/zzz"] = 1, ["/r/keep/old.txt"] = 1 };
        _recorder.Channel.Replies = request => Text(request, "type") switch
        {
            "LIST_FILES" => RecordingChannel.Ok(request, pages.Dequeue()),
            "DELETE_FILE" => RecordingChannel.Ok(request, new JsonObject { ["deletedCount"] = deletions[Text(request, "path")] }),
            _ => RecordingChannel.Ok(request),
        };
        var result = await Files.UploadDirectoryAsync(_local.FullName, "/r", new DirectoryUploadOptions { DeleteExtra = true });
        Assert.Equal(new DirectoryUploadResult(2, 6), result);
        var lists = Sent("LIST_FILES").ToList();
        Assert.Equal(2, lists.Count);
        Assert.All(lists, request => Assert.Equal(("/r", true), (Text(request, "path"), request["recursive"]!.GetValue<bool>())));
        Assert.Equal("/r/zzz", Text(lists[1], "after"));
        var deletes = Sent("DELETE_FILE").Select(request => (Text(request, "path"), request["recursive"]!.GetValue<bool>()));
        Assert.Equal([("/r/extra", true), ("/r/extra-file.txt", false), ("/r/keep/old.txt", false), ("/r/zzz", false)], deletes);
        Assert.Equal("MOVE_FILE", Text(_recorder.Channel.Requests[Index("LIST_FILES") - 1], "type"));
    }

    [Fact]
    public async Task DeleteExtraMatchesTheListingAfterADotDotIsResolved()
    {
        Write("keep.txt", "k");
        _recorder.Channel.Replies = request => Text(request, "type") switch
        {
            "LIST_FILES" => RecordingChannel.Ok(request, Page(null, ("/site/keep.txt", "FILE"), ("/site/old.txt", "FILE"))),
            "DELETE_FILE" => RecordingChannel.Ok(request, new JsonObject { ["deletedCount"] = 1 }),
            _ => RecordingChannel.Ok(request),
        };
        var result = await Files.UploadDirectoryAsync(_local.FullName, "/tmp/../site/.", new DirectoryUploadOptions { DeleteExtra = true });
        Assert.Equal(new DirectoryUploadResult(1, 1), result);
        Assert.Equal(["/site"], PathsOf("LIST_FILES"));
        Assert.Equal(["/site/old.txt"], PathsOf("DELETE_FILE"));
        Assert.Equal(["/site/keep.txt"], Sent("MOVE_FILE").Select(request => Text(request, "to")));
    }

    [Fact]
    public async Task LinksToDirectoriesBrokenLinksAndPipesAreSkippedAndALinkToAFileIsUploaded()
    {
        if (OperatingSystem.IsWindows())
        {
            return;
        }
        var outside = Directory.CreateTempSubdirectory("mpp-outside-");
        try
        {
            await File.WriteAllTextAsync(Path.Combine(outside.FullName, "target.txt"), "linked");
            Directory.CreateSymbolicLink(Path.Combine(_local.FullName, "loop"), _local.FullName);
            Directory.CreateSymbolicLink(Path.Combine(_local.FullName, "away"), outside.FullName);
            File.CreateSymbolicLink(Path.Combine(_local.FullName, "file-link.txt"), Path.Combine(outside.FullName, "target.txt"));
            File.CreateSymbolicLink(Path.Combine(_local.FullName, "broken.txt"), Path.Combine(outside.FullName, "missing.txt"));
            Write("real.txt", "r");
            using (var mkfifo = Process.Start("mkfifo", Path.Combine(_local.FullName, "pipe")))
            {
                await mkfifo.WaitForExitAsync();
                Assert.Equal(0, mkfifo.ExitCode);
            }
            var result = await Files.UploadDirectoryAsync(_local.FullName, "/l");
            Assert.Equal(2, result.UploadedCount);
            Assert.Equal(["/l"], PathsOf("MAKE_DIRECTORY"));
            Assert.Equal(["/l/file-link.txt", "/l/real.txt"], Sent("MOVE_FILE").Select(request => Text(request, "to")));
            Assert.Equal("linked", Encoding.UTF8.GetString(Convert.FromBase64String(Text(Sent("WRITE_FILE").First(), "content"))));
        }
        finally
        {
            outside.Delete(true);
        }
    }

    [Fact]
    public async Task TheFirstFailedFileStopsTheUpload()
    {
        Write("1.txt", "1");
        Write("2.txt", "2");
        _recorder.Channel.Replies = request => Text(request, "type") == "MOVE_FILE"
            ? RecordingChannel.Error(request, "ERROR", "409-21")
            : RecordingChannel.Ok(request);
        var error = await Assert.ThrowsAsync<ConflictException>(() =>
            Files.UploadDirectoryAsync(_local.FullName, "/s", new DirectoryUploadOptions { DeleteExtra = true }));
        Assert.Equal(ErrorCode.FileKindMismatch, error.Code);
        Assert.Equal(["MAKE_DIRECTORY", "WRITE_FILE", "MOVE_FILE", "DELETE_FILE"], _recorder.Channel.Requests.Select(request => Text(request, "type")));
        Assert.StartsWith("/s/.1.txt.upload-", Text(_recorder.Channel.Last, "path"), StringComparison.Ordinal);
    }

    private static JsonObject Page(string? next, params (string Path, string Kind)[] entries) => new()
    {
        ["entries"] = new JsonArray([.. entries.Select<(string Path, string Kind), JsonNode>(entry => new JsonObject
        {
            ["path"] = entry.Path,
            ["kind"] = entry.Kind,
            ["sizeBytes"] = 1,
            ["version"] = "1",
            ["updatedAt"] = 1,
        })]),
        ["next"] = next,
    };

    private static string Text(JsonObject request, string field) => request[field]!.GetValue<string>();

    private string Write(string relative, string content)
    {
        var path = Path.Combine(_local.FullName, relative);
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        File.WriteAllText(path, content);
        return path;
    }

    private IEnumerable<JsonObject> Sent(string type) => _recorder.Channel.Requests.Where(request => Text(request, "type") == type);

    private IEnumerable<string> PathsOf(string type) => Sent(type).Select(request => Text(request, "path"));

    private int Index(string type) => _recorder.Channel.Requests.FindIndex(request => Text(request, "type") == type);
}
