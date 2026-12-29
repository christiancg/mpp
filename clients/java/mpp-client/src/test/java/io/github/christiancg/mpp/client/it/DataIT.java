package io.github.christiancg.mpp.client.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.Collection;
import io.github.christiancg.mpp.client.Document;
import io.github.christiancg.mpp.client.ReadMode;
import io.github.christiancg.mpp.client.error.ConflictException;
import io.github.christiancg.mpp.client.error.MppException;
import io.github.christiancg.mpp.client.error.NotFoundException;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.client.query.Filters;
import io.github.christiancg.mpp.client.query.MidOps;
import io.github.christiancg.mpp.client.query.Update;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class DataIT extends ServerIT {
    private Collection<Document> orders;

    @BeforeAll
    public void createCollection() {
        final var project = client.project("data_it");
        project.create();
        orders = project.collection("orders");
        orders.create();
    }

    @Test
    public void test_save_upserts_and_find_by_id_reads_back() {
        final var first = orders.save(Document.of("_id", "o-1", "status", "new", "total", 10));
        assertTrue(first.inserted());
        assertEquals("o-1", first.id());
        final var second = orders.save(Document.of("_id", "o-1", "status", "paid", "total", 12.5));
        assertFalse(second.inserted());
        final var read = orders.findById("o-1").orElseThrow();
        assertEquals("paid", read.getString("status").orElseThrow());
        assertEquals(12.5, read.getDouble("total").orElseThrow());
        assertEquals("paid", orders.findById("o-1", ReadMode.DIRTY).orElseThrow().getString("status").orElseThrow());
    }

    @Test
    public void test_a_save_without_id_gets_one_and_ids_are_case_sensitive() {
        final var generated = orders.save(Document.of("status", "new"));
        assertTrue(orders.findById(generated.id()).isPresent());
        orders.save(Document.of("_id", "Case", "v", 1));
        assertTrue(orders.findById("case").isEmpty());
        assertTrue(orders.findById("Case").isPresent());
    }

    @Test
    public void test_save_all_reports_inserts_and_updates_and_refuses_duplicates() {
        orders.save(Document.of("_id", "b-1", "v", 1));
        final var result = orders
                .saveAll(List.of(Document.of("_id", "b-1", "v", 2), Document.of("_id", "b-2", "v", 3)));
        assertEquals(List.of("b-1"), result.updated());
        assertEquals(List.of("b-2"), result.inserted());
        final var error = assertThrows(MppException.class,
                () -> orders.saveAll(List.of(Document.of("_id", "d-1"), Document.of("_id", "d-1"))));
        assertEquals("400-3", error.rawCode().orElseThrow());
    }

    @Test
    public void test_insert_stores_a_new_id_and_refuses_a_taken_one_leaving_it_unchanged() {
        final var inserted = orders.insert(Document.of("_id", "ins-1", "status", "new"));
        assertTrue(inserted.inserted());
        assertEquals("ins-1", inserted.id());
        final var error = assertThrows(ConflictException.class,
                () -> orders.insert(Document.of("_id", "ins-1", "status", "replaced")));
        assertTrue(error.hasCode(ErrorCode.DOCUMENT_ALREADY_EXISTS));
        assertEquals("409-18", error.rawCode().orElseThrow());
        assertEquals("new", orders.findById("ins-1").orElseThrow().getString("status").orElseThrow());
        final var generated = orders.insert(Document.of("status", "fresh"));
        assertTrue(generated.inserted());
        assertEquals("fresh", orders.findById(generated.id()).orElseThrow().getString("status").orElseThrow());
    }

    @Test
    public void test_insert_all_stores_a_new_batch_and_refuses_one_with_a_taken_id() {
        final var result = orders
                .insertAll(List.of(Document.of("_id", "ia-1", "v", 1), Document.of("_id", "ia-2", "v", 2)));
        assertEquals(List.of("ia-1", "ia-2"), result.inserted());
        assertTrue(result.updated().isEmpty());
        final var error = assertThrows(ConflictException.class, () -> orders.insertAll(
                List.of(Document.of("_id", "ia-3", "v", 3), Document.of("_id", "ia-2", "v", 9), Document.of("v", 4))));
        assertTrue(error.hasCode(ErrorCode.DOCUMENT_ALREADY_EXISTS));
        assertTrue(error.getMessage().contains("ia-2"), error.getMessage());
        assertTrue(orders.findById("ia-3").isEmpty());
        assertEquals(2, orders.findById("ia-2").orElseThrow().getLong("v").orElseThrow());
    }

    @Test
    public void test_delete_removes_the_document_and_a_missing_one_is_reported() {
        orders.save(Document.of("_id", "gone", "v", 1));
        orders.delete("gone");
        assertTrue(orders.findById("gone").isEmpty());
        assertThrows(NotFoundException.class, () -> orders.delete("gone"));
    }

    @Test
    public void test_delete_where_removes_every_match_and_reports_the_count() {
        orders.saveAll(List.of(Document.of("_id", "dw-1", "status", "archived", "total", 10),
                Document.of("_id", "dw-2", "status", "archived", "total", 500),
                Document.of("_id", "dw-3", "status", "active", "total", 10)));
        assertEquals(1, orders
                .deleteWhere(Filters.and(Filters.field("status").eq("archived"), Filters.field("total").lt(100))));
        assertTrue(orders.findById("dw-1").isEmpty());
        assertTrue(orders.findById("dw-2").isPresent());
        assertTrue(orders.findById("dw-3").isPresent());
        assertEquals(0, orders.deleteWhere(Filters.field("status").eq("never")));
    }

    @Test
    public void test_update_where_merges_the_patch_into_every_match_and_keeps_other_fields() {
        orders.saveAll(List.of(Document.of("_id", "uw-1", "status", "pending", "total", 10, "note", "keep"),
                Document.of("_id", "uw-2", "status", "pending", "total", 500),
                Document.of("_id", "uw-3", "status", "active", "total", 10)));
        assertEquals(1,
                orders.updateWhere(Filters.and(Filters.field("status").eq("pending"), Filters.field("total").lt(100)),
                        Document.of("status", "expired", "expiredBy", "sweeper")));
        final var updated = orders.findById("uw-1").orElseThrow();
        assertEquals("expired", updated.getString("status").orElseThrow());
        assertEquals("sweeper", updated.getString("expiredBy").orElseThrow());
        assertEquals("keep", updated.getString("note").orElseThrow());
        assertEquals(10, updated.getLong("total").orElseThrow());
        final var untouched = orders.findById("uw-2").orElseThrow();
        assertEquals("pending", untouched.getString("status").orElseThrow());
        assertFalse(untouched.has("expiredBy"));
        assertEquals("active", orders.findById("uw-3").orElseThrow().getString("status").orElseThrow());
        assertEquals(0, orders.updateWhere(Filters.field("status").eq("never"), Map.of("status", "seen")));
    }

    @Test
    public void test_update_where_refuses_an_id_in_the_patch_and_updates_nothing() {
        orders.save(Document.of("_id", "uw-4", "status", "pending"));
        final var error = assertThrows(MppException.class, () -> orders.updateWhere(Filters.field("_id").eq("uw-4"),
                Document.of("_id", "uw-5", "status", "moved")));
        assertEquals("400-1", error.rawCode().orElseThrow());
        assertEquals("pending", orders.findById("uw-4").orElseThrow().getString("status").orElseThrow());
        assertTrue(orders.findById("uw-5").isEmpty());
    }

    @Test
    public void test_update_sets_computes_copies_and_removes_fields_of_every_match() {
        orders.saveAll(List.of(
                Document.of("_id", "up-1", "lot", "open", "stock", 3, "price", 10, "meta", Document.of("draft", true)),
                Document.of("_id", "up-2", "lot", "open", "stock", 0), Document.of("_id", "up-3", "lot", "closed")));
        assertEquals(1,
                orders.update(Filters.and(Filters.field("lot").eq("open"), Filters.field("stock").gt(0)),
                        Update.create().set("lot", "sold").set("note", null).copy("oldPrice", "price")
                                .set("stock", MidOps.subs("stock", 1)).increment("meta.views", 2)
                                .unset("meta.draft", "absent")));
        final var updated = orders.findById("up-1").orElseThrow();
        assertEquals("sold", updated.getString("lot").orElseThrow());
        assertTrue(updated.fieldNames().contains("note"));
        assertEquals(10, updated.getLong("oldPrice").orElseThrow());
        assertEquals(10, updated.getLong("price").orElseThrow());
        assertEquals(2, updated.getLong("stock").orElseThrow());
        assertEquals(2, updated.getLong("meta.views").orElseThrow());
        assertFalse(updated.getDocument("meta").orElseThrow().has("draft"));
        assertEquals("open", orders.findById("up-2").orElseThrow().getString("lot").orElseThrow());
        assertEquals(0, orders.update(Filters.field("lot").eq("never"), Update.create().increment("stock", 1)));
    }

    @Test
    public void test_update_by_id_changes_one_document_and_reports_a_missing_one() {
        orders.save(Document.of("_id", "ub-1", "views", 1, "reservedBy", "ana"));
        orders.updateById("ub-1", Update.create().increment("views", 1).unset("reservedBy"));
        orders.updateById("ub-1", Update.create().increment("views", 1));
        final var updated = orders.findById("ub-1").orElseThrow();
        assertEquals(3, updated.getLong("views").orElseThrow());
        assertFalse(updated.has("reservedBy"));
        final var error = assertThrows(NotFoundException.class,
                () -> orders.updateById("ub-gone", Update.create().increment("views", 1)));
        assertTrue(error.hasCode(ErrorCode.DOCUMENT_NOT_FOUND));
        assertTrue(orders.findById("ub-gone").isEmpty());
    }

    @Test
    public void test_an_update_that_cannot_be_applied_leaves_every_document_unchanged() {
        orders.saveAll(List.of(Document.of("_id", "un-1", "lot", "mixed", "stock", 5),
                Document.of("_id", "un-2", "lot", "mixed", "stock", "many")));
        final var error = assertThrows(MppException.class, () -> orders.update(Filters.field("lot").eq("mixed"),
                Update.create().increment("stock", 1).set("lot", "counted")));
        assertTrue(error.hasCode(ErrorCode.UPDATE_NOT_APPLICABLE));
        final var first = orders.findById("un-1").orElseThrow();
        assertEquals(5, first.getLong("stock").orElseThrow());
        assertEquals("mixed", first.getString("lot").orElseThrow());
        assertEquals("many", orders.findById("un-2").orElseThrow().getString("stock").orElseThrow());
    }

    @Test
    public void test_nested_values_round_trip() {
        final var nested = Document.of("_id", "n-1", "customer",
                Document.of("name", "Ana", "tags", List.of("vip", "new")), "flags", List.of(true, false));
        orders.save(nested);
        final var read = orders.findById("n-1").orElseThrow();
        assertEquals("Ana", read.getString("customer.name").orElseThrow());
        assertEquals(List.of("vip", "new"), read.getList("customer.tags").orElseThrow());
    }
}
