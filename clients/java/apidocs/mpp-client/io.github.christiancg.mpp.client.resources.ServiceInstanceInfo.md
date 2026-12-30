A service's instance on the node that answered the listing.

@param state `STOPPED`, `STARTING`, `RUNNING`, `STOPPING` or `FAILED`
@param startedAt when it started, empty while it is not running
@param pendingCallCount the calls waiting for it
@param lastError why it last failed
