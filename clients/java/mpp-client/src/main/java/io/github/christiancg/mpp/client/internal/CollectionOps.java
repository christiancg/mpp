package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.AnalyzeResult;
import io.github.christiancg.mpp.client.BulkSaveResult;
import io.github.christiancg.mpp.client.Document;
import io.github.christiancg.mpp.client.DocumentCodec;
import io.github.christiancg.mpp.client.SaveResult;
import io.github.christiancg.mpp.client.error.NotFoundException;
import io.github.christiancg.mpp.client.mapping.JacksonCodec;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.client.protocol.Operation;
import io.github.christiancg.mpp.client.query.Filter;
import io.github.christiancg.mpp.client.query.Update;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.databind.node.ObjectNode;

public final class CollectionOps<T> implements QueryTarget<T> {
    private final ClientContext context;
    private final RequestChannel channel;
    private final String project;
    private final String collection;
    private final DocumentCodec<T> codec;

    public CollectionOps(ClientContext context, RequestChannel channel, String project, String collection,
            DocumentCodec<T> codec) {
        this.context = context;
        this.channel = channel;
        this.project = Names.project(project);
        this.collection = Names.collection(collection);
        this.codec = codec;
    }

    public String project() {
        return project;
    }

    public String collection() {
        return collection;
    }

    public ClientContext context() {
        return context;
    }

    @Override
    public DocumentCodec<T> codec() {
        return codec;
    }

    public SaveResult save(T value) {
        final var document = encoded(value);
        return saved(channel.send(Operation.SAVE, context.encoder().save(project, collection, document)));
    }

    public SaveResult insert(T value) {
        final var document = encoded(value);
        return saved(channel.send(Operation.SAVE, context.encoder().insert(project, collection, document)));
    }

    private Document encoded(T value) {
        final var document = codec.encode(value);
        document.id().ifPresent(Names::id);
        return document;
    }

    private static SaveResult saved(ObjectNode reply) {
        return new SaveResult(ResponseDecoder.textOrNull(reply.get("_id")), reply.path("inserted").asBoolean(false));
    }

    public BulkSaveResult bulkSave(List<T> values) {
        return bulkSaved(
                channel.send(Operation.BULK_SAVE, context.encoder().bulkSave(project, collection, encodedAll(values))));
    }

    public BulkSaveResult bulkInsert(List<T> values) {
        return bulkSaved(channel.send(Operation.BULK_SAVE,
                context.encoder().bulkInsert(project, collection, encodedAll(values))));
    }

    private List<Document> encodedAll(List<T> values) {
        return values.stream().map(this::encoded).toList();
    }

    private static BulkSaveResult bulkSaved(ObjectNode reply) {
        return new BulkSaveResult(ResponseDecoder.strings(reply.get("insertedIds")),
                ResponseDecoder.strings(reply.get("updatedIds")));
    }

    public Optional<T> findById(String id, boolean dirtyRead) {
        try {
            final var reply = channel.send(Operation.FIND_BY_ID,
                    context.encoder().findById(project, collection, Names.id(id), dirtyRead));
            return ResponseDecoder.document(reply, "document").map(codec::decode);
        } catch (NotFoundException e) {
            if (e.hasCode(ErrorCode.DOCUMENT_NOT_FOUND)) {
                return Optional.empty();
            }
            throw e;
        }
    }

    public void delete(String id) {
        channel.send(Operation.DELETE, context.encoder().delete(project, collection, Names.id(id)));
    }

    public long deleteWhere(Filter condition) {
        final var reply = channel.send(Operation.DELETE,
                context.encoder().deleteWhere(project, collection, Objects.requireNonNull(condition, "condition")));
        return reply.path("deletedCount").asLong(0);
    }

    public long updateWhere(Filter condition, Object fields) {
        final var request = context.encoder().updateWhere(project, collection,
                Objects.requireNonNull(condition, "condition"), fieldsOf(Objects.requireNonNull(fields, "fields")));
        return channel.send(Operation.SAVE, request).path("updatedCount").asLong(0);
    }

    public long update(Filter condition, Update changes) {
        final var request = context.encoder().update(project, collection,
                Objects.requireNonNull(condition, "condition"), notEmpty(changes));
        return channel.send(Operation.SAVE, request).path("updatedCount").asLong(0);
    }

    public void updateById(String id, Update changes) {
        channel.send(Operation.SAVE,
                context.encoder().updateById(project, collection, Names.id(id), notEmpty(changes)));
    }

    private static Update notEmpty(Update changes) {
        if (Objects.requireNonNull(changes, "changes").isEmpty()) {
            throw new IllegalArgumentException("an update needs at least one field to set or unset");
        }
        return changes;
    }

    private Document fieldsOf(Object fields) {
        return fields instanceof Document document ? document : encode(fields.getClass(), fields);
    }

    private <P> Document encode(Class<P> type, Object fields) {
        return new JacksonCodec<>(type, context.json()).encode(type.cast(fields));
    }

    @Override
    public List<Document> aggregate(List<PipelineStep> steps, boolean dirtyRead) {
        try {
            final var reply = channel.send(Operation.AGGREGATE,
                    context.encoder().aggregate(project, collection, steps, dirtyRead, false));
            return ResponseDecoder.documents(reply, "results");
        } catch (NotFoundException e) {
            if (e.hasCode(ErrorCode.NO_RESULTS)) {
                return List.of();
            }
            throw e;
        }
    }

    @Override
    public AnalyzeResult analyze(List<PipelineStep> steps, boolean dirtyRead) {
        final var reply = channel.send(Operation.AGGREGATE,
                context.encoder().aggregate(project, collection, steps, dirtyRead, true));
        return new AnalyzeResult(ResponseDecoder.documents(reply, "results"),
                ResponseDecoder.document(reply, "analyzeResult").orElseGet(Document::empty));
    }
}
