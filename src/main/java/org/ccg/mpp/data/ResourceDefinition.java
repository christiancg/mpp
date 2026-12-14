package org.ccg.mpp.data;

import static org.ccg.mpp.data.JsonFieldReader.stringOrNull;

import java.util.Objects;
import java.util.Set;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public class ResourceDefinition extends StoredDefinition {
    public static final String CONFIG = "config";
    public static final String SECRET = "secret";
    public static final String SERVICE = "service";
    public static final Set<String> KINDS = Set.of(CONFIG, SECRET, SERVICE);
    public static final String DEFINER_FIELD = "definer";
    private static final String KIND_FIELD = "kind";
    private static final String DESCRIPTION_FIELD = "description";
    private static final String BODY_FIELD = "body";

    private String kind;
    private String description;
    private JsonObject body;

    public ResourceDefinition() {
    }

    public ResourceDefinition(String name, String kind, boolean enabled, String description, JsonObject body,
            long version, long createdAt, long updatedAt, String updatedBy) {
        super(name, enabled, version, createdAt, updatedAt, updatedBy);
        this.kind = kind;
        this.description = description;
        this.body = body.deepCopy();
    }

    public static ResourceDefinition fromJsonObject(JsonObject object) {
        final var result = new ResourceDefinition();
        result.readCommonFields(object);
        final var kind = stringOrNull(object, KIND_FIELD);
        if (kind == null || !KINDS.contains(kind)) {
            throw new IllegalArgumentException(
                    "Resource '" + result.getName() + "' has an unknown kind '" + kind + "'");
        }
        final var body = object.get(BODY_FIELD);
        if (body == null || !body.isJsonObject()) {
            throw new IllegalArgumentException("Resource '" + result.getName() + "' has no body");
        }
        result.kind = kind;
        result.description = stringOrNull(object, DESCRIPTION_FIELD);
        result.body = body.asJsonObject().deepCopy();
        return result;
    }

    public JsonObject toJsonObject() {
        final var json = new JsonObject();
        json.add(NAME_FIELD, new JsonString(getName()));
        json.add(KIND_FIELD, new JsonString(kind));
        json.add(ENABLED_FIELD, JsonBoolean.of(isEnabled()));
        if (description != null) {
            json.add(DESCRIPTION_FIELD, new JsonString(description));
        }
        json.add(VERSION_FIELD, new JsonNumber(getVersion()));
        json.add(BODY_FIELD, body.deepCopy());
        writeAuditFields(json);
        return json;
    }

    public ResourceDefinition disabledCopy(String reason, long at) {
        final var copy = fromJsonObject(toJsonObject());
        copy.markDisabled(reason, at);
        return copy;
    }

    public String getKind() {
        return kind;
    }

    public String getDescription() {
        return description;
    }

    public JsonObject getBody() {
        return body.deepCopy();
    }

    public String bodyString(String field) {
        return stringOrNull(body, field);
    }

    public JsonBaseElement bodyValue(String field) {
        final var value = body.get(field);
        return value == null ? null : value.deepCopy();
    }

    public String getDefiner() {
        return bodyString(DEFINER_FIELD);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ResourceDefinition that)) {
            return false;
        }
        return isEnabled() == that.isEnabled() && getVersion() == that.getVersion()
                && getCreatedAt() == that.getCreatedAt() && getUpdatedAt() == that.getUpdatedAt()
                && Objects.equals(getName(), that.getName()) && Objects.equals(kind, that.kind)
                && Objects.equals(description, that.description) && Objects.equals(body, that.body)
                && Objects.equals(getUpdatedBy(), that.getUpdatedBy())
                && Objects.equals(getDisabledReason(), that.getDisabledReason());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getName(), kind, isEnabled(), description, body, getVersion(), getCreatedAt(),
                getUpdatedAt(), getUpdatedBy(), getDisabledReason());
    }

    @Override
    public String toString() {
        return "ResourceDefinition(name=" + getName() + ", kind=" + kind + ", enabled=" + isEnabled() + ", version="
                + getVersion() + ")";
    }
}
