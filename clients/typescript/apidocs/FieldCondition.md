# FieldCondition

A field path waiting for a comparison. Obtained from `field(name)`. String values compare
without case, except on `_id`.

## field

The field path.

## eq

@param value the value to equal; `null` matches null and missing fields
@returns an `EQUALS` filter

## ne

@param value the value to differ from
@returns a `NOT_EQUALS` filter

## gt

@param value the exclusive lower bound
@returns a `GREATER_THAN` filter

## gte

@param value the inclusive lower bound
@returns a `GREATER_THAN_EQUALS` filter

## lt

@param value the exclusive upper bound
@returns a `SMALLER_THAN` filter

## lte

@param value the inclusive upper bound
@returns a `SMALLER_THAN_EQUALS` filter

## in

@param values the accepted values, spread as arguments
@returns an `IN` filter

## notIn

@param values the refused values, spread as arguments
@returns a `NOT_IN` filter

## contains

@param value the substring, or the element of an array field
@returns a `CONTAINS` filter

## regex

Matches a string, or any string element of an array, that the pattern finds. The pattern is JavaScript (ECMA-262)
syntax with Unicode mode always on, unanchored unless it anchors itself, and case-sensitive unless `i` is given.

@param pattern the pattern; a `RegExp` gives its `source` and its `i`, `m` and `s` flags, and any other flag but `u`
is refused
@param flags any of `i`, `m` and `s`, each once; not allowed with a `RegExp`
@returns a `REGEX` filter

## text

Matches a string, or any string element of an array, whose words hold the query's words. A word is a run of letters
and digits, compared without case or accents. There is no stemming and no stop-word list.

@param query the words to look for; it must hold at least one
@param options `match` (`ALL` by default, `ANY` or `PHRASE`) and `prefix` (`false` by default)
@returns a `TEXT` filter
