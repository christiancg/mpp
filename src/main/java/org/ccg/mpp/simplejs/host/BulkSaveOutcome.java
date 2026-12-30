package org.ccg.mpp.simplejs.host;

import java.util.List;

public record BulkSaveOutcome(List<String> insertedIds, List<String> updatedIds) {
    public BulkSaveOutcome {
        insertedIds = insertedIds == null ? List.of() : List.copyOf(insertedIds);
        updatedIds = updatedIds == null ? List.of() : List.copyOf(updatedIds);
    }
}
