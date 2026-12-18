A word search on a string field, or on any string element of an array field.

The field and the query are split into words of letters and digits, folded to lower case and stripped of diacritics, so
`Café` matches `cafe`. A query without words is refused with `400-61`.

@param Field the field
@param Query the words to search for
@param Match how many of the query words must appear, or null for the server default, `All`
@param Prefix true to match each query word against the start of the field's words

## TextFilter(string, string, TextMatch?, bool)
Creates a filter.

@param Field the field
@param Query the words to search for
@param Match how many of the query words must appear, or null for the server default, `All`
@param Prefix true to match each query word against the start of the field's words

## Field
The field.

## Match
How many of the query words must appear, or null for the server default.

## Prefix
Whether each query word matches the start of a field word.

## Query
The words to search for.
