package io.github.christiancg.mpp.client.files;

import io.github.christiancg.mpp.client.Document;
import java.time.Instant;
import java.util.Optional;

public record StaticMountInfo(String name, String pathPrefix, String directory, Optional<String> indexFile,
        Optional<String> fallbackFile, String cacheControl, boolean serveHidden, boolean enabled, String url,
        long version, Optional<String> definer, Optional<String> description, Instant createdAt, Instant updatedAt,
        Optional<String> updatedBy, Optional<String> disabledReason, Document raw) {
}
