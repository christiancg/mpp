The fields an `update` or `updateById` sets and removes. Start with `Update.create()` and chain changes: an update is
immutable, so every call returns a new one. Every computed value reads the document as it was before the update, so
the order of the calls never matters.

```java
orders.updateById("o-1", Update.create()
        .set("status", "sold")
        .copy("oldPrice", "price")
        .set("stock", MidOps.subtract("stock", 1))
        .increment("meta.views", 1)
        .unset("reservedBy"));
```

## create()

@return an update without changes, which cannot be sent until it has one

## set(String, Object)

Sets a field to a value. Text is stored as it is, never read as a field path; a `MidOperation` is computed.

@param field the field to write, dotted for a nested one
@param value the value, mapped like a field of a saved document, or null
@return the update with this change

## set(String, MidOperation)

Sets a field to a value computed from the document. In arithmetic a missing field counts as 0; a field that is not a
number makes the server refuse the update with `400-60`.

@param field the field to write, dotted for a nested one
@param operation computes its value; null stores a null
@return the update with this change

## copy(String, String)

Sets a field to what another one holds. A document without that other field makes the server refuse the update with
`400-60`.

@param field the field to write, dotted for a nested one
@param fromField the field to read
@return the update with this change

## increment(String, Number)

Adds to a field, short for `set(field, MidOps.sum(field, by))`. A missing field counts as 0.

@param field the field to add to, dotted for a nested one
@param by how much to add, negative to subtract
@return the update with this change

## unset(String...)

Removes fields. One the document does not have is ignored.

@param fields the fields to remove, dotted for nested ones
@return the update with this change

## assignments()

@return the fields to write, in the order they were added

## removals()

@return the fields to remove, in the order they were added

## isEmpty()

@return `true` when there is nothing to set or remove
