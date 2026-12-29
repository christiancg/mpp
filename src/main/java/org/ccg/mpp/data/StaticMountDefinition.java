package org.ccg.mpp.data;

import static org.ccg.mpp.data.JsonFieldReader.booleanOrDefault;
import static org.ccg.mpp.data.JsonFieldReader.stringOrNull;

import java.util.Objects;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public class StaticMountDefinition extends StoredDefinition {
    public static final String DEFAULT_INDEX_FILE = "index.html";
    public static final String DEFAULT_CACHE_CONTROL = "no-cache";
    private static final String PATH_PREFIX_FIELD = "pathPrefix";
    private static final String DIRECTORY_FIELD = "directory";
    private static final String INDEX_FILE_FIELD = "indexFile";
    private static final String FALLBACK_FILE_FIELD = "fallbackFile";
    private static final String CACHE_CONTROL_FIELD = "cacheControl";
    private static final String SERVE_HIDDEN_FIELD = "serveHidden";
    private static final String DEFINER_FIELD = "definer";
    private static final String DESCRIPTION_FIELD = "description";

    public record Serving(String pathPrefix, String directory, String indexFile, String fallbackFile,
            String cacheControl, boolean serveHidden) {
    }

    private Serving serving;
    private String definer;
    private String description;

    public StaticMountDefinition() {
    }

    public StaticMountDefinition(String name, Serving serving, boolean enabled, String definer, String description,
            long version, long createdAt, long updatedAt, String updatedBy) {
        super(name, enabled, version, createdAt, updatedAt, updatedBy);
        this.serving = serving;
        this.definer = definer;
        this.description = description;
    }

    public static StaticMountDefinition fromJsonObject(JsonObject object) {
        final var result = new StaticMountDefinition();
        result.readCommonFields(object);
        final var indexFile = object.has(INDEX_FILE_FIELD)
                ? stringOrNull(object, INDEX_FILE_FIELD)
                : DEFAULT_INDEX_FILE;
        final var cacheControl = stringOrNull(object, CACHE_CONTROL_FIELD);
        result.serving = new Serving(stringOrNull(object, PATH_PREFIX_FIELD), stringOrNull(object, DIRECTORY_FIELD),
                indexFile, stringOrNull(object, FALLBACK_FILE_FIELD),
                cacheControl == null ? DEFAULT_CACHE_CONTROL : cacheControl,
                booleanOrDefault(object, SERVE_HIDDEN_FIELD, false));
        result.definer = stringOrNull(object, DEFINER_FIELD);
        result.description = stringOrNull(object, DESCRIPTION_FIELD);
        return result;
    }

    public JsonObject toJsonObject() {
        final var json = new JsonObject();
        json.add(NAME_FIELD, new JsonString(getName()));
        json.add(PATH_PREFIX_FIELD, new JsonString(serving.pathPrefix()));
        json.add(DIRECTORY_FIELD, new JsonString(serving.directory()));
        json.add(INDEX_FILE_FIELD, stringOrJsonNull(serving.indexFile()));
        json.add(FALLBACK_FILE_FIELD, stringOrJsonNull(serving.fallbackFile()));
        json.add(CACHE_CONTROL_FIELD, new JsonString(serving.cacheControl()));
        json.add(SERVE_HIDDEN_FIELD, JsonBoolean.of(serving.serveHidden()));
        json.add(ENABLED_FIELD, JsonBoolean.of(isEnabled()));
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

    private static JsonBaseElement stringOrJsonNull(String value) {
        return value == null ? JsonNull.INSTANCE : new JsonString(value);
    }

    public StaticMountDefinition disabledCopy(String reason, long at) {
        final var copy = fromJsonObject(toJsonObject());
        copy.markDisabled(reason, at);
        return copy;
    }

    public Serving getServing() {
        return serving;
    }

    public String getPathPrefix() {
        return serving.pathPrefix();
    }

    public String getDefiner() {
        return definer;
    }

    public String getDescription() {
        return description;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof StaticMountDefinition that)) {
            return false;
        }
        return isEnabled() == that.isEnabled() && getVersion() == that.getVersion()
                && getCreatedAt() == that.getCreatedAt() && getUpdatedAt() == that.getUpdatedAt()
                && Objects.equals(getName(), that.getName()) && Objects.equals(serving, that.serving)
                && Objects.equals(definer, that.definer) && Objects.equals(description, that.description)
                && Objects.equals(getUpdatedBy(), that.getUpdatedBy())
                && Objects.equals(getDisabledReason(), that.getDisabledReason());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getName(), serving, isEnabled(), definer, description, getVersion(), getCreatedAt(),
                getUpdatedAt(), getUpdatedBy(), getDisabledReason());
    }

    @Override
    public String toString() {
        return "StaticMountDefinition(name=" + getName() + ", pathPrefix=" + serving.pathPrefix() + ", directory="
                + serving.directory() + ", enabled=" + isEnabled() + ", definer=" + definer + ", version="
                + getVersion() + ")";
    }
}
