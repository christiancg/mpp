# AsyncCollection

One collection of a project, typed by how it maps documents: `AsyncCollection[T, R]` saves `T` and reads `R`.

A collection must exist before its first write: a save into a missing one is refused with `404-11`.

The sync class `Collection` has the same members; its methods block and return the value directly.

## project_name

The project the collection belongs to.

## name

The collection's name.

## create

Creates the collection. It must exist before the first write.

## drop

Drops the collection with its indexes, schema and triggers.

## save

Inserts or replaces one document. A document with an `_id` overwrites the stored one; without one, the
server generates it.

Returns:
    the `_id` and whether it was an insert

## insert

Inserts one document and never replaces one. A document whose `_id` is already stored is refused with `409-18` and
nothing is written; without an `_id`, the server generates it.

Returns:
    the `_id` and whether it was an insert

## bulk_save

Inserts or replaces many documents in one request.

Args:
    values: the documents; two with the same `_id` are refused with `400-3`

Returns:
    the inserted and the updated ids

## bulk_insert

Inserts many documents in one request and never replaces one. If the `_id` of any of them is already stored, the whole
batch is refused with `409-18`, whose message names up to 10 of the ids, and nothing is written.

Args:
    values: the documents; two with the same `_id` are refused with `400-3`

Returns:
    the inserted ids; the updated ones are always empty

## find_by_id

Reads one document by its `_id`.

Args:
    document_id: the document's `_id`, compared exactly
    dirty_read: read without waiting for writers holding the collection's lock

Returns:
    the document, or `None` when there is none

## update_where

Merges `fields` into every document that matches the filter, all or nothing, and returns how many it updated (`0` when
none matched). Each top-level key of `fields` is added or replaced and every other field is kept. A `fields` that is
empty or names `_id` is refused with `400-1`, and a filter matching more than the server's `updateMaxMatches` is
refused with `400-45`; neither updates anything.

## update

Applies an `Update` to every document that matches the filter, all or nothing, and returns how many it updated (`0`
when none matched). An empty update raises `ValueError`. A change that does not fit one of the documents, such as an
increment of a text field, is refused with `400-60`, and a filter matching more than the server's `updateMaxMatches`
with `400-45`; neither updates anything.

```python
sold = orders.update(
    field("_id").eq("o-1") & (field("stock") > 0),
    Update().increment("stock", -1).set("status", "sold"),
)
```

An increment sent again applies twice, so do not resend one whose outcome is unknown. Test the expected old value in
the filter to make it safe to repeat.

## update_by_id

Applies an `Update` to one document. An empty update raises `ValueError`, a missing document raises `NotFoundError`
(`404-2`), and a change that does not fit the document is refused with `400-60` and changes nothing.

Args:
    document_id: the document's `_id`, compared exactly
    changes: the fields to set and remove

## delete

Deletes one document by its `_id`.

## delete_where

Deletes every document that matches the filter, all or nothing, and returns how many it deleted (`0` when none
matched). A filter matching more than the server's `deleteMaxMatches` is refused with `400-44` and deletes nothing.

## query

Starts a query over the collection. See `QueryBuilder` for the steps.

## indexes

Returns the index operations of this collection.

## schema

Returns the JSON Schema operations of this collection.

## triggers

Returns the trigger operations of this collection.

## listen

Registers a live query: the handler receives the query's results now and again after every change
that alters them.

The handler is a callable taking a `ListenUpdate`, or an object with `on_update` and optionally `on_ended`
(the listen ended, for example because the collection was dropped) and `on_error`. Updates of one
connection arrive in order. In the async client a handler may be a coroutine function; in the sync client
it runs on a dedicated thread and may call the client.

Args:
    handler: receives the updates
    query: the query to watch; every document of the collection when omitted

Returns:
    the subscription; close it to stop listening
