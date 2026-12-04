using System;
using Mpp.Client.Protocol;

namespace Mpp.Client.Errors;

public sealed class DebugSessionEndedException : MppException
{
    public DebugSessionEndedException()
    {
    }

    public DebugSessionEndedException(string message)
        : base(message)
    {
    }

    public DebugSessionEndedException(string message, Exception? innerException)
        : base(message, innerException)
    {
    }

    public DebugSessionEndedException(string message, string? rawCode, Status? status, string? operation, Exception? innerException = null)
        : base(message, rawCode, status, operation, innerException)
    {
    }
}
