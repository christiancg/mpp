# AsyncTransactionCollection

One collection seen from inside a transaction. Its reads see the transaction's own writes.

The sync class `TransactionCollection` has the same members; its methods block and return the value directly.

## project_name

The project the collection belongs to.

## name

The collection's name.

## save

Buffers an insert or replace of one document.

## insert

Buffers an insert of one document. An `_id` the transaction's view already holds, its own writes included, is refused
with `409-18`; the transaction stays open and nothing is buffered.

## bulk_save

Buffers an insert or replace of many documents.

## bulk_insert

Buffers an insert of many documents. If the transaction's view already holds any of their `_id`s, its own writes
included, the whole batch is refused with `409-18`; the transaction stays open and nothing is buffered.

## find_by_id

Reads one document by its `_id`, seeing the transaction's own writes.

## update_where

Buffers the merge of `fields` into every document the filter matches in the transaction's view, its own writes
included, and returns how many matched.

## update

Buffers an `Update` of every document the filter matches in the transaction's view, its own writes included, and
returns how many matched. A change refused with `400-60` buffers nothing and leaves the transaction open.

## update_by_id

Buffers an `Update` of one document. A document the transaction's view does not hold raises `NotFoundError` (`404-2`).

## delete

Buffers the delete of one document.

## delete_where

Buffers the delete of every document the filter matches in the transaction's view, its own writes included, and
returns how many matched.

## query

Starts a query that sees the transaction's own writes.
