package io.github.christiancg.mpp.spring.data.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.query.Filters;
import io.github.christiancg.mpp.client.query.Update;
import io.github.christiancg.mpp.spring.data.Stack;
import io.github.christiancg.mpp.spring.data.model.Plain;
import io.github.christiancg.mpp.spring.data.model.Widget;
import io.github.christiancg.mpp.spring.data.model.WidgetRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

public class MppTemplateTest {
    private static final String ROW = "{\"_id\":\"w1\",\"name\":\"bolt\",\"size\":2}";
    private static final String DELETED_FOUR = "{\"type\":\"DELETE\",\"status\":\"OK\",\"deletedCount\":4}";
    private static final String TOO_MANY = "{\"type\":\"DELETE\",\"status\":\"ERROR\",\"errorCode\":\"400-44\"}";
    private static final String UPDATED_TWO = "{\"type\":\"SAVE\",\"status\":\"OK\",\"updatedCount\":2}";

    private Stack stack;
    private MppTemplate template;

    @BeforeEach
    public void start() throws Exception {
        stack = new Stack().results("[" + ROW + "]");
        template = stack.template;
    }

    @AfterEach
    public void stop() throws Exception {
        stack.close();
    }

    @Test
    public void test_save_generates_ids_and_writes_the_wire_shape() throws Exception {
        final var saved = template.save(Widget.of(null, "bolt", 2));
        final var request = stack.next("SAVE");
        assertEquals(saved.code(), request.get("document").get("_id").asString());
        assertEquals("shop", request.get("project").asString());
        assertEquals("widgets", request.get("collection").asString());
        final var all = template.bulkSave(List.of(Widget.of("a", "x", 1), Widget.of(null, "y", 2)));
        assertEquals(2, stack.next("BULK_SAVE").get("documents").size());
        assertEquals("a", all.get(0).code());
        assertTrue(template.bulkSave(List.of()).isEmpty());
        assertThrows(InvalidDataAccessApiUsageException.class,
                () -> template.bulkSave(List.of(Widget.of("a", "x", 1), new Plain())));
    }

    @Test
    public void test_insert_generates_ids_sends_fail_on_update_and_translates_a_taken_id() throws Exception {
        final var inserted = template.insert(Widget.of(null, "bolt", 2));
        final var request = stack.next("SAVE");
        assertEquals(inserted.code(), request.get("document").get("_id").asString());
        assertTrue(request.get("failOnUpdate").asBoolean());
        stack.replies.reply("SAVE", "{\"type\":\"SAVE\",\"status\":\"ERROR\",\"errorCode\":\"409-18\"}");
        assertThrows(DuplicateKeyException.class, () -> template.insert(Widget.of("w1", "bolt", 2)));
    }

    @Test
    public void test_insert_all_sends_fail_on_update_and_translates_a_taken_id() throws Exception {
        final var inserted = template.bulkInsert(List.of(Widget.of("a", "x", 1), Widget.of(null, "y", 2)));
        final var request = stack.next("BULK_SAVE");
        assertTrue(request.get("failOnUpdate").asBoolean());
        assertEquals(inserted.get(1).code(), request.get("documents").get(1).get("_id").asString());
        assertTrue(template.bulkInsert(List.of()).isEmpty());
        final var mixed = assertThrows(InvalidDataAccessApiUsageException.class,
                () -> template.bulkInsert(List.of(Widget.of("a", "x", 1), new Plain())));
        assertEquals("bulkInsert takes entities of one class", mixed.getMessage());
        stack.replies.reply("BULK_SAVE", "{\"type\":\"BULK_SAVE\",\"status\":\"ERROR\",\"errorCode\":\"409-18\"}");
        assertThrows(DuplicateKeyException.class, () -> template.bulkInsert(List.of(Widget.of("w1", "bolt", 2))));
    }

