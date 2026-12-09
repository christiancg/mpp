package io.github.christiancg.mpp.client.shared;

import io.github.christiancg.mpp.client.Document;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public record SharedModuleInfo(String name, Optional<String> description, boolean allProjects, List<String> projects,
        long version, boolean enabled, Optional<String> sourceHash, Optional<String> source, Instant createdAt,
        Instant updatedAt, Optional<String> updatedBy, Document raw) {
}
