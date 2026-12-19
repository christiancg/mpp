package org.ccg.mpp.unit.client.support;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;

public final class FakeSource {
    public static final String SNAPSHOT_ID = "6f1c0d2e-4b7a-4c1e-9f3a-2d5e8b7c6a10";
    private static final EJson eJson = IocContainer.get(EJson.class);

    private final Map<String, List<String>> collections = new LinkedHashMap<>();
    private final Map<String, List<JsonObject>> documents = new LinkedHashMap<>();
    private final Map<String, List<String>> indexes = new LinkedHashMap<>();
    private final Map<String, List<String>> uniqueIndexes = new LinkedHashMap<>();
    private final Map<String, List<String>> textIndexes = new LinkedHashMap<>();
    private final Map<String, String> schemas = new LinkedHashMap<>();
    private final Map<String, List<String>> procedures = new LinkedHashMap<>();
    private final Map<String, List<String>> triggers = new LinkedHashMap<>();
    private final Map<String, List<String>> schedules = new LinkedHashMap<>();
    private final Map<String, List<String>> entrypoints = new LinkedHashMap<>();
    private final Map<String, List<String>> middlewares = new LinkedHashMap<>();
    private final Map<String, List<String>> mounts = new LinkedHashMap<>();
    private final Map<String, List<String>> resources = new LinkedHashMap<>();

    public FakeSource project(String project, String... collectionNames) {
        collections.put(project, List.of(collectionNames));
        return this;
    }

    public FakeSource documents(String project, String collection, int count, int padding) {
        final var list = new ArrayList<JsonObject>();
        for (var i = 0; i < count; i++) {
            final var document = new JsonObject();
            document.add("_id", new JsonString(collection + "-" + i));
            document.add("pad", new JsonString("x".repeat(padding)));
            list.add(document);
        }
        documents.put(project + "." + collection, list);
        return this;
    }

    public FakeSource index(String project, String collection, String... fields) {
        indexes.put(project + "." + collection, List.of(fields));
        return this;
    }

    public void uniqueIndex(String project, String collection, String indexName) {
        uniqueIndexes.put(project + "." + collection, List.of(indexName));
    }

    public void textIndex(String project, String collection, String fieldName) {
        textIndexes.put(project + "." + collection, List.of(fieldName));
    }

    public FakeSource schema(String project, String collection, String schema) {
        schemas.put(project + "." + collection, schema);
        return this;
    }

    public FakeSource procedure(String project, String json) {
        procedures.computeIfAbsent(project, ignored -> new ArrayList<>()).add(json);
        return this;
    }

    public FakeSource trigger(String project, String json) {
        triggers.computeIfAbsent(project, ignored -> new ArrayList<>()).add(json);
        return this;
    }

    public FakeSource entrypoint(String project, String json) {
        entrypoints.computeIfAbsent(project, ignored -> new ArrayList<>()).add(json);
        return this;
    }

    public FakeSource middleware(String project, String json) {
        middlewares.computeIfAbsent(project, ignored -> new ArrayList<>()).add(json);
        return this;
    }

    public FakeSource mount(String project, String json) {
        mounts.computeIfAbsent(project, ignored -> new ArrayList<>()).add(json);
        return this;
    }

    public FakeSource resource(String project, String json) {
        resources.computeIfAbsent(project, ignored -> new ArrayList<>()).add(json);
        return this;
    }

    public FakeSource schedule(String project, String json) {
        schedules.computeIfAbsent(project, ignored -> new ArrayList<>()).add(json);
        return this;
    }

