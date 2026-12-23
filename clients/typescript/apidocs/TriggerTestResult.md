# TriggerTestResult

What a trigger test produced.

## decision

Whether the write would be accepted, changed or refused.

## document

The document after the trigger, when it changed it.

## logs

What the trigger logged.

## logsTruncated

Whether the logs were cut.

## reason

Why the trigger refused the write, when `decision` is `reject`; otherwise undefined.

## stack

The script stack where the trigger refused the write, innermost frame first; empty unless `decision` is `reject`.
