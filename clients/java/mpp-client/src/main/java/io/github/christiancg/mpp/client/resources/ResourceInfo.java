package io.github.christiancg.mpp.client.resources;

import io.github.christiancg.mpp.client.Document;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public record ResourceInfo(String name, String kind, Optional<String> description, boolean enabled, long version,
        Instant createdAt, Instant updatedAt, Optional<String> updatedBy, Optional<String> disabledReason,
        Optional<Object> value, boolean hasValue, Optional<ServiceOptions> options, List<String> exports,
        Optional<String> definer, Optional<String> source, Optional<ServiceInstanceInfo> instance, Document raw) {
}
