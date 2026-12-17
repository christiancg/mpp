package io.github.christiancg.mpp.client;

import io.github.christiancg.mpp.client.internal.CollectionOps;
import io.github.christiancg.mpp.client.protocol.Operation;
import io.github.christiancg.mpp.client.query.Filter;
import io.github.christiancg.mpp.client.query.Query;
import io.github.christiancg.mpp.client.query.Update;
import io.github.christiancg.mpp.client.scripting.Triggers;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class Collection<T> {
    private final CollectionOps<T> ops;

    Collection(CollectionOps<T> ops) {
        this.ops = ops;
    }

    public String projectName() {
        return ops.project();
    }

    public String name() {
        return ops.collection();
    }

    public void create() {
        send(Operation.CREATE_COLLECTION);
    }

    public void drop() {
        send(Operation.DROP_COLLECTION);
    }

    public SaveResult save(T value) {
        return ops.save(Objects.requireNonNull(value, "value"));
    }

    public SaveResult insert(T value) {
        return ops.insert(Objects.requireNonNull(value, "value"));
    }

    public BulkSaveResult saveAll(List<T> values) {
        return ops.saveAll(values);
    }

    public BulkSaveResult insertAll(List<T> values) {
        return ops.insertAll(values);
    }

    public Optional<T> findById(String id) {
        return ops.findById(id, false);
    }

    public Optional<T> findById(String id, ReadMode mode) {
        return ops.findById(id, mode == ReadMode.DIRTY);
    }

    public void delete(String id) {
        ops.delete(id);
    }

    public long deleteWhere(Filter condition) {
        return ops.deleteWhere(condition);
    }

    public long updateWhere(Filter condition, Object patch) {
        return ops.updateWhere(condition, patch);
    }

    public long update(Filter condition, Update changes) {
        return ops.update(condition, changes);
    }

    public void updateById(String id, Update changes) {
        ops.updateById(id, changes);
    }

    public Query<T> query() {
        return new Query<>(ops);
    }

    public Indexes indexes() {
        return new Indexes(ops.context(), ops.project(), ops.collection());
    }

    public Schema schema() {
        return new Schema(ops.context(), ops.project(), ops.collection());
    }

    public Triggers triggers() {
        return new Triggers(ops.context(), ops.project(), ops.collection());
    }

    public Subscription listen(Query<T> query, ListenHandler<T> handler) {
        @SuppressWarnings("resource")
        final var listens = ops.context().listens();
        return listens.listen(ops.project(), ops.collection(), query.steps(), ops.codec(),
                Objects.requireNonNull(handler, "handler"));
    }

    public Subscription listen(ListenHandler<T> handler) {
        return listen(query(), handler);
    }

    private void send(Operation operation) {
        final var encoder = ops.context().encoder();
        final var request = operation == Operation.CREATE_COLLECTION
                ? encoder.createCollection(ops.project(), ops.collection())
                : encoder.dropCollection(ops.project(), ops.collection());
        ops.context().channel().send(operation, request);
    }
}
