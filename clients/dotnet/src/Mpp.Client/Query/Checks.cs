using System;

namespace Mpp.Client.Query;

internal static class Checks
{
    public static T NotNull<T>(T? value, string name)
        where T : class =>
        value ?? throw new ArgumentNullException(name);

    public static string Text(string? value, string name)
    {
        ArgumentException.ThrowIfNullOrEmpty(value, name);
        return value;
    }

    public static Document RawStep(Document? step, string name)
    {
        var checkedStep = NotNull(step, name);
        return checkedStep.GetString("type") is not null
            ? checkedStep
            : throw new ArgumentException("a raw step needs a string \"type\"", name);
    }
}
