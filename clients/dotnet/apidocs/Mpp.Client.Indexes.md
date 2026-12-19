The indexes of one collection. Obtained from `Collection<T>.Indexes()`.

An index covers one field or several together; a query can combine several indexes. Index creation and dropping are synchronous and idempotent.

## CreateAsync(IReadOnlyList<string>, CancellationToken)
Creates indexes on several fields in one request. Fields that already have an index are left as they are.

@param fields the field names, at least one
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception System.ArgumentException when `fields` is empty

## CreateAsync(string, string[])
Creates indexes on one or more fields in one request.

This overload has no cancellation token; use the list overload to pass one.

@param field the first field name
@param moreFields further field names
@returns a task that completes when the indexes exist

## CreateCompoundAsync(IReadOnlyList<string>, CancellationToken)
Creates one index over several fields together, named by the fields joined with commas. A query uses it when it compares every one of them for equality.

@param fields the field names, one to four
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception System.ArgumentException when `fields` is empty

## CreateCompoundAsync(string, string[])
Creates one index over several fields together, named by the fields joined with commas. A query uses it when it compares every one of them for equality.

This overload has no cancellation token; use the list overload to pass one.

@param field the first field name
@param moreFields further field names, at most four in all
@returns a task that completes when the index exists

## CreateUniqueAsync(IReadOnlyList<string>, CancellationToken)
An index that refuses a second document with the same value, over one field or several together. Text ignores case; a null or missing field is never a duplicate. A plain index on the same fields becomes unique.

@param fields the field names, one to four
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception System.ArgumentException when `fields` is empty
@exception Mpp.Client.Errors.ConflictException with code `409-26` when the collection already holds duplicates

## CreateUniqueAsync(string, string[])
An index that refuses a second document with the same value, over one field or several together. Text ignores case; a null or missing field is never a duplicate. A plain index on the same fields becomes unique.

This overload has no cancellation token; use the list overload to pass one.

@param field the first field name
@param moreFields further field names, at most four in all
@returns a task that completes when the index exists

## CreateTextAsync(string, CancellationToken)
Creates a word index on one field, which answers a `TEXT` filter on it from the index instead of reading every document. It indexes each word of the field's text, compared without case and without diacritics. It is separate from a plain index on the same field, and creating it again is a no-op.

@param field the field name, dotted for a nested field
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns a task that completes when the index exists

## DropAsync(string, CancellationToken)
Drops the index on a field.

@param field the field name
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception Mpp.Client.Errors.NotFoundException with code `404-6` when the field has no index

## DropTextAsync(string, CancellationToken)
Drops the word index on a field. A plain index on the same field is kept.

@param field the field whose word index goes
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns a task that completes when the index is gone

## ReindexAsync(IReadOnlyList<string>, CancellationToken)
Rebuilds field indexes from the stored documents. Naming a field rebuilds its text index too, if it has one.

@param fields the fields to rebuild; empty rebuilds every index of the collection
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the rebuilt fields

## ReindexAsync(string[])
Rebuilds field indexes from the stored documents. Naming a field rebuilds its text index too, if it has one.

This overload has no cancellation token; use the list overload to pass one.

@param fields the fields to rebuild; none rebuilds every index of the collection
@returns the rebuilt fields

## ReindexPrimaryKeyAsync(CancellationToken)
Rebuilds the primary-key index from the collection's page files, then the field indexes.

@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the number of primary-key entries and the entries that carried no version
@exception Mpp.Client.Errors.ConflictException with code `409-15` when the primary-key index cannot be rebuilt from the page files
