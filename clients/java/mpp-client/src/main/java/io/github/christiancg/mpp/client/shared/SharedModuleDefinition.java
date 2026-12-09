package io.github.christiancg.mpp.client.shared;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

public final class SharedModuleDefinition {
    private final String name;
    private final String source;
    private final boolean allProjects;
    private final List<String> projects;
    private final String description;
    private final Boolean enabled;
    private final Long ifVersion;

    private SharedModuleDefinition(Builder builder) {
        this.name = builder.name;
        this.source = builder.source;
        this.allProjects = builder.allProjects;
        this.projects = builder.projects == null ? List.of() : builder.projects;
        this.description = builder.description;
        this.enabled = builder.enabled;
        this.ifVersion = builder.ifVersion;
    }

    public static Builder builder(String name, String source) {
        return new Builder(name, source);
    }

    public String name() {
        return name;
    }

    public String source() {
        return source;
    }

    public boolean allProjects() {
        return allProjects;
    }

    public List<String> projects() {
        return projects;
    }

    public Optional<String> description() {
        return Optional.ofNullable(description);
    }

    public Optional<Boolean> enabled() {
        return Optional.ofNullable(enabled);
    }

    public OptionalLong ifVersion() {
        return ifVersion == null ? OptionalLong.empty() : OptionalLong.of(ifVersion);
    }

    public static final class Builder {
        private final String name;
        private final String source;
        private boolean allProjects;
        private List<String> projects;
        private String description;
        private Boolean enabled;
        private Long ifVersion;

        private Builder(String name, String source) {
            this.name = Objects.requireNonNull(name, "name");
            this.source = Objects.requireNonNull(source, "source");
        }

        public Builder sharedWith(String... projects) {
            this.projects = List.copyOf(Arrays.asList(Objects.requireNonNull(projects, "projects")));
            return this;
        }

        public Builder sharedWithAllProjects() {
            this.allProjects = true;
            return this;
        }

        public Builder description(String description) {
            this.description = Objects.requireNonNull(description, "description");
            return this;
        }

        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        public Builder ifVersion(long version) {
            this.ifVersion = version;
            return this;
        }

        public SharedModuleDefinition build() {
            if (allProjects && projects != null) {
                throw new IllegalArgumentException(
                        "a shared module is shared with all projects or with a list of projects, not both");
            }
            if (!allProjects && (projects == null || projects.isEmpty())) {
                throw new IllegalArgumentException(
                        "a shared module must be shared with at least one project, or with all projects");
            }
            return new SharedModuleDefinition(this);
        }
    }
}
