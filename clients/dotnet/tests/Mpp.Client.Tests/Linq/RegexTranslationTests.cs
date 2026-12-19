using System;
using System.Diagnostics.CodeAnalysis;
using System.Globalization;
using System.Text.RegularExpressions;
using Mpp.Client.Tests.Support;
using Xunit;
using static Mpp.Client.Query.Filters;

namespace Mpp.Client.Tests.Linq;

[SuppressMessage("Performance", "SYSLIB1045")]
public sealed class RegexTranslationTests
{
    private readonly LinqHarness _harness = new();

    [Fact]
    public void RegexIsMatchMapsItsOptionsToFlags()
    {
        Assert.Equal(Field("name").Regex("^an"), _harness.Filter(o => Regex.IsMatch(o.Name!, "^an")));
        Assert.Equal(Field("name").Regex("^an", "i"), _harness.Filter(o => Regex.IsMatch(o.Name!, "^an", RegexOptions.IgnoreCase)));
        Assert.Equal(Field("name").Regex("^an"), _harness.Filter(o => Regex.IsMatch(o.Name!, "^an", RegexOptions.ECMAScript)));
        Assert.Equal(Field("name").Regex("^an", "i"), _harness.Filter(o => Regex.IsMatch(o.Name!, "^an", RegexOptions.ECMAScript | RegexOptions.IgnoreCase)));
        Assert.Equal(Field("name").Regex("^an", "m"), _harness.Filter(o => Regex.IsMatch(o.Name!, "^an", RegexOptions.Multiline)));
        Assert.Equal(Field("name").Regex("a.b", "s"), _harness.Filter(o => Regex.IsMatch(o.Name!, "a.b", RegexOptions.Singleline)));
        Assert.Equal(
            Field("name").Regex("a", "ims"),
            _harness.Filter(o => Regex.IsMatch(o.Name!, "a", RegexOptions.Singleline | RegexOptions.IgnoreCase | RegexOptions.Multiline)));
        Assert.Equal(Field("name").Regex("^an"), _harness.Filter(o => Regex.IsMatch(o.Name!, "^an", RegexOptions.None)));
    }

    [Fact]
    public void ACapturedPatternIsAConstantAndANegationIsANor()
    {
        var captured = new { Pattern = "^(?<word>an)", Options = RegexOptions.IgnoreCase };
        Assert.Equal(Field("name").Regex(captured.Pattern, "i"), _harness.Filter(o => Regex.IsMatch(o.Name!, captured.Pattern, captured.Options)));
        Assert.Equal(Nor(Field("name").Regex("x")), _harness.Filter(o => !Regex.IsMatch(o.Name!, "x")));
        Assert.Equal(
            And(Field("status").Eq("new"), Field("name").Regex("x")),
            _harness.Filter(o => o.Status == "new" && Regex.IsMatch(o.Name!, "x")));
    }

    [Fact]
    public void OrdinalStartsWithAndEndsWithBecomeEscapedRegexes()
    {
        Assert.Equal(Field("name").Regex("^an"), _harness.Filter(o => o.Name!.StartsWith("an", StringComparison.Ordinal)));
        Assert.Equal(Field("name").Regex("an$"), _harness.Filter(o => o.Name!.EndsWith("an", StringComparison.Ordinal)));
        Assert.Equal(
            Field("name").Regex(@"^\^\$\\\.\*\+\?\(\)\[\]\{\}\|\/-_,é"),
            _harness.Filter(o => o.Name!.StartsWith("^$\\.*+?()[]{}|/-_,é", StringComparison.Ordinal)));
        Assert.Equal(Field("name").Regex("a\\.b$"), _harness.Filter(o => o.Name!.EndsWith("a.b", StringComparison.Ordinal)));
        Assert.Equal(Field("name").Regex("^\\."), _harness.Filter(o => o.Name!.StartsWith('.')));
        Assert.Equal(Field("name").Regex("z$"), _harness.Filter(o => o.Name!.EndsWith('z')));
        Assert.Equal(Field("name").Regex("^"), _harness.Filter(o => o.Name!.StartsWith(string.Empty, StringComparison.Ordinal)));
    }

    [Fact]
    public void RefusedOptionsAreNamed()
    {
        Refused(() => _harness.Filter(o => Regex.IsMatch(o.Name!, "a", RegexOptions.IgnorePatternWhitespace)), "IgnorePatternWhitespace");
        Refused(() => _harness.Filter(o => Regex.IsMatch(o.Name!, "a", RegexOptions.ExplicitCapture)), "ExplicitCapture");
        Refused(() => _harness.Filter(o => Regex.IsMatch(o.Name!, "a", RegexOptions.RightToLeft)), "RightToLeft");
        Refused(() => _harness.Filter(o => Regex.IsMatch(o.Name!, "a", RegexOptions.NonBacktracking)), "NonBacktracking");
        Refused(() => _harness.Filter(o => Regex.IsMatch(o.Name!, "a", RegexOptions.CultureInvariant | RegexOptions.IgnoreCase)), "CultureInvariant");
        Refused(() => _harness.Filter(o => Regex.IsMatch(o.Name!, "a", RegexOptions.None, TimeSpan.FromSeconds(1))), "Regex.IsMatch");
    }

    [Fact]
    public void ANonConstantPatternAndAnInstanceCallAreRefused()
    {
        Refused(() => _harness.Filter(o => Regex.IsMatch(o.Name!, o.Status!)), "known before the query runs");
        string? missing = null;
        Refused(() => _harness.Filter(o => Regex.IsMatch(o.Name!, missing!)), "pattern must be a string");
        var regex = new Regex("^an");
        Refused(() => _harness.Filter(o => regex.IsMatch(o.Name!)), "Regex instance");
        Refused(() => _harness.Filter(o => Regex.IsMatch("text", "a")), "stored member");
    }

    [Fact]
    public void DotNetOnlyPatternSyntaxIsRefusedBeforeSending()
    {
        Refused(() => _harness.Filter(o => Regex.IsMatch(o.Name!, "(?i)an")), "inline options");
        Refused(() => _harness.Filter(o => Regex.IsMatch(o.Name!, "\\Aan")), "anchor \\A");
        Assert.Empty(_harness.Channel.Requests);
    }

    [Fact]
    public void NonOrdinalAffixesAreRefused()
    {
        Refused(() => _harness.Filter(o => o.Name!.StartsWith("an", StringComparison.CurrentCulture)), "StartsWith runs with StringComparison.Ordinal");
        Refused(() => _harness.Filter(o => o.Name!.EndsWith("an", StringComparison.OrdinalIgnoreCase)), "EndsWith runs with StringComparison.Ordinal");
        Refused(() => _harness.Filter(o => o.Name!.EndsWith("an", false, CultureInfo.InvariantCulture)), "EndsWith runs with StringComparison.Ordinal");
        Refused(() => _harness.Filter(o => o.Name!.StartsWith("an")), "compares by culture");
        string? missing = null;
        Refused(() => _harness.Filter(o => o.Name!.StartsWith(missing!, StringComparison.Ordinal)), "operand must be a string");
        Refused(() => _harness.Filter(o => "abc".StartsWith(o.Name!, StringComparison.Ordinal)), "stored member");
    }

    private static void Refused(Func<object?> action, string reason)
    {
        var error = Assert.Throws<NotSupportedException>(action);
        Assert.StartsWith("MPP cannot translate", error.Message, StringComparison.Ordinal);
        Assert.Contains(reason, error.Message, StringComparison.Ordinal);
    }
}
