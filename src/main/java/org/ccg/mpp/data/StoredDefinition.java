package org.ccg.mpp.data;

import static org.ccg.mpp.data.JsonFieldReader.booleanOrDefault;
import static org.ccg.mpp.data.JsonFieldReader.longOrZero;
import static org.ccg.mpp.data.JsonFieldReader.stringOrNull;

import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public abstract class StoredDefinition {
    protected static final String NAME_FIELD = "name";
    protected static final String ENABLED_FIELD = "enabled";
    protected static final String VERSION_FIELD = "version";
    protected static final String CREATED_AT_FIELD = "createdAt";
    protected static final String UPDATED_AT_FIELD = "updatedAt";
    protected static final String UPDATED_BY_FIELD = "updatedBy";
    protected static final String DISABLED_REASON_FIELD = "disabledReason";

    private String name;
    private boolean enabled;
    private long version;
    private long createdAt;
    private long updatedAt;
    private String updatedBy;
    private String disabledReason;

    protected StoredDefinition() {
    }

    protected StoredDefinition(String name, boolean enabled) {
        this.name = name;
        this.enabled = enabled;
    }

    protected StoredDefinition(String name, boolean enabled, long version, long createdAt, long updatedAt,
            String updatedBy) {
        this(name, enabled);
        stampAudit(version, createdAt, updatedAt, updatedBy);
    }

    protected void readCommonFields(JsonObject object) {
        name = stringOrNull(object, NAME_FIELD);
        enabled = booleanOrDefault(object, ENABLED_FIELD, true);
        version = longOrZero(object, VERSION_FIELD);
        createdAt = longOrZero(object, CREATED_AT_FIELD);
        updatedAt = longOrZero(object, UPDATED_AT_FIELD);
        updatedBy = stringOrNull(object, UPDATED_BY_FIELD);
        disabledReason = stringOrNull(object, DISABLED_REASON_FIELD);
    }

    protected void writeAuditFields(JsonObject json) {
        json.add(CREATED_AT_FIELD, new JsonNumber(createdAt));
        json.add(UPDATED_AT_FIELD, new JsonNumber(updatedAt));
        if (updatedBy != null) {
            json.add(UPDATED_BY_FIELD, new JsonString(updatedBy));
        }
        if (disabledReason != null) {
            json.add(DISABLED_REASON_FIELD, new JsonString(disabledReason));
        }
    }

    protected final void stampAudit(long version, long createdAt, long updatedAt, String updatedBy) {
        this.version = version;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.updatedBy = updatedBy;
    }

    protected void markDisabled(String reason, long at) {
        enabled = false;
        disabledReason = reason;
        version = version + 1;
        updatedAt = at;
    }

    public String getName() {
        return name;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public long getVersion() {
        return version;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public String getDisabledReason() {
        return disabledReason;
    }
}
