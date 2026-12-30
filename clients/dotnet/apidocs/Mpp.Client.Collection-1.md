One collection of a project, typed by the codec that maps its documents.

Obtained from `Project.Collection`. Every call borrows a pooled connection for the length of one request. Use `Collection<Document>` for schema-less access, where `Query()` is the way to query; LINQ is meant for mapped types.

@typeparam T the type documents are decoded to

## AsQueryable()
Starts a LINQ query over the whole collection. Translation, supported operators and the differences from LINQ to Objects are described on `MppQueryable<T>`.

@returns a query that is translated and sent when it is enumerated or awaited

## CreateAsync(CancellationToken)
Creates the collection. It must exist before the first write: a save into a missing collection is refused with `404-11`.

@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown

## DeleteAsync(string, CancellationToken)
Deletes one document.

@param id the document's `_id`, case-sensitive
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception Mpp.Client.Errors.NotFoundException when the document does not exist

## DeleteWhereAsync(Filter, CancellationToken)
Deletes every document that matches the filter, all or nothing. A filter matching more than the server's
`deleteMaxMatches` is refused with `400-44` and deletes nothing.

@param condition the documents to delete, built like a query filter
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns how many documents were deleted; `0` when none matched

## DeleteWhereAsync(Expression<Func<T, bool>>, CancellationToken)
Deletes every document the predicate matches, translated to a server filter as `Where` is.

@param predicate the documents to delete, over the stored members of `T`
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns how many documents were deleted; `0` when none matched
@exception System.NotSupportedException when the predicate cannot run on the server

## DropAsync(CancellationToken)
Drops the collection with its indexes, schema and triggers.

@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown

## FindByIdAsync(string, bool, CancellationToken)
Reads one document, optionally without waiting for the collection's read lock.

@param id the document's `_id`, case-sensitive
@param dirtyRead when true, the collection lock is skipped and the read may see a write that is still being applied
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the document, or the default value of `T` when there is none

## FindByIdAsync(string, CancellationToken)
Reads one document by its exact, case-sensitive `_id`.

@param id the document's `_id`
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the document, or the default value of `T` when there is none

## Indexes()
Returns the collection's field indexes.

@returns the indexes facade

## BulkInsertAsync(IEnumerable<T>, CancellationToken)
Inserts many documents in one request, never replacing one. If the `_id` of any of them is already stored, the whole
batch is refused and nothing is written; the message names up to 10 of the ids.

@param values the documents; two with the same `_id` are refused with `400-3`
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the inserted ids; `UpdatedIds` is always empty
@exception Mpp.Client.Errors.ConflictException with code `409-18` when a document with one of the ids already exists
@exception Mpp.Client.Errors.MappingException when a value does not map to a document

## InsertAsync(T, CancellationToken)
Inserts one document, never replacing one. A document whose `_id` is already stored is refused with `409-18` and
nothing is written; without an `_id`, the server generates it.

@param value the document
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the `_id`, and `Inserted` true
@exception Mpp.Client.Errors.ConflictException with code `409-18` when a document with that `_id` already exists
@exception Mpp.Client.Errors.MappingException when the value does not map to a document, for example a non-finite number or an integer beyond 2^53

## ListenAsync(ListenHandler<T>, CancellationToken)
Subscribes to the whole collection: the handler gets its current content now, and the full result again whenever a write changes it. Listens use dedicated connections, never pooled ones.

@param handler receives the updates, in arrival order, one at a time
@param ct cancels the registration
@returns the subscription; dispose it to stop

## ListenAsync(Query<T>, ListenHandler<T>, CancellationToken)
Subscribes to a query: the handler gets its current result now, and the full result again whenever a write changes it. Listens use dedicated connections, never pooled ones.

@param query the pipeline to watch; script steps are refused in a listen
@param handler receives the updates, in arrival order, one at a time
@param ct cancels the registration
@returns the subscription; dispose it to stop
@exception Mpp.Client.Errors.MppException with code `400-19` when the query holds a script

## ListenAsync(IQueryable<T>, ListenHandler<T>, CancellationToken)
Subscribes to a LINQ query, translated with `ToQuery`. It is refused when the query cannot be expressed as a fluent query, for example when it ends in `Select`.

