# TriggerDefinition

A trigger to save.

## name

Its name.

## procedureName

The procedure it calls.

## events

The writes it fires on, at least one.

## timing

Optional; `after` by default.

## mode

Optional; `document` by default.

## allowCascade

Optional: whether its writes may fire triggers.

## timeoutMs

Optional: how long one run of an after trigger may take, in milliseconds, at most the server's `triggerMaxTimeoutMs`.
Without it a run gets `triggerTimeoutMs`.

## enabled

Optional; enabled by default.

## ifVersion

Optional: save only when the stored version is this one.
