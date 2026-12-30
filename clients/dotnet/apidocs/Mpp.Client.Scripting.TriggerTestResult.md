What `Triggers.TestAsync` answered.

@param Decision `ACCEPT`, `REPLACE` or `REJECT`
@param Document the document the trigger would store
@param Logs the trigger's log lines
@param LogsTruncated whether log lines were dropped
@param Reason why the trigger refused the write
@param Stack the script stack where it refused

## TriggerTestResult(string, Document, IReadOnlyList<string>, bool, string, IReadOnlyList<string>)
Creates the result.

@param Decision `ACCEPT`, `REPLACE` or `REJECT`
@param Document the document the trigger would store
@param Logs the trigger's log lines
@param LogsTruncated whether log lines were dropped
@param Reason why the trigger refused the write
@param Stack the script stack where it refused

## Decision
`ACCEPT`, `REPLACE` or `REJECT`.

## Document
The document the trigger would store, or null.

## Logs
The trigger's log lines.

## LogsTruncated
True when the server dropped log lines to stay within its limit.

## Reason
Why the trigger refused the write when `Decision` is `REJECT`, or null.

## Stack
The script stack where the trigger refused the write, innermost frame first; empty unless `Decision` is `REJECT`.
