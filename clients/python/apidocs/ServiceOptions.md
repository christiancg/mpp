# ServiceOptions

How a service runs: `idle_timeout_ms` without calls before its instance stops, `call_timeout_ms` for each call (at
most the server's `serviceMaxCallTimeoutMs`) and `max_pending_calls` queued at once (at most
`serviceMaxPendingCalls`). A missing option takes the server's default.