    @Test
    public void test_reads_and_counts() throws Exception {
        stack.replies.reply("FIND_BY_ID", "{\"type\":\"FIND_BY_ID\",\"status\":\"OK\",\"document\":" + ROW + "}");
        assertEquals("bolt", template.findById("w1", Widget.class).orElseThrow().name());
        assertTrue(template.existsById("w1", Widget.class));
        assertEquals(1, template.findAll(Widget.class).size());
        assertEquals(1, template.findAll(Widget.class, Sort.by("size")).size());
        assertEquals("[]", stack.steps("AGGREGATE"));
        assertTrue(stack.steps("AGGREGATE").contains("\"SORT\""));
        assertEquals(1, template.findAllById(List.of("w1"), Widget.class).size());
        assertTrue(stack.steps("AGGREGATE").contains("\"IN\""));
        assertTrue(template.findAllById(List.of(), Widget.class).isEmpty());
        assertEquals("bolt", template.query(Widget.class).toList().get(0).name());
        stack.count(5);
        assertEquals(5, template.count(Widget.class));
        assertEquals(5, template.count(Widget.class, Filters.field("name").eq("bolt")));
        stack.results("[" + ROW + "]");
        assertTrue(template.exists(Widget.class, null));
        assertEquals("shop", template.getMappingContext().defaultProject());
        assertSame(stack.client, template.getClient());
        assertEquals("ok", template.execute(client -> "ok"));
    }

    @Test
    public void test_deletes() throws Exception {
        template.deleteById("w1", Widget.class);
        assertEquals("w1", stack.next("DELETE").get("_id").asString());
        stack.replies.reply("DELETE", "{\"type\":\"DELETE\",\"status\":\"NOT_FOUND\",\"errorCode\":\"404-2\"}");
        template.deleteById("gone", Widget.class);
        stack.replies.reply("DELETE", "{\"type\":\"DELETE\",\"status\":\"NOT_FOUND\",\"errorCode\":\"404-11\"}");
        assertThrows(DataRetrievalFailureException.class, () -> template.deleteById("w1", Widget.class));
        stack.replies.forget("DELETE");
        template.delete(Widget.of("w9", "x", 1));
        assertThrows(InvalidDataAccessApiUsageException.class, () -> template.delete(Widget.of(null, "x", 1)));
        template.deleteAllById(List.of("a", "b"), Widget.class);
        stack.replies.reply("DELETE", DELETED_FOUR);
        assertEquals(4, template.deleteAll(Widget.class));
    }

    @Test
    public void test_delete_all_is_one_conditional_delete_of_every_id() throws Exception {
        stack.replies.reply("DELETE", DELETED_FOUR);

        assertEquals(4, template.deleteAll(Widget.class));

        final var condition = stack.next("DELETE").get("condition");
        assertEquals("NOT_EQUALS", condition.get("fieldOperatorType").asString());
        assertEquals("_id", condition.get("field").asString());
        assertEquals("", condition.get("value").asString());
    }

    @Test
    public void test_delete_where_sends_the_filter_and_translates_a_refusal() throws Exception {
        stack.replies.reply("DELETE", DELETED_FOUR);
        assertEquals(4, template.deleteWhere(Widget.class, Filters.field("name").eq("bolt")));
        assertEquals("name", stack.next("DELETE").get("condition").get("field").asString());
        assertEquals(4, template.deleteWhere(Widget.class, null));
        assertEquals("_id", stack.next("DELETE").get("condition").get("field").asString());
        stack.replies.reply("DELETE", TOO_MANY);
        assertThrows(DataAccessException.class,
                () -> template.deleteWhere(Widget.class, Filters.field("name").eq("bolt")));
    }

    @Test
    public void test_update_where_sends_the_filter_and_the_patch_and_translates_a_refusal() throws Exception {
        stack.replies.reply("SAVE", UPDATED_TWO);
        assertEquals(2, template.updateWhere(Widget.class, Filters.field("name").eq("bolt"), Map.of("size", 3)));
        final var request = stack.next("SAVE");
        assertEquals("name", request.get("condition").get("field").asString());
        assertEquals(3, request.get("document").get("size").asInt());
        assertEquals(2, template.updateWhere(Widget.class, null, Map.of("size", 4)));
        assertEquals("_id", stack.next("SAVE").get("condition").get("field").asString());
        stack.replies.reply("SAVE", "{\"type\":\"SAVE\",\"status\":\"ERROR\",\"errorCode\":\"400-45\"}");
        assertThrows(DataAccessException.class,
                () -> template.updateWhere(Widget.class, Filters.field("name").eq("bolt"), Map.of("size", 5)));
    }