    public void serveOn(FakeLineServer server) {
        server.respond("LIST_PROJECTS", ignored -> FakeLineServer.ok("LIST_PROJECTS",
                "\"projects\":" + strings(List.copyOf(collections.keySet()))));
        server.respond("LIST_COLLECTIONS", request -> {
            final var names = collections.get(project(request));
            return names == null
                    ? FakeLineServer.error("LIST_COLLECTIONS", "NOT_FOUND", "404-4")
                    : FakeLineServer.ok("LIST_COLLECTIONS", "\"collections\":" + strings(names));
        });
        server.respond("GET_PROJECT_STATS", ignored -> FakeLineServer.ok("GET_PROJECT_STATS", "\"stats\":" + stats()));
        server.respond("START_SNAPSHOT", this::startSnapshot);
        server.respond("READ_SNAPSHOT", this::page);
        server.respond("RELEASE_SNAPSHOT", ignored -> FakeLineServer.ok("RELEASE_SNAPSHOT", "\"done\":true"));
        server.respond("GET_SCHEMA", request -> {
            final var schema = schemas.get(project(request) + "." + collection(request));
            return schema == null
                    ? FakeLineServer.error("GET_SCHEMA", "NOT_FOUND", "404-12")
                    : FakeLineServer.ok("GET_SCHEMA", "\"schema\":" + schema);
        });
        server.respond("LIST_PROCEDURES", request -> FakeLineServer.ok("LIST_PROCEDURES",
                "\"procedures\":[" + String.join(",", procedures.getOrDefault(project(request), List.of())) + "]"));
        server.respond("LIST_TRIGGERS", request -> FakeLineServer.ok("LIST_TRIGGERS",
                "\"triggers\":[" + String.join(",", triggers.getOrDefault(project(request), List.of())) + "]"));
        server.respond("LIST_SCHEDULES", request -> FakeLineServer.ok("LIST_SCHEDULES",
                "\"schedules\":[" + String.join(",", schedules.getOrDefault(project(request), List.of())) + "]"));
        server.respond("LIST_ENTRYPOINTS", request -> FakeLineServer.ok("LIST_ENTRYPOINTS",
                "\"entrypoints\":[" + String.join(",", entrypoints.getOrDefault(project(request), List.of())) + "]"));
        server.respond("LIST_MIDDLEWARES", request -> FakeLineServer.ok("LIST_MIDDLEWARES",
                "\"middlewares\":[" + String.join(",", middlewares.getOrDefault(project(request), List.of())) + "]"));
        server.respond("LIST_STATIC_MOUNTS", request -> FakeLineServer.ok("LIST_STATIC_MOUNTS",
                "\"mounts\":[" + String.join(",", mounts.getOrDefault(project(request), List.of())) + "]"));
        server.respond("LIST_RESOURCES", request -> FakeLineServer.ok("LIST_RESOURCES",
                "\"resources\":[" + String.join(",", resources.getOrDefault(project(request), List.of())) + "]"));
    }

    public String startSnapshot(JsonObject request) {
        final var project = project(request);
        final var existing = collections.getOrDefault(project, List.of());
        final var captured = new ArrayList<String>();
        for (final var name : request.get("collectionNames").asJsonArray()) {
            if (existing.contains(name.asJsonString().getValue())) {
                captured.add(name.asJsonString().getValue());
            }
        }
        return FakeLineServer.ok("START_SNAPSHOT",
                "\"snapshotId\":\"" + SNAPSHOT_ID + "\",\"collectionNames\":" + strings(captured));
    }

    public String page(JsonObject request) {
        final var afterId = Connection.stringOf(request, "afterId");
        final var limit = request.get("limit").asJsonNumber().getValue().intValue();
        final var sorted = sortedDocuments(project(request) + "." + collection(request));
        var start = 0;
        while (afterId != null && start < sorted.size() && idOf(sorted.get(start)).compareTo(afterId) <= 0) {
            start++;
        }
        final var end = Math.min(sorted.size(), start + limit);
        final var results = new JsonArray();
        for (final var document : sorted.subList(start, end)) {
            results.add(document);
        }
        final var lastId = end > start ? "\"" + idOf(sorted.get(end - 1)) + "\"" : "null";
        return FakeLineServer.ok("READ_SNAPSHOT", "\"results\":" + eJson.toJson(results) + ",\"lastId\":" + lastId
                + ",\"done\":" + (end == sorted.size()));
    }

    public List<String> sortedIds(String project, String collection) {
        return sortedDocuments(project + "." + collection).stream().map(FakeSource::idOf).toList();
    }

    private List<JsonObject> sortedDocuments(String key) {
        final var sorted = new ArrayList<>(documents.getOrDefault(key, List.of()));
        sorted.sort(Comparator.comparing(FakeSource::idOf));
        return sorted;
    }

    private static String idOf(JsonObject document) {
        return Connection.stringOf(document, "_id");
    }

    private String stats() {
        final var projects = new JsonArray();
        for (final var entry : collections.entrySet()) {
            final var project = new JsonObject();
            project.add("name", new JsonString(entry.getKey()));
            final var collectionStats = new JsonArray();
            for (final var name : entry.getValue()) {
                final var collection = new JsonObject();
                collection.add("name", new JsonString(name));
                collection.add("indexes", namesIn(indexes, entry.getKey() + "." + name));
                collection.add("uniqueIndexes", namesIn(uniqueIndexes, entry.getKey() + "." + name));
                collection.add("textIndexes", namesIn(textIndexes, entry.getKey() + "." + name));
                collectionStats.add(collection);
            }
            project.add("collections", collectionStats);
            projects.add(project);
        }
        final var stats = new JsonObject();
        stats.add("projects", projects);
        return eJson.toJson(stats);
    }

    private static JsonArray namesIn(Map<String, List<String>> byCollection, String collection) {
        final var names = new JsonArray();
        byCollection.getOrDefault(collection, List.of()).forEach(names::add);
        return names;
    }

    private static String strings(List<String> values) {
        final var array = new JsonArray();
        values.forEach(array::add);
        return eJson.toJson(array);
    }

    private static String project(JsonObject request) {
        return Connection.stringOf(request, "projectName");
    }

    private static String collection(JsonObject request) {
        return Connection.stringOf(request, "collectionName");
    }
}
