package io.github.christiancg.mpp.client.admin;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class Permissions {
    public static final char COLLECTION_SEPARATOR = '|';

    private final boolean admin;
    private final Set<GlobalPermission> globalPermissions;
    private final Map<String, DataPermission> projectPermissions;
    private final Map<String, DataPermission> collectionPermissions;
    private final Map<String, ScriptPermission> scriptPermissions;

    private Permissions(Builder builder) {
        this.admin = builder.admin;
        this.globalPermissions = Collections.unmodifiableSet(EnumSet.copyOf(builder.globalPermissions));
        this.projectPermissions = Collections.unmodifiableMap(new LinkedHashMap<>(builder.projectPermissions));
        this.collectionPermissions = Collections.unmodifiableMap(new LinkedHashMap<>(builder.collectionPermissions));
        this.scriptPermissions = Collections.unmodifiableMap(new LinkedHashMap<>(builder.scriptPermissions));
    }

    public static Builder builder() {
        return new Builder();
    }

    public boolean admin() {
        return admin;
    }

    public Set<GlobalPermission> globalPermissions() {
        return globalPermissions;
    }

    public Map<String, DataPermission> projectPermissions() {
        return projectPermissions;
    }

    public Map<String, DataPermission> collectionPermissions() {
        return collectionPermissions;
    }

    public Map<String, ScriptPermission> scriptPermissions() {
        return scriptPermissions;
    }

    public static final class Builder {
        private final Set<GlobalPermission> globalPermissions = EnumSet.noneOf(GlobalPermission.class);
        private final Map<String, DataPermission> projectPermissions = new LinkedHashMap<>();
        private final Map<String, DataPermission> collectionPermissions = new LinkedHashMap<>();
        private final Map<String, ScriptPermission> scriptPermissions = new LinkedHashMap<>();
        private boolean admin;

        private Builder() {
        }

        public Builder admin(boolean admin) {
            this.admin = admin;
            return this;
        }

        public Builder global(GlobalPermission... permissions) {
            globalPermissions.addAll(Arrays.asList(permissions));
            return this;
        }

        public Builder project(String project, DataPermission permission) {
            projectPermissions.put(Objects.requireNonNull(project, "project"),
                    Objects.requireNonNull(permission, "permission"));
            return this;
        }

        public Builder collection(String project, String collection, DataPermission permission) {
            collectionPermissions.put(
                    Objects.requireNonNull(project, "project") + COLLECTION_SEPARATOR
                            + Objects.requireNonNull(collection, "collection"),
                    Objects.requireNonNull(permission, "permission"));
            return this;
        }

        public Builder script(String project, ScriptPermission permission) {
            scriptPermissions.put(Objects.requireNonNull(project, "project"),
                    Objects.requireNonNull(permission, "permission"));
            return this;
        }

        public Permissions build() {
            return new Permissions(this);
        }
    }
}
