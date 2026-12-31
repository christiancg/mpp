package io.github.christiancg.mpp.spring.data.core;

import io.github.christiancg.mpp.client.Collection;
import io.github.christiancg.mpp.client.MppClient;
import io.github.christiancg.mpp.client.query.Filter;
import io.github.christiancg.mpp.client.query.Query;
import io.github.christiancg.mpp.client.query.Update;
import io.github.christiancg.mpp.spring.data.mapping.MppMappingContext;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Sort;

public interface MppOperations {
    <T> T save(T entity);

    <T> T insert(T entity);

    <T> List<T> bulkSave(Iterable<T> entities);

    <T> List<T> bulkInsert(Iterable<T> entities);

    <T> Optional<T> findById(String id, Class<T> type);

    <T> boolean existsById(String id, Class<T> type);

    <T> List<T> findAll(Class<T> type);

    <T> List<T> findAll(Class<T> type, Sort sort);

    <T> List<T> findAllById(Iterable<String> ids, Class<T> type);

    <T> List<T> find(Class<T> type, MppQuerySpec spec);

    <T> long count(Class<T> type);

    <T> long count(Class<T> type, @Nullable Filter filter);

    <T> boolean exists(Class<T> type, @Nullable Filter filter);

    <T> void deleteById(String id, Class<T> type);

    <T> void delete(T entity);

    <T> void deleteAllById(Iterable<String> ids, Class<T> type);

    <T> long deleteAll(Class<T> type);

    <T> List<T> findAndDelete(Class<T> type, MppQuerySpec spec);

    <T> long deleteWhere(Class<T> type, @Nullable Filter filter);

    <T> long deleteMatching(Class<T> type, MppQuerySpec spec);

    <T> long updateWhere(Class<T> type, @Nullable Filter filter, Object fields);

    <T> long update(Class<T> type, @Nullable Filter filter, Update changes);

    <T> void updateById(String id, Class<T> type, Update changes);

    <T> Query<T> query(Class<T> type);

    <T> Collection<T> collection(Class<T> type);

    <R extends @Nullable Object> R execute(Function<MppClient, R> action);

    String wirePath(Class<?> type, String propertyPath);

    MppMappingContext getMappingContext();

    MppClient getClient();
}
