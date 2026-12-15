# TriggerDefinition

A trigger to save: its name, the procedure it runs and the events it runs on. `timeout_ms` gives one run of an after
trigger its own wall-clock limit, at most the server's `triggerMaxTimeoutMs`; without it a run gets `triggerTimeoutMs`.
