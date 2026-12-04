A breakpoint to place on a line of a stored procedure. Start from `Breakpoint.at(line)`.

@param line the 1-based line; the breakpoint moves to the first statement at or after it
@param condition a SimpleJS expression evaluated in the paused frame; the run pauses only when it is truthy
@param hitCondition a hit count test such as `>= 2`, `== 3` or `% 2`
@param logMessage a logpoint template: the run does not pause and `{expression}` parts are printed as an `output` event

## at(int)

@param line the 1-based line
@return an unconditional breakpoint on that line

## withCondition(String)

@param expression the condition
@return a copy that pauses only when the condition is truthy

## withHitCondition(String)

@param expression the hit count test
@return a copy that pauses only when the hit count passes the test

## withLogMessage(String)

@param template the message, with `{expression}` parts
@return a copy that logs instead of pausing
