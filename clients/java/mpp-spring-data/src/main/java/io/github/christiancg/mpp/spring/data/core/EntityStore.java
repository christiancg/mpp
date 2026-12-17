package io.github.christiancg.mpp.spring.data.core;

import io.github.christiancg.mpp.client.Collection;
import io.github.christiancg.mpp.client.TransactionCollection;
import io.github.christiancg.mpp.client.query.Filter;
import io.github.christiancg.mpp.client.query.Query;
import io.github.christiancg.mpp.client.query.Update;
import java.util.List;
import java.util.Optional;

interface EntityStore<T> {
    void save(T value);

    void insert(T value);

    void saveAll(List<T> values);

    void insertAll(List<T> values);

    Optional<T> findById(String id);

    void delete(String id);

    long deleteWhere(Filter condition);

    long updateWhere(Filter condition, Object patch);

    long update(Filter condition, Update changes);

    void updateById(String id, Update changes);

    Query<T> query();

    static <T> EntityStore<T> of(Collection<T> collection) {
        return new EntityStore<>() {
            @Override
            public void save(T value) {
                collection.save(value);
            }

            @Override
            public void insert(T value) {
                collection.insert(value);
            }

            @Override
            public void saveAll(List<T> values) {
                collection.saveAll(values);
            }

            @Override
            public void insertAll(List<T> values) {
                collection.insertAll(values);
            }

            @Override
            public Optional<T> findById(String id) {
                return collection.findById(id);
            }

            @Override
            public void delete(String id) {
                collection.delete(id);
            }

            @Override
            public long deleteWhere(Filter condition) {
                return collection.deleteWhere(condition);
            }

            @Override
            public long updateWhere(Filter condition, Object patch) {
                return collection.updateWhere(condition, patch);
            }

            @Override
            public long update(Filter condition, Update changes) {
                return collection.update(condition, changes);
            }

            @Override
            public void updateById(String id, Update changes) {
                collection.updateById(id, changes);
            }

            @Override
            public Query<T> query() {
                return collection.query();
            }
        };
    }

    static <T> EntityStore<T> of(TransactionCollection<T> collection) {
        return new EntityStore<>() {
            @Override
            public void save(T value) {
                collection.save(value);
            }

            @Override
            public void insert(T value) {
                collection.insert(value);
            }

            @Override
            public void saveAll(List<T> values) {
                collection.saveAll(values);
            }

            @Override
            public void insertAll(List<T> values) {
                collection.insertAll(values);
            }

            @Override
            public Optional<T> findById(String id) {
                return collection.findById(id);
            }

            @Override
            public void delete(String id) {
                collection.delete(id);
            }

            @Override
            public long deleteWhere(Filter condition) {
                return collection.deleteWhere(condition);
            }

            @Override
            public long updateWhere(Filter condition, Object patch) {
                return collection.updateWhere(condition, patch);
            }

            @Override
            public long update(Filter condition, Update changes) {
                return collection.update(condition, changes);
            }

            @Override
            public void updateById(String id, Update changes) {
                collection.updateById(id, changes);
            }

            @Override
            public Query<T> query() {
                return collection.query();
            }
        };
    }
}
