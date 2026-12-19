using Mpp.Client.Internal.Linq;
using Xunit;

namespace Mpp.Client.Tests.Linq;

public sealed class EcmaPatternCheckTests
{
    [Theory]
    [InlineData("(?i)abc", "inline options")]
    [InlineData("a(?i:b)c", "inline options")]
    [InlineData("(?-i:b)", "inline options")]
    [InlineData("(?mx)b", "inline options")]
    [InlineData("(?n:b)", "inline options")]
    [InlineData("(?s)b", "inline options")]
    [InlineData("a(?>b+)c", "atomic group")]
    [InlineData("(?'year'\\d{4})", "quote-form named group")]
    [InlineData("(?<open>a)(?<close-open>b)", "balancing group")]
    [InlineData("(?<-open>b)", "balancing group")]
    [InlineData("(?(a)b|c)", "conditional")]
    [InlineData("a(?#note)b", "inline comment")]
    [InlineData("\\Aabc", "anchor \\A")]
    [InlineData("abc\\Z", "anchor \\Z")]
    [InlineData("abc\\z", "anchor \\z")]
    [InlineData("\\Gabc", "anchor \\G")]
    [InlineData("a\\_b", "escape \\_")]
    [InlineData("a\\-b", "escape \\-")]
    [InlineData("\\e", "escape \\e")]
    [InlineData("[a\\_]", "escape \\_")]
    public void EachDotNetOnlyConstructIsRefusedByName(string pattern, string construct)
    {
        var refusal = EcmaPatternCheck.Refusal(pattern);
        Assert.NotNull(refusal);
        Assert.Contains(construct, refusal, System.StringComparison.Ordinal);
    }

    [Theory]
    [InlineData("")]
    [InlineData("^ann\\.")]
    [InlineData("[(?>]")]
    [InlineData("[(?i)]")]
    [InlineData(@"\(\?>")]
    [InlineData(@"\(\?#")]
    [InlineData("[a\\-z]")]
    [InlineData(@"(?<year>\d{4})-\k<year>")]
    [InlineData("(?<=a)b(?<!c)")]
    [InlineData("(?=a)(?!b)(?:c)")]
    [InlineData(@"\p{L}+\P{N}\u{1F600}\u0041\x41\cJ")]
    [InlineData(@"\d\D\w\W\s\S\b\B\f\n\r\t\v\0\1")]
    [InlineData(@"\^\$\\\.\*\+\?\(\)\[\]\{\}\|\/")]
    [InlineData("a(")]
    [InlineData("a(?")]
    [InlineData("(?<name")]
    [InlineData("trailing\\")]
    public void JavaScriptPatternsPass(string pattern)
    {
        Assert.Null(EcmaPatternCheck.Refusal(pattern));
    }
}
