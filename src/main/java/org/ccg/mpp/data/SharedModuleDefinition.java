package org.ccg.mpp.data;

import static org.ccg.mpp.data.JsonFieldReader.booleanOrDefault;
import static org.ccg.mpp.data.JsonFieldReader.stringOrNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.utils.JsonUtils;

public class SharedModuleDefinition extends StoredDefinition {
    private static final String SOURCE_FIELD = "source";
    private static final String SOURCE_HASH_FIELD = "sourceHash";
    private static final String DESCRIPTION_FIELD = "description";
    private static final String ALL_PROJECTS_FIELD = "allProjects";
    private static final String PROJECTS_FIELD = "projects";

    private String source;
    private String sourceHash;
    private String description;
    private boolean allProjects;
    private List<String> projects = List.of();

    public SharedModuleDefinition() {
    }

    public SharedModuleDefinition(String name, String source, String description, boolean enabled, Scope scope,
            Audit audit) {
        super(name, enabled, audit.version(), audit.createdAt(), audit.updatedAt(), audit.updatedBy());
        this.source = source;
        this.sourceHash = JsonUtils.sha256(source);
        this.description = description;
        this.allProjects = scope.allProjects();
        this.projects = normalized(scope.projects());
    }

    public record Scope(boolean allProjects, List<String> projects) {
        public static Scope everyProject() {
            return new Scope(true, List.of());
        }

        public static Scope of(List<String> projects) {
            return new Scope(false, projects);
        }
    }

    public record Audit(long version, long createdAt, long updatedAt, String updatedBy) {
    }

    public static SharedModuleDefinition fromJsonObject(JsonObject object) {
        final var result = new SharedModuleDefinition();
        result.readCommonFields(object);
        result.source = stringOrNull(object, SOURCE_FIELD);
        result.sourceHash = stringOrNull(object, SOURCE_HASH_FIELD);
        result.description = stringOrNull(object, DESCRIPTION_FIELD);
        result.allProjects = booleanOrDefault(object, ALL_PROJECTS_FIELD, false);
        result.projects = normalized(stringsOf(object));
        return result;
    }

    public JsonObject toJsonObject() {
        final var json = new JsonObject();
        json.add(NAME_FIELD, new JsonString(getName()));
        json.add(SOURCE_FIELD, new JsonString(source));
        json.add(SOURCE_HASH_FIELD, new JsonString(sourceHash));
        json.add(VERSION_FIELD, new JsonNumber(getVersion()));
        if (description != null) {
            json.add(DESCRIPTION_FIELD, new JsonString(description));
        }
        json.add(ENABLED_FIELD, JsonBoolean.of(isEnabled()));
        json.add(ALL_PROJECTS_FIELD, JsonBoolean.of(allProjects));
        final var array = new JsonArray();
        projects.forEach(array::add);
        json.add(PROJECTS_FIELD, array);
        writeAuditFields(json);
        return json;
    }

    public JsonObject toSummaryJson(boolean includeSourceHash) {
        final var json = toJsonObject();
        json.remove(SOURCE_FIELD);
        if (!includeSourceHash) {
            json.remove(SOURCE_HASH_FIELD);
        }
        return json;
    }

    public boolean isSharedWith(String projectName) {
        return allProjects || projects.contains(projectName);
    }

    public boolean listsProject(String projectName) {
        return projects.contains(projectName);
    }

    public boolean covers(SharedModuleDefinition importer) {
        if (allProjects) {
            return true;
        }
        return !importer.allProjects && Set.copyOf(projects).containsAll(importer.projects);
    }

    public SharedModuleDefinition withoutProject(String projectName) {
        final var remaining = new ArrayList<>(projects);
        remaining.remove(projectName);
        return withProjects(remaining);
    }

    public SharedModuleDefinition visibleTo(Predicate<String> projectVisible) {
        return withProjects(projects.stream().filter(projectVisible).toList());
    }

    private SharedModuleDefinition withProjects(List<String> kept) {
        final var copy = fromJsonObject(toJsonObject());
        copy.projects = normalized(kept);
        return copy;
    }

    private static List<String> stringsOf(JsonObject object) {
        final var value = object.get(PROJECTS_FIELD);
        if (value == null || !value.isJsonArray()) {
            return List.of();
        }
        final var result = new ArrayList<String>();
        for (final var element : value.asJsonArray()) {
            result.add(element.asJsonString().getValue());
        }
        return result;
    }

    private static List<String> normalized(List<String> names) {
        return names == null ? List.of() : List.copyOf(new TreeSet<>(names));
    }

    public String getSource() {
        return source;
    }

    public String getSourceHash() {
        return sourceHash;
    }

    public String getDescription() {
        return description;
    }

    public boolean isAllProjects() {
        return allProjects;
    }

    public List<String> getProjects() {
        return projects;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o)
            return true;
        if (!(o instanceof SharedModuleDefinition that))
            return false;
        return getVersion() == that.getVersion() && isEnabled() == that.isEnabled() && allProjects == that.allProjects
                && getCreatedAt() == that.getCreatedAt() && getUpdatedAt() == that.getUpdatedAt()
                && Objects.equals(getName(), that.getName()) && Objects.equals(source, that.source)
                && Objects.equals(sourceHash, that.sourceHash) && Objects.equals(description, that.description)
                && Objects.equals(projects, that.projects) && Objects.equals(getUpdatedBy(), that.getUpdatedBy());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getName(), source, sourceHash, getVersion(), description, isEnabled(), allProjects,
                projects, getCreatedAt(), getUpdatedAt(), getUpdatedBy());
    }

    @Override
    public String toString() {
        return "SharedModuleDefinition(name=" + getName() + ", version=" + getVersion() + ", enabled=" + isEnabled()
                + ", allProjects=" + allProjects + ", projects=" + projects + ", updatedBy=" + getUpdatedBy() + ")";
    }
}
