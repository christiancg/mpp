A variable, property or array element of a paused run.

@param Name its name or index
@param Value its value, rendered as text
@param Type its type, such as `number` or `Array`
@param VariablesReference the handle of its children, 0 when it has none
@param NamedVariables how many named children it has
@param IndexedVariables how many indexed children it has

## DebugVariable(string, string, string, int, int, int)
Creates the variable.

@param Name its name or index
@param Value its value as text
@param Type its type
@param VariablesReference the handle of its children
@param NamedVariables how many named children it has
@param IndexedVariables how many indexed children it has

## IndexedVariables
How many indexed children the value has, for paging with `VariablesOptions`.

## Name
The variable's name, or the element's index.

## NamedVariables
How many named children the value has.

## Type
The value's type, such as `number`, `string`, `object` or `Array`.

## Value
The value, rendered as text.

## VariablesReference
The handle `DebugSession.VariablesAsync` takes to list its children, or 0 for a primitive.
