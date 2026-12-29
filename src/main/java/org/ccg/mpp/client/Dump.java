package org.ccg.mpp.client;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPOutputStream;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;

public final class Dump {
    public static final int PAGE_SIZE = 1000;
    public static final int MAX_PAGE_SIZE = Globals.SNAPSHOT_MAX_PAGE_DOCUMENTS;
    public static final int BATCH_BYTES = 4 * 1024 * 1024;
    public static final long PAGE_TARGET_BYTES = 4L * 1024 * 1024;
    private static final String DONE = "done";
    private static final String LAST_ID = "lastId";
    private static final String NO_SCHEMA = "404-12";
    private static final String RESPONSE_BUDGET_EXHAUSTED = "503-17";
    private static final Set<String> SKIPPABLE_LISTINGS = Set.of("403-2", "403-6");
    private static final int SIZE_HINT = 256;
    private static final String KIND = "kind";
    private static final String SECRET = "secret";
    private static final EJson eJson = IocContainer.get(EJson.class);

    private final Connection connection;
    private final ClientOptions options;
    private final OutputStream stdout;
    private final PrintStream err;
    private OutputStream sink;
    private JsonArray batch = new JsonArray();
    private long batchBytes;

    private record SnapshotPage(List<JsonObject> documents, String lastId, boolean done) {
    }

    public Dump(Connection connection, ClientOptions options, OutputStream stdout, PrintStream err) {
        this.connection = connection;
        this.options = options;
        this.stdout = stdout;
        this.err = err;
    }

    public int run() {
        final var scope = DumpScope.plan(connection, options, err);
        final var buffered = new BufferedOutputStream(stdout);
        try {
            sink = options.compress() ? new GZIPOutputStream(buffered) : buffered;
            for (final var project : scope.projects()) {
                dumpProject(scope, project);
            }
        } catch (IOException e) {
            throw writeFailure(e);
        } finally {
            finish(buffered);
        }
        return ClientException.OK;
    }

    private void finish(BufferedOutputStream buffered) {
        try {
            if (sink instanceof GZIPOutputStream gzip) {
                gzip.finish();
            }
            buffered.flush();
        } catch (IOException e) {
            throw writeFailure(e);
        }
    }

    private static ClientException writeFailure(IOException e) {
        return new ClientException("cannot write the dump: " + e, ClientException.FAILED, e);
    }

    private void dumpProject(DumpScope scope, DumpScope.ProjectPlan plan) throws IOException {
        final var project = plan.name();
        emit(Requests.createProject(project, scope.quotaOverridesOf(project)));
        final var dumped = plan.collections().isEmpty() ? List.<String>of() : dumpCollections(project, plan);
        for (final var collection : dumped) {
            dumpSchema(project, collection);
        }
        for (final var collection : dumped) {
            for (final var request : Requests.createIndexes(project, collection, scope.indexesOf(project, collection),
                    scope.uniqueIndexesOf(project, collection), scope.textIndexesOf(project, collection))) {
                emit(request);
            }
        }
        dumpDefinitions(plan);
        if (plan.whole() && options.includeFiles()) {
            new DumpedFiles(connection, this::emit, err).dump(project);
        }
    }

    private List<String> dumpCollections(String project, DumpScope.ProjectPlan plan) throws IOException {
        final var dumped = new ArrayList<String>();
        try (var snapshot = DumpSnapshot.open(connection, project, plan.collections())) {
            for (final var collection : plan.collections()) {
                if (snapshot.collections().contains(collection)) {
                    emit(Requests.createCollection(project, collection));
                    dumpDocuments(snapshot, project, collection);
                    dumped.add(collection);
                } else {
                    err.println("note: " + project + "." + collection
                            + " was not dumped: it no longer exists or cannot be read");
                }
            }
        }
        return dumped;
    }

