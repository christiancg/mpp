A scope of a paused frame, such as `Local` or `Module`.

@param Name the scope's name
@param VariablesReference the handle `VariablesAsync` takes
@param Expensive whether listing it is costly

## DebugScope(string, int, bool)
Creates the scope.

@param Name the scope's name
@param VariablesReference the handle `VariablesAsync` takes
@param Expensive whether listing it is costly

## Expensive
Whether listing the scope is costly, so a debugger shows it collapsed.

## Name
The scope's name.

## VariablesReference
The handle `DebugSession.VariablesAsync` takes; it is valid only while the run stays paused.
