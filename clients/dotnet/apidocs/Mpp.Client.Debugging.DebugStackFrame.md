One frame of a paused run's stack, innermost first.

@param Id the handle `ScopesAsync` and `EvaluateAsync` take
@param Name the function's name
@param Module the module the frame runs in
@param Line the 1-based line
@param Column the 1-based column
@param SourceHash the SHA-256 of the module's source, or null

## DebugStackFrame(int, string, string, int, int, string)
Creates the frame.

@param Id the frame's handle
@param Name the function's name
@param Module the module the frame runs in
@param Line the 1-based line
@param Column the 1-based column
@param SourceHash the hash of the module's source, or null

## Column
The 1-based column.

## Id
The handle `DebugSession.ScopesAsync` and `DebugSession.EvaluateAsync` take; it is valid only while the run stays paused.

## Line
The 1-based line.

## Module
The module the frame runs in, such as `procedures/pricing`; `DebugSession.SourceAsync` returns its source.

## Name
The function's name, `main` for the top level of a procedure.

## SourceHash
The SHA-256 (hex) of the module's source, or null.
