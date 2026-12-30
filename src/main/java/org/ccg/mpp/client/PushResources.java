package org.ccg.mpp.client;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;

final class PushResources {
    static final String RESOURCES = "resources";
    static final String SECRET_VALUE_REFUSAL = "a secret's value never goes in the mirror: set it with a client"
            + " (SAVE_RESOURCE, or MPP: Set Secret Value... in VS Code)";
    static final String NEW_SECRET_REFUSAL = "a secret is created with a client (SAVE_RESOURCE with its value),"
            + " never from the mirror";
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final String SAVE_RESOURCE = "SAVE_RESOURCE";
    private static final String KIND = "kind";
    private static final String VALUE = "value";
    private static final String SOURCE = "source";
    private static final String OPTIONS = "options";
    private static final String DESCRIPTION = "description";
    private static final String ENABLED = "enabled";
    private static final String CONFIG = "CONFIG";
    private static final String SECRET = "SECRET";
    private static final String SERVICE = "SERVICE";
    private static final Map<String, Set<String>> FIELDS = Map.of(CONFIG,
            Set.of(Requests.NAME, KIND, DESCRIPTION, ENABLED, VALUE), SECRET,
            Set.of(Requests.NAME, KIND, DESCRIPTION, ENABLED), SERVICE,
            Set.of(Requests.NAME, KIND, DESCRIPTION, ENABLED, OPTIONS));

    private final String project;
    private final Map<String, JsonObject> current;
    private final Map<String, JsonObject> definitions = new HashMap<>();
    private final Map<String, String> sources = new HashMap<>();
    private final Map<String, String> resolved = new HashMap<>();

    PushResources(String project, Map<String, JsonObject> current) {
        this.project = project;
        this.current = current;
    }

    static boolean isResource(MirrorItem item) {
        return item.kind() == MirrorItem.Kind.RESOURCE || item.kind() == MirrorItem.Kind.SERVICE_SOURCE;
    }

    static JsonObject definitionRequest(String project, MirrorItem item, String text) {
        final var fields = PushDefinitions.objectOf(item, text);
        final var kind = fields.get(KIND);
        final var known = kind != null && kind.isJsonString() ? FIELDS.get(kind.asJsonString().getValue()) : null;
        if (known == null) {
            throw PushDefinitions.invalid(item, "\"kind\" must be one of CONFIG, SECRET, SERVICE");
        }
        final var kindName = kind.asJsonString().getValue();
        if (SECRET.equals(kindName) && fields.has(VALUE)) {
            throw PushDefinitions.invalid(item, SECRET_VALUE_REFUSAL);
        }
        if (CONFIG.equals(kindName) && !fields.has(VALUE)) {
            throw PushDefinitions.invalid(item, "\"value\" is required");
        }
        PushDefinitions.requireKnown(item, fields, known);
        PushDefinitions.adoptName(item, fields, Requests.NAME);
        requireType(item, fields, DESCRIPTION, "a string", fields.get(DESCRIPTION) instanceof JsonString);
        requireType(item, fields, ENABLED, "a boolean", fields.get(ENABLED) instanceof JsonBoolean);
        requireType(item, fields, OPTIONS, "an object", fields.get(OPTIONS) instanceof JsonObject);
        return save(project, item.name(), kindName, fields, null);
    }

    private static void requireType(MirrorItem item, JsonObject fields, String key, String expected, boolean typed) {
        final var value = fields.get(key);
        if (value != null && !value.isJsonNull() && !typed) {
            throw PushDefinitions.invalid(item, "\"" + key + "\" must be " + expected);
        }
    }

    static JsonObject sourceRequest(String project, MirrorItem item, String text) {
        final var request = Requests.onProject(SAVE_RESOURCE, project);
        request.add(Requests.NAME, new JsonString(item.name()));
        request.add(KIND, new JsonString(SERVICE));
        request.add(SOURCE, new JsonString(text));
        return request;
    }

    void addLocal(MirrorItem item, JsonObject local) {
        if (item.kind() == MirrorItem.Kind.RESOURCE) {
            definitions.put(item.name(), local);
        } else {
            sources.put(item.name(), Connection.stringOf(local, SOURCE));
        }
    }

    JsonObject resolved(MirrorItem item, JsonObject local) {
        final var existing = current.get(item.name());
        final var request = item.kind() == MirrorItem.Kind.SERVICE_SOURCE
                ? withSource(item, local, existing)
                : withDefinition(item, local, existing);
        final var json = eJson.toJson(request);
        return json.equals(resolved.put(item.name(), json)) ? null : request;
    }

    private JsonObject withSource(MirrorItem item, JsonObject local, JsonObject existing) {
        final var source = Connection.stringOf(local, SOURCE);
        if (existing != null) {
            requireService(item, Connection.stringOf(existing, KIND));
            return save(project, item.name(), SERVICE, existing, source);
        }
        final var definition = definitions.get(item.name());
        if (definition == null) {
            throw PushDefinitions.invalid(item,
                    "create " + MirrorLayout.resourcePathOf(MirrorItem.Kind.RESOURCE, item.name())
                            + " with \"kind\": \"SERVICE\" first");
        }
        requireService(item, Connection.stringOf(definition, KIND));
        return save(project, item.name(), SERVICE, definition, source);
    }

    private JsonObject withDefinition(MirrorItem item, JsonObject local, JsonObject existing) {
        final var kind = Connection.stringOf(local, KIND);
        if (SECRET.equals(kind) && existing == null) {
            throw PushDefinitions.invalid(item, NEW_SECRET_REFUSAL);
        }
        if (!SERVICE.equals(kind)) {
            return save(project, item.name(), kind, local, null);
        }
        var source = sources.get(item.name());
        if (source == null && existing != null && SERVICE.equals(Connection.stringOf(existing, KIND))) {
            source = Connection.stringOf(existing, SOURCE);
        }
        if (source == null) {
            throw PushDefinitions.invalid(item, "a service needs its source in "
                    + MirrorLayout.resourcePathOf(MirrorItem.Kind.SERVICE_SOURCE, item.name()));
        }
        return save(project, item.name(), SERVICE, local, source);
    }

    private static void requireService(MirrorItem item, String kind) {
        if (!SERVICE.equals(kind)) {
            throw PushDefinitions.invalid(item,
                    item.name() + " is a " + kind.toLowerCase(Locale.ROOT) + ", and only a service has a .js source");
        }
    }

    private static JsonObject save(String project, String name, String kind, JsonObject from, String source) {
        final var request = Requests.onProject(SAVE_RESOURCE, project);
        request.add(Requests.NAME, new JsonString(name));
        request.add(KIND, new JsonString(kind));
        final var description = from.get(DESCRIPTION);
        if (description != null && description.isJsonString()) {
            request.add(DESCRIPTION, description);
        }
        final var enabled = from.get(ENABLED);
        if (enabled != null && enabled.isJsonBoolean()) {
            request.add(ENABLED, enabled);
        }
        if (CONFIG.equals(kind)) {
            request.add(VALUE, from.get(VALUE));
        }
        if (source != null) {
            request.add(SOURCE, new JsonString(source));
        }
        if (SERVICE.equals(kind)) {
            final var options = from.get(OPTIONS);
            if (options != null && options.isJsonObject() && !options.asJsonObject().isEmpty()) {
                request.add(OPTIONS, options);
            }
        }
        return request;
    }
}
