using System.Collections.Generic;

namespace Mpp.Client.Debugging;

public sealed record BreakpointPlacement(int Id, int Line, bool Verified, string? Message);

public sealed record BreakpointsSet(
    string ProcedureName,
    long Version,
    string? SourceHash,
    IReadOnlyList<BreakpointPlacement> Breakpoints,
    IReadOnlyList<string> Nodes);

public sealed record ScriptBreakpointsSet(
    string ScriptHash,
    IReadOnlyList<BreakpointPlacement> Breakpoints,
    IReadOnlyList<string> Nodes);

public sealed record DebugStackFrame(int Id, string Name, string Module, int Line, int Column, string? SourceHash);

public sealed record DebugStackTrace(IReadOnlyList<DebugStackFrame> Frames, int TotalFrames);

public sealed record DebugScope(string Name, int VariablesReference, bool Expensive);

public sealed record DebugVariable(
    string Name,
    string Value,
    string Type,
    int VariablesReference,
    int NamedVariables,
    int IndexedVariables);

public sealed record DebugEvaluation(string Value, string ValueType, int VariablesReference, int IndexedVariables);

public sealed record DebugSource(string Module, string Source, string? SourceHash);
