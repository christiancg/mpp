# TriggerTestResult

What a trigger's procedure decided for a sample document, and its logs.

`reason` says why the trigger refused the write and `stack` where, innermost frame first, when `decision` is
`reject`; otherwise `reason` is None and `stack` is empty.
