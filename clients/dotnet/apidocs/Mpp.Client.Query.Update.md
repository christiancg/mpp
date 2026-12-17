The field changes of `Collection<T>.UpdateAsync` and `UpdateByIdAsync`. Immutable: every call returns a new update.

Start from `Update.Empty`. Fields are names or dotted paths, and `_id` can be read but never changed. Every change reads
the document as it was before the update, so their order never matters.

## Copy(string, string)
Sets a field to the value of another one. A document without the source field refuses the update with `400-60`.

@param field the field to set
@param fromField the field to read
@returns a new update with the change added

## Increment(string, double)
Adds a number to a field, short for `Set(field, MidOps.Sum(field, by))`. A missing field counts as `0`.

@param field the field to add to
@param by the amount, negative to subtract
@returns a new update with the change added

## Set(string, object)
Sets a field to a value, or to the result of a `MidOps` operation computed from the document.

A value is mapped when the update is sent, like a saved document's fields, with the collection's JSON options. `null`
stores `null`.

@param field the field to set
@param value the value, or an operation built with `MidOps`
@returns a new update with the change added

## Unset(string[])
Removes fields. One the document does not have is not an error.

@param fields the fields to remove, at least one
@returns a new update with the change added

## Empty
An update without changes, the start of every other one. Sending it as it is is refused.
