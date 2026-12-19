# FieldCondition

A condition under construction on one field, returned by `field(name)`. `<`, `<=`, `>` and `>=` are aliases of
`lt`, `lte`, `gt` and `gte`; equality is `eq`/`ne` only.

## field

The field's path.

## eq

Matches the documents whose field equals the value; `None` matches a missing or null field.

## ne

Matches the documents whose field differs from the value.

## gt

Matches the documents whose field is greater than the value.

## gte

Matches the documents whose field is greater than or equal to the value.

## lt

Matches the documents whose field is smaller than the value.

## lte

Matches the documents whose field is smaller than or equal to the value.

## in_

Matches the documents whose field equals one of the values.

## not_in

Matches the documents whose field equals none of the values.

## contains

Matches the documents whose text field contains the value.

## regex

Matches the documents whose text field matches the pattern, or that hold an array with a text element that does. The
pattern is JavaScript (ECMA-262) syntax with Unicode mode always on, not Python `re` syntax, and it is unanchored
unless it anchors itself. `flags` is any of `i`, `m` and `s`, each at most once; without `i` the match is
case-sensitive.

## text

Matches the documents whose text field contains the query's words, compared without case or diacritics. `match` is
`TextMatch.ALL` (the server's default), `TextMatch.ANY` or `TextMatch.PHRASE`; `prefix=True` lets each query word match
any word that starts with it.
