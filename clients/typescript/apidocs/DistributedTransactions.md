# DistributedTransactions

The distributed transactions of a cluster that wait for a decision. Admin only.

## list

@returns the transactions

## resolve

Decides an in-doubt transaction.

@param transactionId the transaction's id
@param decision commit or abort
