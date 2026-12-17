package io.github.christiancg.mpp.client.it;

import static io.github.christiancg.mpp.client.query.Filters.field;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.Collection;
import io.github.christiancg.mpp.client.Document;
import io.github.christiancg.mpp.client.MppClient;
import io.github.christiancg.mpp.client.ReadMode;
import io.github.christiancg.mpp.client.error.ConflictException;
import io.github.christiancg.mpp.client.error.MppException;
import io.github.christiancg.mpp.client.error.NotFoundException;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.client.query.Update;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class TransactionIT extends ServerIT {
    private Collection<Document> accounts;

    @Override
    protected Map<String, String> config() {
        return Map.of("transactionIdleTimeoutMs", "4000");
    }

    @BeforeAll
    public void createCollections() {
        final var project = client.project("tx_it");
        project.create();
        project.collection("accounts").create();
        project.collection("ledger").create();
        accounts = project.collection("accounts");
    }

    @Test
    public void test_a_commit_is_visible_to_others_and_reads_see_own_writes() {
        final var seen = client.transaction(transaction -> {
            final var inside = transaction.collection("tx_it", "accounts");
            inside.save(Document.of("_id", "a1", "balance", 100));
            inside.saveAll(List.of(Document.of("_id", "a2", "balance", 50)));
            assertTrue(accounts.findById("a1", ReadMode.DIRTY).isEmpty());
            assertEquals(1, inside.query().filter(field("_id").eq("a2")).count());
            return inside.findById("a1").orElseThrow().getLong("balance").orElseThrow();
        });
        assertEquals(100, seen);
        assertTrue(accounts.findById("a1").isPresent());
        assertTrue(accounts.findById("a2").isPresent());
    }

    @Test
    public void test_a_delete_where_in_a_transaction_sees_its_own_writes_and_commits_with_it() {
        accounts.save(Document.of("_id", "dw-a", "closed", true));
        final long deleted = client.transaction(transaction -> {
            final var inside = transaction.collection("tx_it", "accounts");
            inside.save(Document.of("_id", "dw-b", "closed", true));
            return inside.deleteWhere(field("closed").eq(true));
        });
        assertEquals(2, deleted);
        assertTrue(accounts.findById("dw-a").isEmpty());
        assertTrue(accounts.findById("dw-b").isEmpty());
    }

    @Test
    public void test_an_insert_in_a_transaction_refuses_a_committed_id_and_the_transaction_still_commits() {
        accounts.save(Document.of("_id", "in-a", "balance", 1));
        final var refused = client.transaction(transaction -> {
            final var inside = transaction.collection("tx_it", "accounts");
            inside.save(Document.of("_id", "in-b", "balance", 2));
            final var error = assertThrows(ConflictException.class,
                    () -> inside.insert(Document.of("_id", "in-a", "balance", 99)));
            assertTrue(inside.insert(Document.of("_id", "in-c", "balance", 3)).inserted());
            return error.rawCode().orElseThrow();
        });
        assertEquals("409-18", refused);
        assertEquals(1, accounts.findById("in-a").orElseThrow().getLong("balance").orElseThrow());
        assertEquals(2, accounts.findById("in-b").orElseThrow().getLong("balance").orElseThrow());
        assertEquals(3, accounts.findById("in-c").orElseThrow().getLong("balance").orElseThrow());
    }

    @Test
    public void test_a_bulk_insert_in_a_transaction_buffers_nothing_when_one_id_is_taken() {
        client.transaction(transaction -> {
            final var inside = transaction.collection("tx_it", "accounts");
            inside.insertAll(List.of(Document.of("_id", "ba-1", "balance", 1)));
            assertThrows(ConflictException.class, () -> inside.insertAll(
                    List.of(Document.of("_id", "ba-2", "balance", 2), Document.of("_id", "ba-1", "balance", 9))));
            return null;
        });
        assertEquals(1, accounts.findById("ba-1").orElseThrow().getLong("balance").orElseThrow());
        assertTrue(accounts.findById("ba-2").isEmpty());
    }

    @Test
    public void test_an_insert_after_a_delete_of_the_same_id_in_a_transaction_is_accepted() {
        accounts.save(Document.of("_id", "in-d", "balance", 4));
        final boolean inserted = client.transaction(transaction -> {
            final var inside = transaction.collection("tx_it", "accounts");
            inside.delete("in-d");
            return inside.insert(Document.of("_id", "in-d", "balance", 40)).inserted();
        });
        assertTrue(inserted);
        assertEquals(40, accounts.findById("in-d").orElseThrow().getLong("balance").orElseThrow());
    }

    @Test
    public void test_an_update_where_in_a_transaction_is_invisible_until_commit_and_undone_by_rollback() {
        accounts.saveAll(List.of(Document.of("_id", "uw-a", "tier", "basic", "balance", 5),
                Document.of("_id", "uw-b", "tier", "basic")));
        try (var transaction = client.beginTransaction()) {
            final var inside = transaction.collection("tx_it", "accounts");
            assertEquals(2, inside.updateWhere(field("tier").eq("basic"), Document.of("tier", "gold")));
            assertEquals("gold", inside.findById("uw-a").orElseThrow().getString("tier").orElseThrow());
            assertEquals("basic", tierOf("uw-a", ReadMode.DIRTY));
            transaction.rollback();
        }
        assertEquals("basic", tierOf("uw-a", ReadMode.COMMITTED));
        final long updated = client.transaction(transaction -> {
            final var count = transaction.collection("tx_it", "accounts").updateWhere(field("tier").eq("basic"),
                    Document.of("tier", "gold"));
            assertEquals("basic", tierOf("uw-b", ReadMode.DIRTY));
            return count;
        });
        assertEquals(2, updated);
        assertEquals("gold", tierOf("uw-b", ReadMode.COMMITTED));
        final var merged = accounts.findById("uw-a").orElseThrow();
        assertEquals("gold", merged.getString("tier").orElseThrow());
        assertEquals(5, merged.getLong("balance").orElseThrow());
    }

    @Test
    public void test_updates_in_a_transaction_add_up_and_are_undone_by_rollback() {
        accounts.save(Document.of("_id", "up-a", "kind", "counter", "balance", 5));
        try (var transaction = client.beginTransaction()) {
            final var inside = transaction.collection("tx_it", "accounts");
            inside.updateById("up-a", Update.create().increment("balance", 1));
            assertEquals(6, inside.findById("up-a").orElseThrow().getLong("balance").orElseThrow());
            assertEquals(5, balanceOf("up-a", ReadMode.DIRTY));
            transaction.rollback();
        }
        assertEquals(5, balanceOf("up-a", ReadMode.COMMITTED));
        final long updated = client.transaction(transaction -> {
            final var inside = transaction.collection("tx_it", "accounts");
            inside.save(Document.of("_id", "up-b", "kind", "counter", "note", "x"));
            inside.updateById("up-a", Update.create().increment("balance", 1));
            return inside.update(field("kind").eq("counter"), Update.create().increment("balance", 1).unset("note"));
        });
        assertEquals(2, updated);
        assertEquals(7, balanceOf("up-a", ReadMode.COMMITTED));
        assertEquals(1, balanceOf("up-b", ReadMode.COMMITTED));
        assertFalse(accounts.findById("up-b").orElseThrow().has("note"));
    }

    @Test
    public void test_a_refused_update_leaves_the_transaction_usable() {
        accounts.save(Document.of("_id", "up-c", "balance", "none"));
        client.transaction(transaction -> {
            final var inside = transaction.collection("tx_it", "accounts");
            final var change = Update.create().increment("balance", 1);
            final var refused = assertThrows(MppException.class, () -> inside.updateById("up-c", change));
            assertTrue(refused.hasCode(ErrorCode.UPDATE_NOT_APPLICABLE));
            assertThrows(NotFoundException.class, () -> inside.updateById("up-gone", change));
            assertEquals(0, inside.update(field("kind").eq("never"), change));
            return inside.save(Document.of("_id", "up-d", "balance", 1));
        });
        assertEquals("none", accounts.findById("up-c").orElseThrow().getString("balance").orElseThrow());
        assertEquals(1, balanceOf("up-d", ReadMode.COMMITTED));
    }

    @Test
    public void test_a_rollback_and_a_failing_body_leave_nothing() {
        try (var transaction = client.beginTransaction()) {
            transaction.collection("tx_it", "accounts").save(Document.of("_id", "r1"));
            transaction.rollback();
        }
        assertTrue(accounts.findById("r1").isEmpty());
        assertThrows(IllegalStateException.class, () -> client.transaction(transaction -> {
            transaction.collection("tx_it", "accounts").save(Document.of("_id", "r2"));
            throw new IllegalStateException("abort");
        }));
        assertTrue(accounts.findById("r2").isEmpty());
    }

    @Test
    public void test_an_idle_transaction_is_rolled_back_by_the_server() throws Exception {
        try (var transaction = client.beginTransaction()) {
            final var inside = transaction.collection("tx_it", "accounts");
            inside.save(Document.of("_id", "idle"));
            Thread.sleep(6000);
            final var error = assertThrows(MppException.class, () -> inside.save(Document.of("_id", "idle2")));
            assertEquals("409-16", error.rawCode().orElseThrow());
        } catch (MppException ignored) {
        }
        assertTrue(accounts.findById("idle").isEmpty());
    }

    @Test
    public void test_transactions_on_different_collections_run_concurrently() throws Exception {
        try (var other = MppClient.connect(ItSettings.of(server).build())) {
            final var first = new FutureTask<>(() -> client.transaction(
                    transaction -> transaction.collection("tx_it", "accounts").save(Document.of("_id", "c1"))));
            final var second = new FutureTask<>(() -> other.transaction(
                    transaction -> transaction.collection("tx_it", "ledger").save(Document.of("_id", "l1"))));
            new Thread(first, "tx-it-accounts").start();
            new Thread(second, "tx-it-ledger").start();
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        }
        assertTrue(accounts.findById("c1").isPresent());
    }

    @Test
    public void test_a_second_begin_on_another_connection_is_independent() {
        try (var first = client.beginTransaction(); var second = client.beginTransaction()) {
            first.collection("tx_it", "accounts").save(Document.of("_id", "s1"));
            second.rollback();
            first.commit();
        }
        assertTrue(accounts.findById("s1").isPresent());
    }

    private long balanceOf(String id, ReadMode mode) {
        return accounts.findById(id, mode).orElseThrow().getLong("balance").orElseThrow();
    }

    private String tierOf(String id, ReadMode mode) {
        return accounts.findById(id, mode).orElseThrow().getString("tier").orElseThrow();
    }
}
