# Indexes

The indexes of one collection, each over one field or several. A query can use several of them at once.

## create

Creates one index per field in one request. Fields already indexed are left as they are.

@param field the first field path
@param moreFields further field paths

## createCompound

Creates one index over several fields together, named by the fields joined with commas. A query uses it when it compares every one of them for equality.

@param field the first field path
@param moreFields further field paths, at most four in all

## createUnique

An index that refuses a second document with the same value, over one field or several together.
Text ignores case; a null or missing field is never a duplicate. A plain index on the same fields becomes unique.

@param field the first field path
@param moreFields further field paths, at most four in all
@throws ConflictError with code `409-26` when the collection already holds duplicates

## createText

Creates a word index on one field, which `TEXT` filters on that field read. It is listed under `textIndexes` in the project's stats.

@param field the field path

## drop

Drops the index on a field.

@param field the field path

## dropText

Drops the word index on a field.

@param field the field path

## reindex

Rebuilds field indexes from the stored documents. Naming a field rebuilds its text index too, if it has one.

@param fields the fields to rebuild; none rebuilds them all
@returns the rebuilt fields

## reindexPrimaryKey

Rebuilds the primary-key index from the page files, then the field indexes that need it.

@returns the rebuilt fields and the primary-key entry counts
