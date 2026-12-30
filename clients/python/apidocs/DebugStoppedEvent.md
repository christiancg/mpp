# DebugStoppedEvent

A run paused. `reason` is `breakpoint`, `step`, `pause`, `debugger` or `exception`; an exception stop carries
`error_name` and `error_message`, and a breakpoint whose condition threw carries `condition_error`. `holds_locks` tells whether the run
holds collection locks while it waits, and `node_id` names its node (`local` on a standalone server).
