package io.github.christiancg.mpp.client;

import java.util.List;

public record BulkSaveResult(List<String> insertedIds, List<String> updatedIds) {
}
