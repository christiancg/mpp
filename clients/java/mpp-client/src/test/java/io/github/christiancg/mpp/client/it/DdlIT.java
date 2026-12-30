package io.github.christiancg.mpp.client.it;

import static io.github.christiancg.mpp.client.query.Filters.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.Document;
import io.github.christiancg.mpp.client.Project;
import io.github.christiancg.mpp.client.error.ConflictException;
import io.github.christiancg.mpp.client.error.MppException;
import io.github.christiancg.mpp.client.query.TextMatch;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

public class DdlIT extends ServerIT {
    @Test
    public void test_projects_and_collections_are_created_listed_and_dropped() {
        final var project = client.project("ddl_it");
        project.create();
        assertTrue(client.listProjects().contains("ddl_it"));
        final var orders = project.collection("orders");
        orders.create();
        assertEquals(List.of("orders"), project.listCollections());
        orders.drop();
        assertTrue(project.listCollections().isEmpty());
        project.drop();
        assertFalse(client.listProjects().contains("ddl_it"));
    }

    @Test
    public void test_names_differing_only_by_case_and_reserved_names_are_refused() {
        client.project("Case_db").create();
        final var error = assertThrows(ConflictException.class, () -> client.project("case_DB").create());
        assertEquals("409-11", error.rawCode().orElseThrow());
        assertThrows(MppException.class, () -> client.project("Admin").create());
        assertThrows(IllegalArgumentException.class, () -> client.project("no"));
    }

    @Test
    public void test_indexes_create_many_recreate_drop_and_reindex() {
        final var project = client.project("index_it");
        project.create();
        final var users = project.collection("users");
        users.create();
        users.bulkSave(List.of(Document.of("_id", "u1", "email", "a@x", "status", "on"),
                Document.of("_id", "u2", "email", "b@x", "status", "off")));
        users.indexes().create("email", "status");
        users.indexes().create("email");
        assertEquals(1, users.query().filter(field("email").eq("A@X")).count());
        assertEquals(List.of("email"), users.indexes().reindex("email").rebuiltFields());
        assertEquals(2, users.indexes().reindex().rebuiltFields().size());
        final var primary = users.indexes().reindexPrimaryKey();
        assertEquals(OptionalLong.of(2), primary.primaryKeyEntryCount());
        users.indexes().drop("status");
        users.indexes().drop("status");
        assertEquals(1, users.query().filter(field("status").eq("on")).count());
    }

    @Test
    public void test_a_unique_compound_index_refuses_a_duplicate() {
        final var project = client.project("unique_it");
        project.create();
        final var users = project.collection("users");
        users.create();
        users.indexes().createCompound("tenantId", "role");
        users.indexes().createUnique("tenantId", "email");
        users.save(Document.of("_id", "u1", "tenantId", "t1", "email", "ana@x", "role", "r"));
        users.save(Document.of("_id", "u2", "tenantId", "t2", "email", "ana@x", "role", "r"));
        final var copy = Document.of("_id", "u3", "tenantId", "t1", "email", "ANA@x");
        assertEquals(Optional.of("409-26"), assertThrows(ConflictException.class, () -> users.save(copy)).rawCode());
        assertEquals(Optional.of("409-26"),
                assertThrows(ConflictException.class, () -> users.indexes().createUnique("role")).rawCode());
        users.indexes().drop("tenantId,email");
        users.save(copy);
    }

    @Test
    public void test_a_text_index_answers_a_text_filter_until_dropped() {
        final var project = client.project("text_it");
        project.create();
        final var posts = project.collection("posts");
        posts.create();
        posts.bulkSave(List.of(Document.of("_id", "p1", "title", "Red shoes for the Café"),
                Document.of("_id", "p2", "title", "Blue shoes"), Document.of("_id", "p3", "title", "Red hat")));
        posts.indexes().createText("title");
        posts.indexes().createText("title");
        assertEquals(List.of("p1"), ids(posts.query().filter(field("title").text("cafe RED")).toList()));
        assertEquals(List.of("p1", "p3"),
                ids(posts.query().filter(field("title").text("re", TextMatch.ALL, true)).toList()));
        assertEquals(List.of("title"), textIndexes(project));
        assertEquals(List.of("title"), posts.indexes().reindex("title").rebuiltFields());
        posts.indexes().dropText("title");
        assertEquals(List.of(), textIndexes(project));
        assertEquals(List.of("p1", "p2"), ids(posts.query().filter(field("title").text("shoes")).toList()));
        posts.indexes().dropText("title");
    }

    private static List<String> ids(List<Document> documents) {
        return documents.stream().map(document -> document.getString("_id").orElseThrow()).sorted().toList();
    }

    private static List<Object> textIndexes(Project project) {
        return project.stats().getList("projects").orElseThrow().stream().map(Map.class::cast)
                .filter(entry -> project.name().equals(entry.get("name")))
                .flatMap(entry -> ((List<?>) entry.get("collections")).stream()).map(Map.class::cast)
                .flatMap(entry -> ((List<?>) entry.get("textIndexes")).stream()).map(Object.class::cast).toList();
    }

    @Test
    public void test_a_schema_is_enforced_until_deleted() {
        final var project = client.project("schema_it");
        project.create();
        final var people = project.collection("people");
        people.create();
        assertTrue(people.schema().get().isEmpty());
        people.schema().save(Document.of("type", "object", "required", List.of("name"), "properties",
                Document.of("name", Document.of("type", "string", "minLength", 1))));
        assertEquals("object", people.schema().get().orElseThrow().getString("type").orElseThrow());
        final var refused = assertThrows(MppException.class, () -> people.save(Document.of("_id", "p1")));
        assertEquals("400-7", refused.rawCode().orElseThrow());
        people.save(Document.of("_id", "p1", "name", "Ana"));
        people.schema().delete();
        people.save(Document.of("_id", "p2"));
        assertTrue(people.findById("p2").isPresent());
    }
}