    private void dumpDocuments(DumpSnapshot snapshot, String project, String collection) throws IOException {
        String afterId = null;
        var limit = PAGE_SIZE;
        var count = 0;
        while (true) {
            final var page = pageOf(snapshot, project, collection, afterId, limit);
            var pageBytes = 0L;
            for (final var document : page.documents()) {
                pageBytes += append(project, collection, document);
            }
            count += page.documents().size();
            if (page.done()) {
                break;
            }
            afterId = page.lastId();
            if (!page.documents().isEmpty()) {
                limit = nextPageSize(pageBytes, page.documents().size());
            }
        }
        flushBatch(project, collection);
        err.println(project + "." + collection + ": " + count + " documents");
    }

    private SnapshotPage pageOf(DumpSnapshot snapshot, String project, String collection, String afterId,
            int firstLimit) {
        var limit = firstLimit;
        var reply = pageReply(snapshot, project, collection, afterId, limit);
        while (reply == null || limit > 1 && RESPONSE_BUDGET_EXHAUSTED.equals(Connection.errorCodeOf(reply))) {
            limit = Math.max(1, limit / 2);
            reply = pageReply(snapshot, project, collection, afterId, limit);
        }
        if (!Connection.isOk(reply)) {
            throw snapshot.refused(collection, afterId, limit, reply);
        }
        final var done = JsonBoolean.TRUE.equals(reply.get(DONE));
        final var lastId = Connection.stringOf(reply, LAST_ID);
        if (!done && lastId == null) {
            throw DumpScope.unexpectedReply(LAST_ID);
        }
        return new SnapshotPage(DumpScope.objectsOf(reply, "results"), lastId, done);
    }

    private JsonObject pageReply(DumpSnapshot snapshot, String project, String collection, String afterId, int limit) {
        try {
            return snapshot.read(collection, afterId, limit);
        } catch (ClientException failure) {
            if (!Connection.isReplyTooLong(failure)) {
                throw failure;
            }
            if (limit == 1) {
                throw new ClientException("the document of " + project + "." + collection + " after "
                        + (afterId == null ? "the start" : "'" + afterId + "'")
                        + " is larger than the client's reply limit", ClientException.FAILED, failure);
            }
            return null;
        }
    }

    public static int nextPageSize(long pageBytes, int documents) {
        final var bytesPerDocument = Math.max(1L, pageBytes / Math.max(1, documents));
        return (int) Math.clamp(PAGE_TARGET_BYTES / bytesPerDocument, 1L, MAX_PAGE_SIZE);
    }

    private int append(String project, String collection, JsonObject document) throws IOException {
        final var size = eJson.toJsonBytes(document, SIZE_HINT).length;
        if (!batch.isEmpty() && batchBytes + size > BATCH_BYTES) {
            flushBatch(project, collection);
        }
        batch.add(document);
        batchBytes += size;
        return size;
    }

    private void flushBatch(String project, String collection) throws IOException {
        if (!batch.isEmpty()) {
            emit(Requests.bulkSave(project, collection, batch));
            batch = new JsonArray();
            batchBytes = 0;
        }
    }

    private void dumpSchema(String project, String collection) throws IOException {
        final var request = Requests.getSchema(project, collection);
        final var reply = connection.send(request);
        final var schema = reply.get("schema");
        if (Connection.isOk(reply) && schema != null && schema.isJsonObject()) {
            emit(Requests.saveSchema(project, collection, schema.asJsonObject()));
        } else if (Connection.isOk(reply)) {
            throw Connection.refused(request, reply);
        } else if (!NO_SCHEMA.equals(Connection.errorCodeOf(reply))) {
            throw Connection.refused(request, reply);
        }
    }

