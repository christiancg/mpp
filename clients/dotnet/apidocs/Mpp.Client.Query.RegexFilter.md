A filter that matches a string field, or any string element of an array field, against a regular expression.

The pattern is JavaScript (ECMA-262) syntax with Unicode mode always on, whatever the client language. It is unanchored
unless it anchors itself. Numbers, booleans, null, objects and a missing field never match.

@param Field the field
@param Pattern the JavaScript pattern
@param Flags any of `i`, `m` and `s`, each at most once, or null for none

## RegexFilter(string, string, string)
Creates a filter.

@param Field the field
@param Pattern the JavaScript pattern
@param Flags any of `i`, `m` and `s`, each at most once, or null for none

## Field
The field.

## Flags
The flags, or null for none.

## Pattern
The JavaScript pattern.
