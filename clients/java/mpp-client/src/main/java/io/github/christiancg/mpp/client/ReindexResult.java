package io.github.christiancg.mpp.client;

import java.util.List;
import java.util.OptionalLong;

public record ReindexResult(List<String> rebuiltFields, OptionalLong primaryKeyEntryCount,
        OptionalLong unversionedEntryCount) {
}
