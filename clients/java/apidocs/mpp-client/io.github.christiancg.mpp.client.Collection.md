One collection of a project, typed by the codec that maps its documents.

Obtained from `Project.collection(...)`. Every call borrows a pooled connection for the length of one request.

@param <T> the type documents are decoded to

## projectName()

@return the project the collection belongs to

## name()

@return the collection's name

## create()

Creates the collection. It must exist before the first write: a save into a missing collection is refused with `404-11`.

## drop()

Drops the collection with its indexes, schema and triggers.

## save(T)

Inserts or replaces one document. A document with an `_id` overwrites the stored one; without one, the
server generates it.

@param value the document
@return the `_id` and whether it was an insert

## insert(T)

Inserts one document and never replaces one: a document whose `_id` is already stored is refused with `409-18`
(a `ConflictException`) and nothing is written. Without an `_id`, the server generates it, as for `save`.

@param value the document
@return the `_id`; the reply is always an insert

## bulkSave(List)

Inserts or replaces many documents in one request.

@param values the documents; two with the same `_id` are refused with `400-3`
@return the inserted and updated ids

## bulkInsert(List)

Inserts many documents in one request and never replaces one: if the `_id` of any of them is already stored, the whole
batch is refused with `409-18` (a `ConflictException` whose message names up to 10 of the ids) and nothing is written.

@param values the documents; two with the same `_id` are refused with `400-3`
@return the inserted ids; the updated ones are always empty

## findById(String)

Reads one document by its exact, case-sensitive `_id`.

@param id the `_id`
@return the document, empty when there is none

## findById(String, boolean)

Reads one document, optionally without waiting for the collection's read lock.

@param id the `_id`
@param dirtyRead `true` skips the collection's read lock and may see a write that is still being applied
@return the document, empty when there is none

## delete(String)

Deletes one document.

@param id the `_id`

## deleteWhere(Filter)

Deletes every document that matches the filter, all or nothing. A filter matching more than the server's
`deleteMaxMatches` is refused with `400-44` and deletes nothing.

@param condition the documents to delete, built like a query filter
@return how many documents were deleted; `0` when none matched

## updateWhere(Filter, Object)

Updates every document that matches the filter, all or nothing, by merging the top-level `fields` into it:
each one is added or replaced, every other field is kept. A filter matching more than the server's `updateMaxMatches`
is refused with `400-45`, and `fields` that are empty or name `_id` with `400-1`; either refusal updates nothing.

@param condition the documents to update, built like a query filter
@param fields the fields to set: a `Document`, a `Map` or an object mapped like a saved document
@return how many documents were updated; `0` when none matched

## update(Filter, Update)

Sets, computes and removes single fields of every document that matches the filter, all or nothing. Reading and
writing are one step on the server, so concurrent increments never lose each other. A filter matching more than the
server's `updateMaxMatches` is refused with `400-45`, and a document the update cannot be applied to with `400-60`;
either refusal updates nothing. After an unknown outcome do not resend an increment blindly: it could apply twice.

@param condition the documents to update, built like a query filter
@param changes the fields to set and remove, at least one
@return how many documents were updated; `0` when none matched

## updateById(String, Update)

Sets, computes and removes single fields of one document. A missing document raises `NotFoundException` (`404-2`), and
one the update cannot be applied to is refused with `400-60` and left unchanged.

@param id the `_id`
@param changes the fields to set and remove, at least one

## query()

Starts a query over the whole collection. Add steps, then run it with `toList()`, `count()` or `first()`.

@return an empty pipeline

## indexes()

@return the collection's field indexes

## schema()

@return the collection's JSON Schema

## triggers()

@return the collection's triggers

## listen(Query, ListenHandler)

Subscribes to a query: the handler gets its current result now, and the full result again whenever a write
changes it. Subscriptions share dedicated connections, never pooled ones.

@param query the pipeline to watch; script operators are refused in a listen
@param handler called on a single dispatcher thread, in arrival order
@return the subscription; close it to stop

## listen(ListenHandler)

Subscribes to the whole collection.

@param handler called on a single dispatcher thread, in arrival order
@return the subscription; close it to stop