@param query a query from `AsQueryable()`
@param handler receives the updates, in arrival order, one at a time
@param ct cancels the registration
@returns the subscription; dispose it to stop
@exception System.NotSupportedException when the query does not return the collection's documents

## Query()
Starts a fluent query over the whole collection. Add steps, then run it with `ToListAsync`, `CountAsync` or `FirstOrDefaultAsync`.

@returns an empty pipeline

## BulkSaveAsync(IEnumerable<T>, CancellationToken)
Inserts or replaces many documents in one request.

@param values the documents; two with the same `_id` are refused with `400-3`
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the inserted and updated ids
@exception Mpp.Client.Errors.MappingException when a value does not map to a document

## SaveAsync(T, CancellationToken)
Inserts or replaces one document. A document with an `_id` overwrites the stored one; without one, the server generates it.

@param value the document
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the `_id` and whether it was an insert
@exception Mpp.Client.Errors.MappingException when the value does not map to a document, for example a non-finite number or an integer beyond 2^53

## Schema()
Returns the collection's JSON Schema.

@returns the schema facade

## Triggers()
Returns the collection's triggers.

@returns the triggers facade

## UpdateAsync(Filter, Update, CancellationToken)
Changes single fields of every document that matches the filter, all or nothing, and keeps the rest. Values computed
from the document, such as an increment, are read and written atomically. A filter matching more than the server's
`updateMaxMatches` is refused with `400-45` and updates nothing.

An increment must not be resent blindly after an unknown outcome, such as a lost connection: it may already be applied.

@param condition the documents to update, built like a query filter
@param changes the changes, built from `Update.Empty`
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns how many documents were updated; `0` when none matched
@exception System.ArgumentException when the update is empty
@exception Mpp.Client.Errors.MppException with code `400-60` when a matching document can't take a change, for example an increment of a text field

## UpdateAsync(Expression<Func<T, bool>>, Update, CancellationToken)
Changes single fields of every document the predicate matches, translated to a server filter as `Where` is.

@param predicate the documents to update, over the stored members of `T`
@param changes the changes, built from `Update.Empty`
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns how many documents were updated; `0` when none matched
@exception System.ArgumentException when the update is empty
@exception System.NotSupportedException when the predicate cannot run on the server
@exception Mpp.Client.Errors.MppException with code `400-60` when a matching document can't take a change, for example an increment of a text field

## UpdateByIdAsync(string, Update, CancellationToken)
Changes single fields of one document and keeps the rest. It never inserts.

@param id the document's `_id`, case-sensitive
@param changes the changes, built from `Update.Empty`
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception System.ArgumentException when the update is empty
@exception Mpp.Client.Errors.NotFoundException when the document does not exist
@exception Mpp.Client.Errors.MppException with code `400-60` when a matching document can't take a change, for example an increment of a text field

## UpdateWhereAsync(Filter, object, CancellationToken)
Updates every document that matches the filter, all or nothing, by merging the top-level fields of `fields` into it: a
field named there is added or replaced, every other field is kept. A filter matching more than the server's
`updateMaxMatches` is refused with `400-45` and updates nothing.

The fields are mapped like a saved document, with the collection's JSON options: an anonymous object or a mapped type
by its members (camelCase by default), a dictionary by its keys as written, and a `Document` as it is. Fields naming
`_id` (or an `Id` member) are refused with `400-1`, and so is an empty set.

@param condition the documents to update, built like a query filter
@param fields the fields to set on every matching document
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns how many documents were updated; `0` when none matched
@exception Mpp.Client.Errors.MappingException when the fields do not map to a JSON object

## UpdateWhereAsync(Expression<Func<T, bool>>, object, CancellationToken)
Updates every document the predicate matches by merging the fields into it, translated to a server filter as `Where`
is. The fields are mapped and merged as in the `Filter` overload.

@param predicate the documents to update, over the stored members of `T`
@param fields the fields to set on every matching document
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns how many documents were updated; `0` when none matched
@exception System.NotSupportedException when the predicate cannot run on the server
@exception Mpp.Client.Errors.MappingException when the fields do not map to a JSON object

## ProjectName
The project the collection belongs to.

## Name
The collection's name.
