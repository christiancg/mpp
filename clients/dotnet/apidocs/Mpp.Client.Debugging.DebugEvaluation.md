The value of an expression evaluated in a paused frame.

@param Value the value, rendered as text
@param ValueType its type
@param VariablesReference the handle of its children, 0 when it has none
@param IndexedVariables how many indexed children it has

## DebugEvaluation(string, string, int, int)
Creates the result.

@param Value the value as text
@param ValueType its type
@param VariablesReference the handle of its children
@param IndexedVariables how many indexed children it has

## IndexedVariables
How many indexed children the value has.

## Value
The value, rendered as text.

## ValueType
The value's type, such as `number` or `object`.

## VariablesReference
The handle `DebugSession.VariablesAsync` takes to expand the value, or 0 for a primitive.
