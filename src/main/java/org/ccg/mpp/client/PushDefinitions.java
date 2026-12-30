package org.ccg.mpp.client;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.io.LocalTrees;
import org.ccg.mpp.ioc.IocContainer;

public final class PushDefinitions {
    static final String SOURCE = "source";
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final String ID = "_id";
    private static final String NAME = "name";
    private static final String PROCEDURE_NAME = "procedureName";
    private static final String TIMEOUT = "timeoutMs";
    private static final String DESCRIPTION = "description";
    private static final String ENABLED = "enabled";
    private static final Set<String> ENTRYPOINT_FIELDS = Set.of(NAME, "method", "path", PROCEDURE_NAME, TIMEOUT,
            DESCRIPTION, ENABLED, "live");
    private static final Set<String> MIDDLEWARE_FIELDS = Set.of(NAME, "phase", "order", "match", PROCEDURE_NAME,
            TIMEOUT, DESCRIPTION, ENABLED);
    private static final Set<String> STATIC_MOUNT_FIELDS = Set.of(NAME, "pathPrefix", "directory", "indexFile",
            "fallbackFile", "cacheControl", "serveHidden", DESCRIPTION, ENABLED);
    private static final Set<String> SCHEDULE_FIELDS = Set.of(NAME, PROCEDURE_NAME, "cron", "intervalMs", "args",
            TIMEOUT, DESCRIPTION, ENABLED);
    private static final Set<String> TRIGGER_FIELDS = Set.of(NAME, PROCEDURE_NAME, "events", "timing", "mode",
            "allowCascade", TIMEOUT, ENABLED);

    private PushDefinitions() {
    }

    static String textOf(Path root, MirrorItem item) {
        final var file = LocalTrees.resolve(root, item.relativePath());
        try (var content = LocalTrees.open(file)) {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(content.readAllBytes()))
                    .toString();
        } catch (CharacterCodingException e) {
            throw invalid(item, "is not valid UTF-8");
        } catch (IOException e) {
            throw invalid(item, "cannot be read: " + e.getMessage());
        }
    }

    public static JsonObject requestFor(String project, MirrorItem item, String text) {
        return switch (item.kind()) {
            case SHARED_MODULE -> source(Requests.typed("SAVE_SHARED_MODULE"), item, text);
            case PROCEDURE -> source(Requests.onProject("SAVE_PROCEDURE", project), item, text);
            case SCHEMA -> schema(project, item, text);
            case TRIGGER -> {
                final var request = definition("SAVE_TRIGGER", project, item, text, TRIGGER_FIELDS);
                request.add(Requests.COLLECTION, new JsonString(item.collection()));
                yield request;
            }
            case SCHEDULE -> definition("SAVE_SCHEDULE", project, item, text, SCHEDULE_FIELDS);
            case ENTRYPOINT -> definition("SAVE_ENTRYPOINT", project, item, text, ENTRYPOINT_FIELDS);
            case MIDDLEWARE -> definition("SAVE_MIDDLEWARE", project, item, text, MIDDLEWARE_FIELDS);
            case STATIC_MOUNT -> definition("SAVE_STATIC_MOUNT", project, item, text, STATIC_MOUNT_FIELDS);
            case RESOURCE -> PushResources.definitionRequest(project, item, text);
            case SERVICE_SOURCE -> PushResources.sourceRequest(project, item, text);
            case DOCUMENT -> document(project, item, text);
            case INDEXES -> throw new IllegalArgumentException("a file of several requests: " + item.relativePath());
            case FILE -> throw new IllegalArgumentException("a file is written, not saved: " + item.relativePath());
        };
    }

    private static JsonObject source(JsonObject request, MirrorItem item, String text) {
        request.add(Requests.NAME, new JsonString(item.name()));
        request.add(SOURCE, new JsonString(text));
        return request;
    }

    private static JsonObject schema(String project, MirrorItem item, String text) {
        final var request = Requests.onCollection("SAVE_SCHEMA", project, item.collection());
        request.add("schema", objectOf(item, text));
        return request;
    }

    private static JsonObject definition(String type, String project, MirrorItem item, String text, Set<String> known) {
        final var fields = objectOf(item, text);
        requireKnown(item, fields, known);
        adoptName(item, fields, Requests.NAME);
        final var request = Requests.onProject(type, project);
        for (final var field : fields.entrySet()) {
            request.add(field.getKey(), field.getValue());
        }
        return request;
    }

    static void requireKnown(MirrorItem item, JsonObject fields, Set<String> known) {
        final var unknown = new ArrayList<String>();
        for (final var field : fields.entrySet()) {
            if (!known.contains(field.getKey())) {
                unknown.add("\"" + field.getKey() + "\"");
            }
        }
        if (!unknown.isEmpty()) {
            throw invalid(item, "unknown field(s) " + String.join(", ", unknown));
        }
    }

    private static JsonObject document(String project, MirrorItem item, String text) {
        final var document = objectOf(item, text);
        adoptName(item, document, ID);
        final var request = Requests.onCollection("SAVE", project, item.collection());
        request.add("document", document);
        return request;
    }

    static void adoptName(MirrorItem item, JsonObject fields, String key) {
        final var named = fields.get(key);
        if (named == null) {
            fields.add(key, new JsonString(item.name()));
            return;
        }
        if (!named.isJsonString() || !item.name().equals(named.asJsonString().getValue())) {
            throw invalid(item,
                    "\"" + key + "\" is " + eJson.toJson(named) + " but the file name says \"" + item.name() + "\"");
        }
    }

    static JsonObject objectOf(MirrorItem item, String text) {
        final JsonObject parsed;
        try {
            parsed = eJson.fromJson(text, JsonObject.class, Globals.CLIENT_MAX_REPLY_DEPTH);
        } catch (ClassCastException e) {
            throw invalid(item, "must hold a JSON object");
        } catch (RuntimeException | StackOverflowError e) {
            throw invalid(item, "is not valid JSON (" + e.getMessage() + ")");
        }
        if (parsed == null) {
            throw invalid(item, "must hold a JSON object");
        }
        return parsed;
    }

    static ClientException invalid(MirrorItem item, String problem) {
        return new ClientException("nothing was pushed: " + item.relativePath() + ": " + problem,
                ClientException.FAILED);
    }
}
