A collection seen from inside a transaction.

@param <T> the type documents are decoded to

## projectName()

@return the project the collection belongs to

## name()

@return the collection's name

## save(T)

Buffers an insert or replace until commit.

@param value the document
@return the `_id` and whether it is an insert

## insert(T)

Buffers an insert until commit. A document whose `_id` this transaction's view already holds, its own writes included,
is refused with `409-18` and nothing is buffered; the transaction stays open and its other writes still commit.

@param value the document
@return the `_id`; the reply is always an insert

## saveAll(List)

Buffers many writes until commit.

@param values the documents
@return the inserted and updated ids

## insertAll(List)

Buffers many inserts until commit. If this transaction's view already holds the `_id` of any of them, its own writes
included, the whole batch is refused with `409-18` and nothing is buffered; the transaction stays open.

@param values the documents
@return the inserted ids; the updated ones are always empty

## findById(String)

Reads one document, seeing this transaction's own writes.

@param id the `_id`
@return the document, empty when there is none

## delete(String)

Buffers a delete until commit.

@param id the `_id`

## deleteWhere(Filter)

Buffers a delete of every document the filter matches in this transaction's view, its own writes included, until
commit.

@param condition the documents to delete, built like a query filter
@return how many documents matched and were buffered

## updateWhere(Filter, Object)

Buffers an update of every document the filter matches in this transaction's view, its own writes included, until
commit. Each match gets the patch's top-level fields merged in; every other field is kept.

@param condition the documents to update, built like a query filter
@param patch the fields to set: a `Document`, a `Map` or an object mapped like a saved document
@return how many documents matched and were buffered

## update(Filter, Update)

Buffers an update of every document the filter matches in this transaction's view, its own writes included, until
commit. Only the given fields change. A document the update cannot be applied to is refused with `400-60`, which buffers
nothing and leaves the transaction usable.

@param condition the documents to update, built like a query filter
@param changes the fields to set and remove, at least one
@return how many documents matched and were buffered

## updateById(String, Update)

Buffers an update of single fields of one document, as this transaction sees it, until commit. A missing document raises
`NotFoundException` (`404-2`).

@param id the `_id`
@param changes the fields to set and remove, at least one

## query()

@return a query that sees this transaction's own writes
