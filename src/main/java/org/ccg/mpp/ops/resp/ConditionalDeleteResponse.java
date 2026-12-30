package org.ccg.mpp.ops.resp;

public class ConditionalDeleteResponse extends DeleteResponse {
    private final long deletedCount;

    public ConditionalDeleteResponse(long deletedCount) {
        super("Deleted " + deletedCount + " document(s)");
        this.deletedCount = deletedCount;
    }

    public long getDeletedCount() {
        return deletedCount;
    }
}