    private void dumpDefinitions(DumpScope.ProjectPlan plan) throws IOException {
        final var project = plan.name();
        final var procedures = listed(Requests.listProcedures(project, true), "procedures");
        if (procedures.isPresent()) {
            dumpProceduresAndTriggers(plan, procedures.get());
        } else {
            err.println("note: triggers of " + project + " were not dumped: their procedures could not be listed");
        }
        if (plan.whole()) {
            dumpResources(project);
            for (final var schedule : listedOrEmpty(Requests.listSchedules(project, true), "schedules")) {
                emit(Requests.saveScheduleFrom(project, schedule));
            }
            for (final var mount : listedOrEmpty(Requests.listStaticMounts(project), "staticMounts")) {
                emit(Requests.saveStaticMountFrom(project, mount));
            }
            if (procedures.isPresent()) {
                dumpEntrypoints(project);
                dumpMiddlewares(project);
            } else {
                err.println("note: entrypoints and middlewares of " + project
                        + " were not dumped: their procedures could not be listed");
            }
        }
    }

    private void dumpResources(String project) throws IOException {
        for (final var resource : listedOrEmpty(Requests.listResources(project, true), PushResources.RESOURCES)) {
            final var name = Connection.stringOf(resource, Requests.NAME);
            if (SECRET.equals(Connection.stringOf(resource, KIND))) {
                err.println("note: the secret " + project + "." + name
                        + " was not dumped: save its value again after the restore");
            } else {
                emit(Requests.saveResourceFrom(project, resource));
            }
        }
    }

    private void dumpEntrypoints(String project) throws IOException {
        for (final var entrypoint : listedOrEmpty(Requests.listEntrypoints(project), "entrypoints")) {
            emit(Requests.saveEntrypointFrom(project, entrypoint));
        }
    }

    private void dumpMiddlewares(String project) throws IOException {
        for (final var middleware : listedOrEmpty(Requests.listMiddlewares(project), "middlewares")) {
            emit(Requests.saveMiddlewareFrom(project, middleware));
        }
    }

    private void dumpProceduresAndTriggers(DumpScope.ProjectPlan plan, List<JsonObject> procedures) throws IOException {
        final var project = plan.name();
        final var triggers = new ArrayList<JsonObject>();
        for (final var trigger : listedOrEmpty(Requests.listTriggers(project), "triggers")) {
            if (plan.keepsTrigger(trigger)) {
                triggers.add(trigger);
            }
        }
        for (final var procedure : proceduresToKeep(plan, procedures, triggers)) {
            emit(Requests.saveProcedureFrom(project, procedure));
        }
        for (final var trigger : triggers) {
            emit(Requests.saveTriggerFrom(project, trigger));
        }
    }

    private static List<JsonObject> proceduresToKeep(DumpScope.ProjectPlan plan, List<JsonObject> procedures,
            List<JsonObject> triggers) {
        final var order = new ProcedureOrder(procedures, ProcedureOrder.PROCEDURES);
        if (plan.whole()) {
            return order.order();
        }
        final var roots = new ArrayList<String>();
        for (final var trigger : triggers) {
            roots.add(Connection.stringOf(trigger, Requests.PROCEDURE_NAME));
        }
        final var needed = order.closureOf(roots);
        final var kept = new ArrayList<JsonObject>();
        for (final var procedure : order.order()) {
            if (needed.contains(Connection.stringOf(procedure, Requests.NAME))) {
                kept.add(procedure);
            }
        }
        return kept;
    }

    private List<JsonObject> listedOrEmpty(JsonObject request, String field) {
        return listed(request, field).orElse(List.of());
    }

    private Optional<List<JsonObject>> listed(JsonObject request, String field) {
        final var reply = connection.send(request);
        final var errorCode = Connection.errorCodeOf(reply);
        if (errorCode != null && SKIPPABLE_LISTINGS.contains(errorCode)) {
            err.println("note: " + field + " of " + Connection.stringOf(request, Requests.PROJECT)
                    + " were not dumped: " + Connection.stringOf(reply, Connection.MESSAGE));
            return Optional.empty();
        }
        if (!Connection.isOk(reply)) {
            throw Connection.refused(request, reply);
        }
        return Optional.of(DumpScope.objectsOf(reply, field));
    }

    private void emit(JsonObject request) throws IOException {
        sink.write(eJson.toJsonLine(request, SIZE_HINT, "\n"));
    }
}
