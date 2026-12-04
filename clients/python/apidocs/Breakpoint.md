# Breakpoint

A breakpoint to set on a procedure line. `condition` pauses only when it is true, `hit_condition` (such as `>= 2`)
pauses only on matching hits, and `log_message` logs the message, with `{expression}` parts evaluated, instead of
pausing.
