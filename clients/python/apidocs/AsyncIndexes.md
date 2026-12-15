# AsyncIndexes

The indexes of a collection, each over one field or several.

The sync class `Indexes` has the same members; its methods block and return the value directly.

## create

Creates an index on each named field. Fields already indexed are left as they are.

Args:
    field: the first field
    more_fields: more fields, built in the same pass

## create_compound

Creates one index over several fields together, named by the fields joined with commas. A query uses it when it compares every one of them for equality.

Args:
    field: the first field
    more_fields: more fields, at most four in all

## create_unique

An index that refuses a second document with the same value, over one field or several together.
Text ignores case; a null or missing field is never a duplicate. A plain index on the same fields becomes unique.

Args:
    field: the first field
    more_fields: more fields, at most four in all

Raises:
    ConflictError: with code `409-26` when the collection already holds duplicates

## drop

Drops the index on a field.

## reindex

Rebuilds the field indexes from the documents.

Args:
    fields: the fields to rebuild; every indexed field when none is named

## reindex_primary_key

Rebuilds the primary-key index from the page files, then the field indexes that need it.
