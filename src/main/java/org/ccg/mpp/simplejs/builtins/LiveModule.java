package org.ccg.mpp.simplejs.builtins;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.host.LiveDecision;
import org.ccg.mpp.simplejs.values.EJsonInterop;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class LiveModule {
    private static final String COLLECTION = "collection";
    private static final String PIPELINE = "pipeline";
    private static final String PROJECT = "project";
    private static final String HEADERS = "headers";
    private static final String WHILE = "while";
    private static final Set<String> QUERY_KEYS = Set.of(COLLECTION, PIPELINE, PROJECT);
    private static final Set<String> OPTION_KEYS = Set.of(HEADERS, WHILE);
    private static final Set<String> STREAM_OWNED_HEADERS = Set.of("content-type", "cache-control");
    private static final Pattern EVENT_NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private LiveModule() {
    }

    public static JsObject create(LiveDecision decision, InterpreterOps ops) {
        final var module = new JsObject();
        module.set("stream", new JsNativeFunction("stream", (_, args) -> {
            final var queries = queriesOf(EJsonInterop.toHostPayload(argument(args, 0), ops), decision.maxQueries());
            final var options = objectOrEmpty(EJsonInterop.toHostPayload(argument(args, 1), ops), "stream() options");
            for (final var key : options.entrySet().stream().map(Map.Entry::getKey).toList()) {
                if (!OPTION_KEYS.contains(key)) {
                    throw new TypeErrorException("stream() options do not accept '" + key + "'; use headers or while");
                }
            }
            final var headers = headersOf(objectOrEmpty(options.get(HEADERS), "stream() headers"));
            final var whileValue = options.get(WHILE);
            final var whileQuery = whileValue == null || whileValue.isJsonNull()
                    ? null
                    : queryOf(whileValue, "stream() while");
            try {
                decision.decide(new LiveDecision.Stream(queries, headers, whileQuery));
            } catch (IllegalStateException alreadyCalled) {
                throw new TypeErrorException(alreadyCalled.getMessage());
            }
            return JsUndefined.getInstance();
        }));
        return module;
    }

    private static JsValue argument(List<JsValue> args, int index) {
        return index < args.size() ? args.get(index) : JsUndefined.getInstance();
    }

    private static Map<String, LiveDecision.LiveQuery> queriesOf(JsonBaseElement value, int maxQueries) {
        if (value == null || !value.isJsonObject()) {
            throw new TypeErrorException("stream() needs a query, or an object of named queries");
        }
        final var object = value.asJsonObject();
        final var collection = object.get(COLLECTION);
        if (collection != null && collection.isJsonString()) {
            return Map.of(LiveDecision.DEFAULT_EVENT, queryOf(object, "stream() query"));
        }
        if (object.isEmpty()) {
            throw new TypeErrorException("stream() needs at least one query");
        }
        if (object.size() > maxQueries) {
            throw new RangeErrorException("stream() names " + object.size()
                    + " queries, more than maxLiveQueriesPerStream (" + maxQueries + ")");
        }
        final var queries = new LinkedHashMap<String, LiveDecision.LiveQuery>();
        for (final var entry : object.entrySet()) {
            final var name = entry.getKey();
            if (!EVENT_NAME.matcher(name).matches() || LiveDecision.END_EVENT.equals(name)) {
                throw new TypeErrorException("stream(): '" + name
                        + "' is not a valid event name; use 1 to 64 letters, digits, '_' or '-', and not 'end'");
            }
            queries.put(name, queryOf(entry.getValue(), "stream() query '" + name + "'"));
        }
        return queries;
    }

    private static LiveDecision.LiveQuery queryOf(JsonBaseElement value, String what) {
        if (value == null || !value.isJsonObject()) {
            throw new TypeErrorException(what + " must be an object with collection and pipeline");
        }
        final var query = value.asJsonObject();
        for (final var key : query.entrySet().stream().map(Map.Entry::getKey).toList()) {
            if (!QUERY_KEYS.contains(key)) {
                throw new TypeErrorException(
                        what + " does not accept '" + key + "'; use collection, pipeline or project");
            }
        }
        final var collection = query.get(COLLECTION);
        if (collection == null || !collection.isJsonString()) {
            throw new TypeErrorException(what + " needs a string collection");
        }
        final var pipeline = query.get(PIPELINE);
        if (pipeline == null || !pipeline.isJsonArray()) {
            throw new TypeErrorException(what + " needs a pipeline, an array of steps");
        }
        final var project = query.get(PROJECT);
        if (project != null && !project.isJsonNull() && !project.isJsonString()) {
            throw new TypeErrorException(what + ": project must be a string");
        }
        final var projectName = project == null || project.isJsonNull() ? null : project.asJsonString().getValue();
        return new LiveDecision.LiveQuery(projectName, collection.asJsonString().getValue(), pipeline.asJsonArray());
    }

    private static JsonObject objectOrEmpty(JsonBaseElement value, String what) {
        if (value == null || value.isJsonNull()) {
            return new JsonObject();
        }
        if (!value.isJsonObject()) {
            throw new TypeErrorException(what + " must be an object");
        }
        return value.asJsonObject();
    }

    private static JsonObject headersOf(JsonObject headers) {
        for (final var entry : headers.entrySet()) {
            if (STREAM_OWNED_HEADERS.contains(entry.getKey().toLowerCase(Locale.ROOT))) {
                throw new TypeErrorException("stream() headers: '" + entry.getKey() + "' is set by the server");
            }
            if (!isHeaderValue(entry.getValue())) {
                throw new TypeErrorException("stream() headers: the value of '" + entry.getKey()
                        + "' must be a string or a non-empty array of strings");
            }
        }
        return headers;
    }

    private static boolean isHeaderValue(JsonBaseElement value) {
        if (value.isJsonString()) {
            return true;
        }
        if (!value.isJsonArray() || value.asJsonArray().isEmpty()) {
            return false;
        }
        for (final var item : value.asJsonArray()) {
            if (!item.isJsonString()) {
                return false;
            }
        }
        return true;
    }
}
