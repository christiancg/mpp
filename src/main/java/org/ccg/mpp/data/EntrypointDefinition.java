package org.ccg.mpp.data;

import static org.ccg.mpp.data.JsonFieldReader.booleanOrDefault;
import static org.ccg.mpp.data.JsonFieldReader.longOrZero;
import static org.ccg.mpp.data.JsonFieldReader.stringOrNull;

import java.util.Objects;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public class EntrypointDefinition extends StoredDefinition {
    private static final String METHOD_FIELD = "method";
    private static final String PATH_FIELD = "path";
    private static final String PROCEDURE_NAME_FIELD = "procedureName";
    private static final String TIMEOUT_MS_FIELD = "timeoutMs";
    private static final String DEFINER_FIELD = "definer";
    private static final String DESCRIPTION_FIELD = "description";
    private static final String LIVE_FIELD = "live";

    private String method;
    private String path;
    private String procedureName;
    private long timeoutMs;
    private String definer;
    private String description;
    private boolean live;

    public EntrypointDefinition() {
    }

    public EntrypointDefinition(String name, String method, String path, String procedureName, long timeoutMs,
            boolean enabled, String definer, String description, long version, long createdAt, long updatedAt,
            String updatedBy) {
        super(name, enabled, version, createdAt, updatedAt, updatedBy);
        this.method = method;
        this.path = path;
        this.procedureName = procedureName;
        this.timeoutMs = timeoutMs;
        this.definer = definer;
        this.description = description;
    }

    public static EntrypointDefinition fromJsonObject(JsonObject object) {
        final var result = new EntrypointDefinition();
        result.readCommonFields(object);
        result.method = stringOrNull(object, METHOD_FIELD);
        result.path = stringOrNull(object, PATH_FIELD);
        result.procedureName = stringOrNull(object, PROCEDURE_NAME_FIELD);
        result.timeoutMs = longOrZero(object, TIMEOUT_MS_FIELD);
        result.definer = stringOrNull(object, DEFINER_FIELD);
        result.description = stringOrNull(object, DESCRIPTION_FIELD);
        result.live = booleanOrDefault(object, LIVE_FIELD, false);
        return result;
    }

    public JsonObject toJsonObject() {
        final var json = new JsonObject();
        json.add(NAME_FIELD, new JsonString(getName()));
        json.add(METHOD_FIELD, new JsonString(method));
        json.add(PATH_FIELD, new JsonString(path));
        json.add(PROCEDURE_NAME_FIELD, new JsonString(procedureName));
        json.add(TIMEOUT_MS_FIELD, new JsonNumber(timeoutMs));
        json.add(ENABLED_FIELD, JsonBoolean.of(isEnabled()));
        json.add(LIVE_FIELD, JsonBoolean.of(live));
        if (definer != null) {
            json.add(DEFINER_FIELD, new JsonString(definer));
        }
        if (description != null) {
            json.add(DESCRIPTION_FIELD, new JsonString(description));
        }
        json.add(VERSION_FIELD, new JsonNumber(getVersion()));
        writeAuditFields(json);
        return json;
    }

    public EntrypointDefinition disabledCopy(String reason, long at) {
        final var copy = fromJsonObject(toJsonObject());
        copy.markDisabled(reason, at);
        return copy;
    }

    public String getMethod() {
        return method;
    }

    public String getPath() {
        return path;
    }

    public String getProcedureName() {
        return procedureName;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public String getDefiner() {
        return definer;
    }

    public String getDescription() {
        return description;
    }

    public boolean isLive() {
        return live;
    }

    public EntrypointDefinition withLive(boolean streams) {
        live = streams;
        return this;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof EntrypointDefinition that)) {
            return false;
        }
        return timeoutMs == that.timeoutMs && live == that.live && isEnabled() == that.isEnabled()
                && getVersion() == that.getVersion() && getCreatedAt() == that.getCreatedAt()
                && getUpdatedAt() == that.getUpdatedAt() && Objects.equals(getName(), that.getName())
                && Objects.equals(method, that.method) && Objects.equals(path, that.path)
                && Objects.equals(procedureName, that.procedureName) && Objects.equals(definer, that.definer)
                && Objects.equals(description, that.description) && Objects.equals(getUpdatedBy(), that.getUpdatedBy())
                && Objects.equals(getDisabledReason(), that.getDisabledReason());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getName(), method, path, procedureName, timeoutMs, live, isEnabled(), definer, description,
                getVersion(), getCreatedAt(), getUpdatedAt(), getUpdatedBy(), getDisabledReason());
    }

    @Override
    public String toString() {
        return "EntrypointDefinition(name=" + getName() + ", method=" + method + ", path=" + path + ", procedureName="
                + procedureName + ", live=" + live + ", enabled=" + isEnabled() + ", definer=" + definer + ", version="
                + getVersion() + ")";
    }
}
