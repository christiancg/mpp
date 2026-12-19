using System;
using System.Threading.Tasks;
using Mpp.Client.Internal;
using Mpp.Client.Query;
using Mpp.Client.Tests.Support;
using Xunit;
using static Mpp.Client.Query.Filters;

namespace Mpp.Client.Tests.Unit.Query;

public sealed class TextSearchFilterTests
{
    private readonly Recorder _recorder = new();

    [Theory]
    [InlineData(null, "{\"fieldOperatorType\":\"REGEX\",\"field\":\"email\",\"value\":\"^ann\\\\.\"}")]
    [InlineData("ims", "{\"fieldOperatorType\":\"REGEX\",\"field\":\"email\",\"value\":\"^ann\\\\.\",\"flags\":\"ims\"}")]
    public async Task RegexSendsFlagsOnlyWhenSet(string? flags, string expected)
    {
        Assert.Equal(expected, await Sent(Field("email").Regex("^ann\\.", flags)));
    }

    [Fact]
    public async Task AnEmptyPatternIsSent()
    {
        Assert.Equal("{\"fieldOperatorType\":\"REGEX\",\"field\":\"a\",\"value\":\"\"}", await Sent(Field("a").Regex("")));
    }

    [Theory]
    [InlineData(null, false, "{\"fieldOperatorType\":\"TEXT\",\"field\":\"title\",\"value\":\"red shoe\"}")]
    [InlineData(TextMatch.All, true, "{\"fieldOperatorType\":\"TEXT\",\"field\":\"title\",\"value\":\"red shoe\",\"match\":\"ALL\",\"prefix\":true}")]
    [InlineData(TextMatch.Any, false, "{\"fieldOperatorType\":\"TEXT\",\"field\":\"title\",\"value\":\"red shoe\",\"match\":\"ANY\"}")]
    [InlineData(TextMatch.Phrase, false, "{\"fieldOperatorType\":\"TEXT\",\"field\":\"title\",\"value\":\"red shoe\",\"match\":\"PHRASE\"}")]
    [InlineData(null, true, "{\"fieldOperatorType\":\"TEXT\",\"field\":\"title\",\"value\":\"red shoe\",\"prefix\":true}")]
    public async Task TextSendsMatchAndPrefixOnlyWhenSet(TextMatch? match, bool prefix, string expected)
    {
        Assert.Equal(expected, await Sent(Field("title").Text("red shoe", match, prefix)));
    }

    [Fact]
    public void TheBuildersRefuseANullOperandAndCompareByValue()
    {
        Assert.Throws<ArgumentNullException>(() => Field("a").Regex(null!));
        Assert.Throws<ArgumentNullException>(() => Field("a").Text(null!));
        Assert.Equal(new RegexFilter("a", "x", "i"), Field("a").Regex("x", "i"));
        Assert.NotEqual(Field("a").Regex("x"), Field("a").Regex("x", "i"));
        Assert.Equal(new TextFilter("a", "x", TextMatch.Any, Prefix: true), Field("a").Text("x", TextMatch.Any, prefix: true));
        Assert.NotEqual(Field("a").Text("x"), Field("a").Text("x", TextMatch.All));
        Assert.Throws<ArgumentOutOfRangeException>(() => WireNames.Of((TextMatch)9));
    }

    private async Task<string> Sent(Filter filter)
    {
        await _recorder.Orders.Query().Filter(filter).ToListAsync();
        return _recorder.Channel.Last["aggregationSteps"]![0]!["operator"]!.ToJsonString();
    }
}
