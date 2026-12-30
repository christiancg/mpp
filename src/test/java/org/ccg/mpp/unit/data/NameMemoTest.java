package org.ccg.mpp.unit.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.ccg.mpp.data.NameMemo;
import org.junit.jupiter.api.Test;

public class NameMemoTest {
    private static final int CAPACITY = 4;

    @Test
    public void the_first_remembered_value_wins() {
        final var memo = new NameMemo<String>(CAPACITY);

        final var first = memo.remember("project", "coll", "first");
        final var second = memo.remember("project", "coll", "second");

        assertSame(first, second);
        assertSame(first, memo.get("project", "coll"));
        assertEquals(1, memo.size());
    }

    @Test
    public void a_full_memo_starts_a_new_generation_holding_only_the_newest_name() {
        final var memo = new NameMemo<String>(CAPACITY);
        for (var i = 0; i < CAPACITY; i++) {
            memo.remember("project", "c" + i, "v" + i);
        }

        assertEquals("late", memo.remember("project", "late", "late"));

        assertEquals(1, memo.size());
        assertNull(memo.get("project", "c0"));
        assertEquals("late", memo.get("project", "late"));
    }

    @Test
    public void forgetting_a_name_of_a_dropped_generation_leaves_the_count_alone() {
        final var memo = new NameMemo<String>(CAPACITY);
        for (var i = 0; i <= CAPACITY; i++) {
            memo.remember("project", "c" + i, "v" + i);
        }

        memo.forget("project", "c0");
        memo.forgetAll("other");

        assertEquals(1, memo.size());
        memo.forgetAll("project");
        assertEquals(0, memo.size());
    }

    @Test
    public void null_names_are_neither_found_nor_forgotten() {
        final var memo = new NameMemo<String>(CAPACITY);

        assertNull(memo.get(null, "coll"));
        assertNull(memo.get("project", null));
        memo.forget(null, "coll");
        memo.forget("project", null);
        memo.forgetAll(null);

        assertEquals(0, memo.size());
    }

    @Test
    public void clear_forgets_everything() {
        final var memo = new NameMemo<String>(CAPACITY);
        memo.remember("project", "coll", "v");

        memo.clear();

        assertEquals(0, memo.size());
        assertNull(memo.get("project", "coll"));
    }

    @Test
    public void concurrent_callers_stay_within_one_generation_of_the_capacity() throws Exception {
        final var memo = new NameMemo<String>(64);
        final var wrong = new ConcurrentLinkedQueue<String>();
        try (var pool = Executors.newFixedThreadPool(8)) {
            final var tasks = new ArrayList<Future<?>>();
            for (var thread = 0; thread < 8; thread++) {
                tasks.add(pool.submit(() -> {
                    for (var round = 0; round < 5_000; round++) {
                        final var name = "c" + round % 500;
                        final var value = memo.remember("project", name, name);
                        if (!value.equals(name)) {
                            wrong.add(value);
                        }
                    }
                }));
            }
            for (final var task : tasks) {
                task.get(60, TimeUnit.SECONDS);
            }
        }

        assertEquals(0, wrong.size(), wrong.toString());
        assertTrue(memo.size() <= 64 + 8, "size " + memo.size());
    }

    @Test
    public void concurrentForgetsNeverDriftTheSize() throws Exception {
        final var memo = new NameMemo<String>(Integer.MAX_VALUE);
        final var writers = 4;
        final var rounds = 20_000;
        try (var pool = Executors.newFixedThreadPool(writers + 2)) {
            final var futures = new ArrayList<Future<?>>();
            for (var writer = 0; writer < writers; writer++) {
                final var id = writer;
                futures.add(pool.submit(() -> {
                    for (var i = 0; i < rounds; i++) {
                        memo.remember("project", id + ":" + i, "v");
                        if (i % 3 == 0) {
                            memo.forget("project", id + ":" + (i - 1));
                        }
                    }
                }));
            }
            final var done = new AtomicBoolean();
            final var forgetter = pool.submit(() -> {
                while (!done.get()) {
                    memo.forgetAll("project");
                }
            });
            for (final var future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
            done.set(true);
            forgetter.get(60, TimeUnit.SECONDS);
        }
        memo.forgetAll("project");

        assertEquals(0, memo.size());
    }
}
