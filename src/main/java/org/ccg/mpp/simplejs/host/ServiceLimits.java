package org.ccg.mpp.simplejs.host;

public record ServiceLimits(long turnInstructionBudget, long turnTimeoutMillis, long turnMemoryBytes) {
    public ResourceLimits applyTo(ResourceLimits base) {
        return new ResourceLimits(turnInstructionBudget, turnTimeoutMillis, base.maxDepth(),
                base.reportUnhandledRejections(), base.fetchEnabled(), base.fetchHostAllowlist(),
                base.maxResponseBytes(), base.fetchTimeoutMillis(), false, base.textImportEnabled(),
                base.maxModuleDepth(), base.maxLogLines(), base.maxLogLineChars(), turnMemoryBytes, -1,
                base.cursorBatchSize(), base.cursorMaxBatchSize(), base.fetchMaxConcurrent(), base.maxArrayLength());
    }
}
