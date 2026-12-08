package org.ccg.mpp.data;

import static org.ccg.mpp.data.JsonFieldReader.stringOrNull;

import java.util.Objects;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.utils.JsonUtils;

public class ProcedureDefinition extends StoredDefinition {
    private static final String SOURCE_FIELD = "source";
    private static final String SOURCE_HASH_FIELD = "sourceHash";
    private static final String DESCRIPTION_FIELD = "description";

    private String source;
    private String sourceHash;
    private String description;

    public ProcedureDefinition() {
    }

    public ProcedureDefinition(String name, String source, long version, String description, boolean enabled,
            long createdAt, long updatedAt, String updatedBy) {
        super(name, enabled, version, createdAt, updatedAt, updatedBy);
        this.source = source;
        this.sourceHash = JsonUtils.sha256(source);
        this.description = description;
    }

    public static ProcedureDefinition fromJsonObject(JsonObject object) {
        final var result = new ProcedureDefinition();
        result.readCommonFields(object);
        result.source = stringOrNull(object, SOURCE_FIELD);
        result.sourceHash = stringOrNull(object, SOURCE_HASH_FIELD);
        result.description = stringOrNull(object, DESCRIPTION_FIELD);
        return result;
    }

    public JsonObject toJsonObject() {
        final var json = new JsonObject();
        json.add(NAME_FIELD, new JsonString(getName()));
        json.add(SOURCE_FIELD, new JsonString(source));
        json.add(SOURCE_HASH_FIELD, new JsonString(sourceHash));
        json.add(VERSION_FIELD, new JsonNumber(getVersion()));
        if (description != null) {
            json.add(DESCRIPTION_FIELD, new JsonString(description));
        }
        json.add(ENABLED_FIELD, JsonBoolean.of(isEnabled()));
        writeAuditFields(json);
        return json;
    }

    public JsonObject toSummaryJson(boolean includeSourceHash) {
        final var json = toJsonObject();
        json.remove(SOURCE_FIELD);
        if (!includeSourceHash) {
            json.remove(SOURCE_HASH_FIELD);
        }
        return json;
    }

    public String getSource() {
        return source;
    }

    public String getSourceHash() {
        return sourceHash;
    }

    public String getDescription() {
        return description;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (!(o instanceof ProcedureDefinition that))
            return false;
        return getVersion() == that.getVersion() && isEnabled() == that.isEnabled()
                && getCreatedAt() == that.getCreatedAt() && getUpdatedAt() == that.getUpdatedAt()
                && Objects.equals(getName(), that.getName()) && Objects.equals(source, that.source)
                && Objects.equals(sourceHash, that.sourceHash) && Objects.equals(description, that.description)
                && Objects.equals(getUpdatedBy(), that.getUpdatedBy());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getName(), source, sourceHash, getVersion(), description, isEnabled(), getCreatedAt(),
                getUpdatedAt(), getUpdatedBy());
    }

    @Override
    public String toString() {
        return "ProcedureDefinition(name=" + getName() + ", version=" + getVersion() + ", enabled=" + isEnabled()
                + ", sourceHash=" + sourceHash + ", updatedBy=" + getUpdatedBy() + ")";
    }
}
