What `Triggers.test` answered.

@param decision `ACCEPT`, `REPLACE` or `REJECT`
@param document the document the trigger would store
@param logs the trigger's log lines
@param logsTruncated whether log lines were dropped
@param reason why the trigger refused the write, present only when `decision` is `REJECT`
@param stack the script stack where it refused, innermost frame first; empty unless `decision` is `REJECT`
