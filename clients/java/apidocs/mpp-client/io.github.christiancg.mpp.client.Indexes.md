The indexes of one collection, each over one field or several. Index maintenance runs in the background on the server, yet
index-backed reads always answer as a scan would.

## create(String, String...)

Creates one index per field in a single request. Fields that are already indexed are skipped.

@param field a field name, dotted for a nested field
@param moreFields further fields

## createCompound(String, String...)

Creates one index over several fields together, named by the fields joined with commas. A query uses it when it compares every one of them for equality.

@param field a field name, dotted for a nested field
@param moreFields further fields, at most four in all

## createUnique(String, String...)

An index that refuses a second document with the same value, over one field or several together.
Text ignores case; a null or missing field is never a duplicate. A plain index on the same fields becomes unique.

@param field a field name, dotted for a nested field
@param moreFields further fields, at most four in all
@throws io.github.christiancg.mpp.client.error.ConflictException with code `409-26` when the collection already holds duplicates

## drop(String)

@param field the indexed field

## reindex(String...)

Rebuilds field indexes from the stored documents.

@param fields the fields to rebuild; none rebuilds every index
@return the rebuilt fields

## reindexPrimaryKey()

Rebuilds the primary-key index from the page files, then the field indexes that need it.

@return the rebuilt fields and the primary-key counts
