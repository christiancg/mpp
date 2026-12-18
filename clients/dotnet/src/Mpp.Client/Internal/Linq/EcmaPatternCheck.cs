namespace Mpp.Client.Internal.Linq;

internal static class EcmaPatternCheck
{
    public const string SyntaxCharacters = @"^$\.*+?()[]{}|/";
    private const string Escapes = "dDwWsSbBfnrtv0cxupPk123456789";
    private const string DotNetAnchors = "AZzG";
    private const string InlineOptions = "imnsx-";

    public static string? Refusal(string pattern)
    {
        var inClass = false;
        for (var index = 0; index < pattern.Length; index++)
        {
            string? refusal = null;
            switch (pattern[index])
            {
                case '\\':
                    index++;
                    refusal = index < pattern.Length ? EscapeRefusal(pattern[index], inClass) : null;
                    break;
                case var character when inClass:
                    inClass = character != ']';
                    break;
                case '[':
                    inClass = true;
                    break;
                case '(':
                    refusal = GroupRefusal(pattern, index);
                    break;
            }
            if (refusal is not null)
            {
                return refusal;
            }
        }
        return null;
    }

    private static string? EscapeRefusal(char escaped, bool inClass)
    {
        if (!inClass && DotNetAnchors.Contains(escaped))
        {
            return $"the .NET anchor \\{escaped} has no JavaScript equivalent";
        }
        return Escapes.Contains(escaped) || SyntaxCharacters.Contains(escaped) || (inClass && escaped == '-')
            ? null
            : $"the escape \\{escaped} is not valid in a JavaScript Unicode-mode pattern";
    }

    private static string? GroupRefusal(string pattern, int open)
    {
        if (At(pattern, open + 1) != '?')
        {
            return null;
        }
        var kind = At(pattern, open + 2);
        return kind switch
        {
            '>' => "the atomic group (?>...) is .NET-only",
            '\'' => "the quote-form named group (?'name'...) is .NET-only; use (?<name>...)",
            '(' => "the conditional (?(...)...) is .NET-only",
            '#' => "the inline comment (?#...) is .NET-only",
            '<' => BalancingRefusal(pattern, open + 3),
            _ when InlineOptions.Contains(kind) => "the inline options (?imnsx-imnsx) are .NET-only; use RegexOptions",
            _ => null,
        };
    }

    private static string? BalancingRefusal(string pattern, int nameStart)
    {
        var close = pattern.IndexOf('>', nameStart);
        var name = close < 0 ? pattern[nameStart..] : pattern[nameStart..close];
        return name is [not ('=' or '!'), ..] && name.Contains('-') ? "the balancing group (?<a-b>...) is .NET-only" : null;
    }

    private static char At(string pattern, int index) => index < pattern.Length ? pattern[index] : '\0';
}
