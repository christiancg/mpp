A comparison being built on one field. Obtained from `Filters.Field`.

Values are encoded as in `Document.Of`, so custom value types and collections are accepted. A `DateTime` must have kind `Unspecified` here.

## Contains(object)
Matches an array field that contains the value, or a string field that contains the text.

@param value the element or substring
@returns the filter

## Eq(object)
Matches a field equal to the value.

@param value the value; null matches a field holding null
@returns the filter

## Gt(object)
Matches a field greater than the value.

@param value the value
@returns the filter

## Gte(object)
Matches a field greater than or equal to the value.

@param value the value
@returns the filter

## In(object[])
Matches a field equal to any of the values.

@param values the values
@returns the filter

## Regex(string, string)
Matches a string field, or any string element of an array field, against a JavaScript regular expression.

The pattern is ECMA-262 syntax with Unicode mode always on, whatever the client language, and it is unanchored unless
it anchors itself. An invalid pattern or flag is refused with `400-61`, and a pattern that runs out of steps on one
value with `400-62`.

@param pattern the JavaScript pattern
@param flags any of `i`, `m` and `s`, each at most once, or null for none
@returns the filter

## Lt(object)
Matches a field smaller than the value.

@param value the value
@returns the filter

## Lte(object)
Matches a field smaller than or equal to the value.

@param value the value
@returns the filter

## Ne(object)
Matches a field that is present and not equal to the value.

@param value the value
@returns the filter

## NotIn(object[])
Matches a field equal to none of the values.

@param values the values
@returns the filter

## Text(string, TextMatch?, bool)
Matches a string field, or any string element of an array field, that holds the query's words.

Words are runs of letters and digits, compared ignoring case and diacritics. A query without words is refused with
`400-61`.

@param query the words to search for
@param match how many of the query words must appear, or null for the server default, `All`
@param prefix true to match each query word against the start of the field's words
@returns the filter

## Field
The field the comparison applies to.
