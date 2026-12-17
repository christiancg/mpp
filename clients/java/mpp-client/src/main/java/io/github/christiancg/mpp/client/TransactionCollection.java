package io.github.christiancg.mpp.client;

import io.github.christiancg.mpp.client.internal.CollectionOps;
import io.github.christiancg.mpp.client.query.Filter;
import io.github.christiancg.mpp.client.query.Query;
import io.github.christiancg.mpp.client.query.Update;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class TransactionCollection<T> {
    private final CollectionOps<T> ops;

    TransactionCollection(CollectionOps<T> ops) {
        this.ops = ops;
    }

    public String projectName() {
        return ops.project();
    }

    public String name() {
        return ops.collection();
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
}
