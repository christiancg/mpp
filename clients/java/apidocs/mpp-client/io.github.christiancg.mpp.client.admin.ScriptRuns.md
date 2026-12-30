The scripts running on the server. Admin only.

## list()

@return the running scripts, procedures, triggers and schedules

## cancel(String)

@param runId the run's id
@return `true` when the run was found and stopped

## closeLiveStreams()

Closes every open live stream of every project, on every node.

@return how many streams were closed
