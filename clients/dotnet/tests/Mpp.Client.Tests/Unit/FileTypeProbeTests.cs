using System;
using System.IO;
using Mpp.Client.Internal;
using Xunit;

namespace Mpp.Client.Tests.Unit;

public sealed class FileTypeProbeTests : IDisposable
{
    private readonly DirectoryInfo _local = Directory.CreateTempSubdirectory("mpp-probe-");

    public void Dispose() => _local.Delete(true);

    [Fact]
    public void TheFileTypeBitsDecide()
    {
        var file = Touch("a.txt");
        Assert.True(new FileTypeProbe(_ => 0x81A4).IsRegularFile(file));
        Assert.False(new FileTypeProbe(_ => 0x11A4).IsRegularFile(file));
        Assert.False(new FileTypeProbe(_ => null).IsRegularFile(file));
    }

    [Fact]
    public void AMissingNativeLibraryCountsEveryFileAsRegularAndIsNotAskedAgain()
    {
        AssertFallsBackOn(new DllNotFoundException());
    }

    [Fact]
    public void AMissingNativeEntryPointCountsEveryFileAsRegularAndIsNotAskedAgain()
    {
        AssertFallsBackOn(new EntryPointNotFoundException());
    }

    [Fact]
    public void AnyOtherFailureIsNotSwallowed()
    {
        var probe = new FileTypeProbe(_ => throw new InvalidOperationException("boom"));
        Assert.Throws<InvalidOperationException>(() => probe.IsRegularFile(Touch("a.txt")));
    }

    private void AssertFallsBackOn(Exception missing)
    {
        var calls = 0;
        var probe = new FileTypeProbe(_ =>
        {
            calls++;
            throw missing;
        });
        Assert.True(probe.IsRegularFile(Touch("a.txt")));
        Assert.True(probe.IsRegularFile(Touch("b.txt")));
        Assert.Equal(1, calls);
    }

    private FileInfo Touch(string name)
    {
        var path = Path.Combine(_local.FullName, name);
        File.WriteAllText(path, name);
        return new FileInfo(path);
    }
}
