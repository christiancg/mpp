package org.ccg.mpp.data;

import static org.ccg.mpp.data.JsonFieldReader.booleanOrDefault;
import static org.ccg.mpp.data.JsonFieldReader.longOrZero;
import static org.ccg.mpp.data.JsonFieldReader.stringOrNull;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public class TriggerDefinition extends StoredDefinition {
    public static final String MODE_DOCUMENT = "document";
    public static final String MODE_BATCH = "batch";
    public static final String TIMING_AFTER = "after";
    public static final String TIMING_BEFORE = "before";

    private static final String TRIGGERS_FIELD = "triggers";
    private static final String EVENTS_FIELD = "events";
    private static final String PROCEDURE_NAME_FIELD = "procedureName";
    private static final String MODE_FIELD = "mode";
    private static final String TIMING_FIELD = "timing";
    private static final String ALLOW_CASCADE_FIELD = "allowCascade";
    private static final String TIMEOUT_MS_FIELD = "timeoutMs";
    private static final String DEFINER_FIELD = "definer";

    private Set<EventType> events;
    private String procedureName;
    private String mode;
    private String timing;
    private boolean allowCascade;
    private long timeoutMs;
    private String definer;

    public TriggerDefinition() {
        this.events = new LinkedHashSet<>();
        this.mode = MODE_DOCUMENT;
        this.timing = TIMING_AFTER;
    }

    public TriggerDefinition(String name, Set<EventType> events, String procedureName, String mode,
            boolean allowCascade, boolean enabled, String definer, long version, long createdAt, long updatedAt,
            String updatedBy) {
        this(name, events, procedureName, mode, TIMING_AFTER, allowCascade, enabled, definer, version, createdAt,
                updatedAt, updatedBy);
    }

    public TriggerDefinition(String name, Set<EventType> events, String procedureName, String mode, String timing,
            boolean allowCascade, boolean enabled, String definer, long version, long createdAt, long updatedAt,
            String updatedBy) {
        this(name, events, procedureName, mode, timing, allowCascade, 0L, enabled, definer, version, createdAt,
                updatedAt, updatedBy);
    }

    public TriggerDefinition(String name, Set<EventType> events, String procedureName, String mode, String timing,
            boolean allowCascade, long timeoutMs, boolean enabled, String definer, long version, long createdAt,
            long updatedAt, String updatedBy) {
        super(name, enabled, version, createdAt, updatedAt, updatedBy);
        this.events = events == null ? new LinkedHashSet<>() : events;
        this.procedureName = procedureName;
        this.mode = mode == null ? MODE_DOCUMENT : mode;
        this.timing = timing == null ? TIMING_AFTER : timing;
        this.allowCascade = allowCascade;
        this.timeoutMs = timeoutMs;
        this.definer = definer;
    }

    public static TriggerDefinition fromJsonObject(JsonObject object) {
        final var result = new TriggerDefinition();
        result.readCommonFields(object);
        result.events = new LinkedHashSet<>();
        if (object.has(EVENTS_FIELD) && object.get(EVENTS_FIELD).isJsonArray()) {
            for (final var element : object.get(EVENTS_FIELD).asJsonArray().asList()) {
                result.events.add(EventType.valueOf(element.asJsonString().getValue()));
            }
        }
        result.procedureName = stringOrNull(object, PROCEDURE_NAME_FIELD);
        final var mode = stringOrNull(object, MODE_FIELD);
        result.mode = mode == null ? MODE_DOCUMENT : mode;
        final var timing = stringOrNull(object, TIMING_FIELD);
        result.timing = timing == null ? TIMING_AFTER : timing;
        result.allowCascade = booleanOrDefault(object, ALLOW_CASCADE_FIELD, false);
        result.timeoutMs = longOrZero(object, TIMEOUT_MS_FIELD);
        result.definer = stringOrNull(object, DEFINER_FIELD);
        return result;
    }

    public JsonObject toJsonObject() {
        final var json = new JsonObject();
        json.add(NAME_FIELD, new JsonString(getName()));
        final var eventsArray = new JsonArray();
        events.forEach(event -> eventsArray.add(new JsonString(event.name())));
        json.add(EVENTS_FIELD, eventsArray);
        json.add(PROCEDURE_NAME_FIELD, new JsonString(procedureName));
        json.add(MODE_FIELD, new JsonString(mode));
        json.add(TIMING_FIELD, new JsonString(timing));
        json.add(ALLOW_CASCADE_FIELD, JsonBoolean.of(allowCascade));
        if (timeoutMs > 0) {
            json.add(TIMEOUT_MS_FIELD, new JsonNumber(timeoutMs));
        }
        json.add(ENABLED_FIELD, JsonBoolean.of(isEnabled()));
        if (definer != null) {
            json.add(DEFINER_FIELD, new JsonString(definer));
        }
        json.add(VERSION_FIELD, new JsonNumber(getVersion()));
        writeAuditFields(json);
        return json;
    }

    public static JsonObject toFileJson(List<TriggerDefinition> definitions) {
        final var array = new JsonArray();
        definitions.forEach(definition -> array.add(definition.toJsonObject()));
        final var file = new JsonObject();
        file.add(TRIGGERS_FIELD, array);
        return file;
    }

    public static List<TriggerDefinition> fromFileJson(JsonObject file) {
        final var result = new ArrayList<TriggerDefinition>();
        if (file.has(TRIGGERS_FIELD) && file.get(TRIGGERS_FIELD).isJsonArray()) {
            for (final var element : file.get(TRIGGERS_FIELD).asJsonArray().asList()) {
                result.add(fromJsonObject(element.asJsonObject()));
            }
        }
        return result;
    }

    public Set<EventType> getEvents() {
        return events;
    }

    public String getProcedureName() {
        return procedureName;
    }

    public String getMode() {
        return mode;
    }

    public boolean isBatchMode() {
        return MODE_BATCH.equals(mode);
    }

    public String getTiming() {
        return timing;
    }

    public boolean isBefore() {
        return TIMING_BEFORE.equals(timing);
    }

    public boolean isAllowCascade() {
        return allowCascade;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public String getDefiner() {
        return definer;
    }

    public TriggerDefinition disabledCopy(String reason, long at) {
        final var copy = fromJsonObject(toJsonObject());
        copy.markDisabled(reason, at);
        return copy;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (!(o instanceof TriggerDefinition that))
            return false;
        return allowCascade == that.allowCascade && timeoutMs == that.timeoutMs && isEnabled() == that.isEnabled()
                && getVersion() == that.getVersion() && getCreatedAt() == that.getCreatedAt()
                && getUpdatedAt() == that.getUpdatedAt() && Objects.equals(getName(), that.getName())
                && Objects.equals(events, that.events) && Objects.equals(procedureName, that.procedureName)
                && Objects.equals(mode, that.mode) && Objects.equals(timing, that.timing)
                && Objects.equals(definer, that.definer) && Objects.equals(getUpdatedBy(), that.getUpdatedBy());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getName(), events, procedureName, mode, timing, allowCascade, timeoutMs, isEnabled(),
                definer, getVersion(), getCreatedAt(), getUpdatedAt(), getUpdatedBy());
    }

    @Override
    public String toString() {
        return "TriggerDefinition(name=" + getName() + ", events=" + events + ", procedureName=" + procedureName
                + ", mode=" + mode + ", timing=" + timing + ", allowCascade=" + allowCascade + ", timeoutMs="
                + timeoutMs + ", enabled=" + isEnabled() + ", definer=" + definer + ", version=" + getVersion() + ")";
    }
}
