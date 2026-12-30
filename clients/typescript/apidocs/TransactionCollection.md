# TransactionCollection

A collection seen through a transaction: every call runs on the transaction's connection.

## projectName

The project the collection belongs to.

## name

The collection's name.

## save

Buffers an insert or replace of one document.

@param value the document
@returns the `_id` and whether it was an insert

## insert

Buffers an insert of one document, refused with `409-18` when its `_id` is in the transaction's view, its own writes
included. A refused insert buffers nothing and leaves the transaction open.

@param value the document
@returns the `_id`, and `inserted` always `true`

## bulkSave

Buffers inserts or replaces of many documents.

@param values the documents
@returns the inserted and updated ids

## bulkInsert

Buffers inserts of many documents. If any `_id` is in the transaction's view, its own writes included, the whole batch
is refused with `409-18`, nothing is buffered and the transaction stays open.

@param values the documents
@returns the inserted ids; `updatedIds` is always empty

## findById

Reads one document, seeing the transaction's own writes.

@param id the `_id`
@returns the document, or `undefined` when there is none

## delete

Buffers the delete of one document.

@param id the `_id`

## deleteWhere

Buffers the delete of every document the filter matches in this transaction's view, its own writes included.

@param condition the documents to delete, built like a query filter
@returns how many documents matched and were buffered

## updateWhere

Buffers the update of every document the filter matches in this transaction's view, its own writes included, each
merged with the top-level keys of `fields`.

@param condition the documents to update, built like a query filter
@param fields the top-level fields to set on every match
@returns how many documents matched and were buffered

## update

Buffers a change of single fields on every document the filter matches in this transaction's view, its own writes
included. A change that can't be applied to a match is refused with `400-60` and buffers nothing.

@param condition the documents to update, built like a query filter
@param changes the fields to set, copy, increment or remove, such as `Update.increment("views", 1)`
@returns how many documents matched and were buffered

## updateById

Buffers a change of single fields on one document, as this transaction sees it. Throws a `NotFoundError` (`404-2`) when
there is no document with that `_id`.

@param id the `_id`
@param changes the fields to set, copy, increment or remove

## query

@returns an empty pipeline that reads through the transaction
