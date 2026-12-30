package org.ccg.mpp.data.admin;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;

public class AdminCollectionEntry extends DbEntry {
    private static final String INDEXES_FIELD = "indexes";
    private static final String UNIQUE_INDEXES_FIELD = "uniqueIndexes";
    private static final String INCARNATION_FIELD = "incarnation";
    private Set<String> indexes;
    private Set<String> uniqueIndexes = Set.of();
    private long incarnation;

    private AdminCollectionEntry() {
        super.setProjectName(Globals.ADMIN_PROJECT_NAME);
        super.setCollectionName(Globals.ADMIN_COLLECTIONS_COLLECTION_NAME);
    }

    public AdminCollectionEntry(String projectName, String collName) {
        this(projectName, collName, new HashSet<>());
    }

    public AdminCollectionEntry(String projectName, String collName, Set<String> indexes) {
        this(projectName, collName, indexes, Set.of());
    }

    public AdminCollectionEntry(String projectName, String collName, Set<String> indexes, Set<String> uniqueIndexes) {
        super.setProjectName(Globals.ADMIN_PROJECT_NAME);
        super.setCollectionName(Globals.ADMIN_COLLECTIONS_COLLECTION_NAME);
        this.set_id(Cache.getCollectionIdentifier(projectName, collName));
        this.indexes = indexes;
        this.uniqueIndexes = uniqueIndexes;
        final var json = new JsonObject();
        json.add(INDEXES_FIELD, arrayOf(indexes));
        json.add(UNIQUE_INDEXES_FIELD, arrayOf(uniqueIndexes));
        json.addProperty(INCARNATION_FIELD, Long.toString(incarnation));
        this.setData(json);
    }

    public void setIncarnation(long incarnation) {
        this.incarnation = incarnation;
        final var data = getData();
        if (data != null) {
            data.addProperty(INCARNATION_FIELD, Long.toString(incarnation));
            this.setData(data);
        }
    }

    public long getIncarnation() {
        return incarnation;
    }

    public static AdminCollectionEntry fromJsonObject(JsonObject object) {
        final var result = new AdminCollectionEntry();
        result.setData(object);
        final var id = object.get(Globals.PK_FIELD).asJsonString().getValue();
        result.set_id(id);
        result.setIndexes(namesIn(object, INDEXES_FIELD));
        result.uniqueIndexes = object.has(UNIQUE_INDEXES_FIELD) ? namesIn(object, UNIQUE_INDEXES_FIELD) : Set.of();
        result.incarnation = object.has(INCARNATION_FIELD)
                ? Long.parseLong(object.get(INCARNATION_FIELD).asJsonString().getValue())
                : 0L;
        result.setProjectName(Globals.ADMIN_PROJECT_NAME);
        result.setCollectionName(Globals.ADMIN_COLLECTIONS_COLLECTION_NAME);
        return result;
    }

    public void setIndexes(Set<String> indexes) {
        this.indexes = indexes;
        final var data = getData();
        data.add(INDEXES_FIELD, arrayOf(indexes));
        this.setData(data);
    }

    private static JsonArray arrayOf(Set<String> names) {
        final var array = new JsonArray();
        names.forEach(array::add);
        return array;
    }

    private static Set<String> namesIn(JsonObject object, String fieldName) {
        return object.get(fieldName).asJsonArray().asList().stream().map(element -> element.asJsonString().getValue())
                .collect(Collectors.toSet());
    }

    public Set<String> getUniqueIndexes() {
        return uniqueIndexes;
    }

    public Set<String> getIndexes() {
        return indexes;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (!(o instanceof AdminCollectionEntry that))
            return false;
        if (!super.equals(o))
            return false;
        return Objects.equals(indexes, that.indexes) && Objects.equals(uniqueIndexes, that.uniqueIndexes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), indexes, uniqueIndexes);
    }

    @Override
    public String toString() {
        return "AdminCollectionEntry(super=" + super.toString() + ", indexes=" + indexes + ", uniqueIndexes="
                + uniqueIndexes + ")";
    }
}