    @Test
    public void test_update_sends_the_filter_and_the_changes_and_translates_a_refusal() throws Exception {
        stack.replies.reply("SAVE", UPDATED_TWO);
        final var change = Update.create().increment("size", 1).unset("note");
        assertEquals(2, template.update(Widget.class, Filters.field("name").eq("bolt"), change));
        final var request = stack.next("SAVE");
        assertEquals("name", request.get("condition").get("field").asString());
        assertEquals("SUM", request.get("set").get(0).get("operator").get("type").asString());
        assertEquals("note", request.get("unset").get(0).asString());
        assertEquals(2, template.update(Widget.class, null, change));
        assertEquals("_id", stack.next("SAVE").get("condition").get("field").asString());
        stack.replies.reply("SAVE", "{\"type\":\"SAVE\",\"status\":\"ERROR\",\"errorCode\":\"400-60\"}");
        assertThrows(InvalidDataAccessApiUsageException.class, () -> template.update(Widget.class, null, change));
        assertThrows(InvalidDataAccessApiUsageException.class,
                () -> template.update(Widget.class, null, Update.create()));
    }

    @Test
    public void test_update_by_id_sends_the_id_and_reports_a_missing_entity() throws Exception {
        stack.replies.reply("SAVE", UPDATED_TWO);
        final var change = Update.create().set("size", 3);
        template.updateById("w1", Widget.class, change);
        final var request = stack.next("SAVE");
        assertEquals("w1", request.get("_id").asString());
        assertEquals(3, request.get("set").get(0).get("value").asInt());
        assertFalse(request.has("condition"));
        stack.replies.reply("SAVE", "{\"type\":\"SAVE\",\"status\":\"NOT_FOUND\",\"errorCode\":\"404-2\"}");
        assertThrows(DataRetrievalFailureException.class, () -> template.updateById("gone", Widget.class, change));
    }

    @Test
    public void test_a_capped_conditional_delete_falls_back_to_reading_and_deleting_one_at_a_time() throws Exception {
        stack.replies.replyOnce("DELETE", TOO_MANY);

        assertEquals(1, template.deleteMatching(Widget.class, MppQuerySpec.of(Filters.field("name").eq("bolt"))));

        assertEquals("name", stack.next("DELETE").get("condition").get("field").asString());
        assertEquals("w1", stack.next("DELETE").get("_id").asString());
    }

    @Test
    public void test_delete_matching_with_a_sort_reads_first_and_other_refusals_are_translated() throws Exception {
        assertEquals(1, template.deleteMatching(Widget.class,
                MppQuerySpec.of(Filters.field("name").eq("bolt")).sorted(Sort.by("size"))));
        assertEquals("w1", stack.next("DELETE").get("_id").asString());
        stack.replies.reply("DELETE", "{\"type\":\"DELETE\",\"status\":\"NOT_FOUND\",\"errorCode\":\"404-11\"}");
        assertThrows(DataRetrievalFailureException.class, () -> template.deleteAll(Widget.class));
    }

    @Test
    public void test_the_repository_delegates_crud_to_the_template() {
        final var widgets = stack.repository(WidgetRepository.class);
        widgets.save(Widget.of("w1", "a", 1));
        widgets.saveAll(List.of(Widget.of("w2", "b", 2)));
        assertEquals(1, widgets.findAll().size());
        assertEquals(1, widgets.findAll(Sort.by("name")).size());
        assertEquals(1, widgets.findAllById(List.of("w1")).size());
        assertEquals(1, widgets.findAll(Pageable.unpaged()).getContent().size());
        final var page = widgets.findAll(PageRequest.of(0, 1, Sort.by("size")));
        assertEquals(1, page.getContent().size());
        widgets.deleteById("w1");
        widgets.delete(Widget.of("w1", "a", 1));
        widgets.deleteAllById(List.of("w1"));
        widgets.deleteAll(List.of(Widget.of("w1", "a", 1)));
        widgets.deleteAll();
        stack.replies.reply("FIND_BY_ID", "{\"type\":\"FIND_BY_ID\",\"status\":\"NOT_FOUND\",\"errorCode\":\"404-2\"}");
        assertTrue(widgets.findById("none").isEmpty());
        assertFalse(widgets.existsById("none"));
        stack.count(9);
        assertEquals(9, widgets.count());
    }
}
