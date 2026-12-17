# Update

The changes `update` and `updateById` make to a document. It is immutable: start with any of its methods and chain the
rest, each returning a new instance. Every computation and copy reads the document as it was before the update, so the
order never matters. Field names are dotted paths; no two changes may touch the same field, or a field and its parent.

## assignments

The fields to write.

## removals

The fields to remove.

## set

Adds or replaces a field. In arithmetic, a field the document doesn't have counts as 0, except in `min`, `max` and
`avg`, which ignore it.

@param field the field to write
@param value the value, `null` included, or a computation built with `MidOps`; `undefined` is refused
@returns a new update with the change added

## copy

Writes a copy of another field. The update is refused with `400-60` when the document doesn't have that field.

@param field the field to write
@param fromField the field to read
@returns a new update with the change added

## increment

Adds a number to a field, which starts at 0 when the document doesn't have it. Don't resend it blindly after a lost
connection or an unknown outcome: it may already have been applied.

@param field the field to add to
@param by the number to add; negative to subtract
@returns a new update with the change added

## unset

Removes fields. One the document doesn't have is not an error.

@param fields the fields to remove; at least one
@returns a new update with the change added
