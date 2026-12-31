package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.fs.PkIndexRebuildPlan;

public class PkReindexResponse extends ReindexResponse {
    private int primaryKeyEntryCount;
    private int unversionedEntryCount;

    public PkReindexResponse(String message, List<String> rebuiltFields, PkIndexRebuildPlan rebuild) {
        super(message, rebuiltFields);
        this.primaryKeyEntryCount = rebuild.entries();
        this.unversionedEntryCount = rebuild.unversioned();
    }

    public int getPrimaryKeyEntryCount() {
        return primaryKeyEntryCount;
    }

    public void setPrimaryKeyEntryCount(int primaryKeyEntryCount) {
        this.primaryKeyEntryCount = primaryKeyEntryCount;
    }

    public int getUnversionedEntryCount() {
        return unversionedEntryCount;
    }

    public void setUnversionedEntryCount(int unversionedEntryCount) {
        this.unversionedEntryCount = unversionedEntryCount;
    }
}
