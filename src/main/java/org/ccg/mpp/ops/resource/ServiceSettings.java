package org.ccg.mpp.ops.resource;

import org.ccg.mpp.simplejs.host.ServiceLimits;

record ServiceSettings(ServiceLimits limits, long startTimeoutMs, long stopTimeoutMs, long callTimeoutMs,
        int maxPendingCalls, long idleTimeoutMs, long restartBackoffMs) {
}
