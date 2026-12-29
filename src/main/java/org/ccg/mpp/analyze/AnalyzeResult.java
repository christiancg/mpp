package org.ccg.mpp.analyze;

import java.util.List;

public class AnalyzeResult {
    private long startedAt;
    private long endedAt;
    private long durationMs;
    private boolean indexUsed;
    private List<String> indexesUsed;
    private long documentsScanned;
    private List<String> locksAcquired;
    private long scriptInvocations;
    private long scriptMs;
    private List<String> suggestions;

    public void recordTiming(long start, long end) {
        startedAt = start;
        endedAt = end;
        durationMs = end - start;
    }

    public long getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(long startedAt) {
        this.startedAt = startedAt;
    }

    public long getEndedAt() {
        return endedAt;
    }

    public void setEndedAt(long endedAt) {
        this.endedAt = endedAt;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(long durationMs) {
        this.durationMs = durationMs;
    }

    public boolean isIndexUsed() {
        return indexUsed;
    }

    public void setIndexUsed(boolean indexUsed) {
        this.indexUsed = indexUsed;
    }

    public List<String> getIndexesUsed() {
        return indexesUsed;
    }

    public void setIndexesUsed(List<String> indexesUsed) {
        this.indexesUsed = indexesUsed;
    }

    public long getDocumentsScanned() {
        return documentsScanned;
    }

    public void setDocumentsScanned(long documentsScanned) {
        this.documentsScanned = documentsScanned;
    }

    public List<String> getLocksAcquired() {
        return locksAcquired;
    }

    public void setLocksAcquired(List<String> locksAcquired) {
        this.locksAcquired = locksAcquired;
    }

    public long getScriptInvocations() {
        return scriptInvocations;
    }

    public void setScriptInvocations(long scriptInvocations) {
        this.scriptInvocations = scriptInvocations;
    }

    public long getScriptMs() {
        return scriptMs;
    }

    public void setScriptMs(long scriptMs) {
        this.scriptMs = scriptMs;
    }

    public List<String> getSuggestions() {
        return suggestions;
    }

    public void setSuggestions(List<String> suggestions) {
        this.suggestions = suggestions;
    }
}
