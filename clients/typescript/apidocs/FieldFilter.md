# FieldFilter

A comparison of one field with a value. Built by `FieldCondition`.

## kind

Always `"field"`.

## operator

The comparison.

## field

The field path.

## value

The operand, encoded when the query runs.

## flags

The `REGEX` flags, any of `i`, `m` and `s`; absent when none are set.

## match

How a `TEXT` query's words must appear; absent for the server's default, `ALL`.

## prefix

Whether each `TEXT` query word matches any word that starts with it; absent for the server's default, `false`.
