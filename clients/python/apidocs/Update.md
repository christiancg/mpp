# Update

The changes `update` and `update_by_id` make to single fields. It is immutable: every call returns a new update.

```python
Update().set("status", "sold").copy("oldPrice", "price").increment("meta.views", 1).unset("reservedBy")
```

Every value is computed from the document as it was before the update, so the order of the calls does not matter. A
field is a dotted path such as `meta.views`. Naming the same field twice, or a field and its parent, is refused with
`400-1`.

## is_empty

Whether the update changes nothing. Sending an empty one raises `ValueError`.

## set

Sets a field to a value or to the result of a `MidOps` operation.

Args:
    field: the field
    value: the value, where text is always taken literally and `None` stores a null, or an operation from `MidOps`

## copy

Sets a field to the value of another field. A document without that other field is refused with `400-60`.

## increment

Adds a number to a field, with a missing field counting as 0. A field that holds anything but a number is refused with
`400-60`.

Args:
    field: the field
    by: the finite number to add; a negative one subtracts

## unset

Removes fields. A field the document does not have is ignored.
