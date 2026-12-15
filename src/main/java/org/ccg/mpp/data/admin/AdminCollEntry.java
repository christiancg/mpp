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

public class AdminCollEntry extends DbEntry {
    private static final String INDEXES_FIELD_NAME = "indexes";
    private static final String UNIQUE_INDEXES_FIELD_NAME = "uniqueIndexes";
    private static final String INCARNATION_FIELD_NAME = "incarnation";
    private Set<String> indexes;
    private Set<String> uniqueIndexes = Set.of();
    private long incarnation;

    private AdminCollEntry() {
        super.setProjectName(Globals.ADMIN_PROJECT_NAME);
        super.setCollectionName(Globals.ADMIN_COLLECTIONS_COLLECTION_NAME);
    }

    public AdminCollEntry(String projectName, String collName) {
        this(projectName, collName, new HashSet<>());
    }

    public AdminCollEntry(String projectName, String collName, Set<String> indexes) {
        this(projectName, collName, indexes, Set.of());
    }

    public AdminCollEntry(String projectName, String collName, Set<String> indexes, Set<String> uniqueIndexes) {
        super.setProjectName(Globals.ADMIN_PROJECT_NAME);
        super.setCollectionName(Globals.ADMIN_COLLECTIONS_COLLECTION_NAME);
        this.set_id(Cache.getCollectionIdentifier(projectName, collName));
        this.indexes = indexes;
        this.uniqueIndexes = uniqueIndexes;
        final var json = new JsonObject();
        json.add(INDEXES_FIELD_NAME, arrayOf(indexes));
        json.add(UNIQUE_INDEXES_FIELD_NAME, arrayOf(uniqueIndexes));
        json.addProperty(INCARNATION_FIELD_NAME, Long.toString(incarnation));
        this.setData(json);
    }

    public void setIncarnation(long incarnation) {
        this.incarnation = incarnation;
        final var data = getData();
        if (data != null) {
            data.addProperty(INCARNATION_FIELD_NAME, Long.toString(incarnation));
            this.setData(data);
        }
    }

    public long getIncarnation() {
        return incarnation;
    }

    public static AdminCollEntry fromJsonObject(JsonObject object) {
        final var result = new AdminCollEntry();
        result.setData(object);
        final var id = object.get(Globals.PK_FIELD).asJsonString().getValue();
        result.set_id(id);
        result.setIndexes(namesIn(object, INDEXES_FIELD_NAME));
        result.uniqueIndexes = object.has(UNIQUE_INDEXES_FIELD_NAME)
                ? namesIn(object, UNIQUE_INDEXES_FIELD_NAME)
                : Set.of();
        result.incarnation = object.has(INCARNATION_FIELD_NAME)
                ? Long.parseLong(object.get(INCARNATION_FIELD_NAME).asJsonString().getValue())
                : 0L;
        result.setProjectName(Globals.ADMIN_PROJECT_NAME);
        result.setCollectionName(Globals.ADMIN_COLLECTIONS_COLLECTION_NAME);
        return result;
    }

    public void setIndexes(Set<String> indexes) {
        this.indexes = indexes;
        final var data = getData();
        data.add(INDEXES_FIELD_NAME, arrayOf(indexes));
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
        if (!(o instanceof AdminCollEntry that))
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
        return "AdminCollEntry(super=" + super.toString() + ", indexes=" + indexes + ", uniqueIndexes=" + uniqueIndexes
                + ")";
    }
}
