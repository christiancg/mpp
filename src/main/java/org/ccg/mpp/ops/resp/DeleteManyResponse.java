package org.ccg.mpp.ops.resp;

public class DeleteManyResponse extends DeleteResponse {
    private final long deletedCount;

    public DeleteManyResponse(long deletedCount) {
        super("Deleted " + deletedCount + " document(s)");
        this.deletedCount = deletedCount;
    }

    public long getDeletedCount() {
        return deletedCount;
    }
}
