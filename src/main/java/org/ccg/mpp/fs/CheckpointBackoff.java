package org.ccg.mpp.fs;

import org.ccg.mpp.config.Globals;

final class CheckpointBackoff {
    private static final int MAX_DOUBLINGS = 16;

    private CheckpointBackoff() {
    }

    static boolean waiting(WalLogState state, long nowMillis) {
        return state != null && nowMillis < state.getCheckpointRetryAtMillis();
    }

    static long failed(WalLogState state, long nowMillis) {
        if (state == null) {
            return 0L;
        }
        final var failures = state.countCheckpointFailure();
        final var delay = Math.min(Globals.WAL_CHECKPOINT_RETRY_MAX_MS,
                Globals.WAL_CHECKPOINT_RETRY_BASE_MS << Math.min(failures - 1, MAX_DOUBLINGS));
        state.retryCheckpointAt(nowMillis + delay);
        return delay;
    }

    static int succeeded(WalLogState state) {
        if (state == null) {
            return 0;
        }
        return state.resetCheckpointFailures();
    }
}
