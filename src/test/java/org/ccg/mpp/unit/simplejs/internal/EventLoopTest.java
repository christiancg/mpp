package org.ccg.mpp.unit.simplejs.internal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.ScriptTimeoutException;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.Test;

public class EventLoopTest {
    @Test
    public void test_fifo_order() {
        final var loop = new EventLoop();
        final var order = new ArrayList<Integer>();
        loop.queueMicrotask(() -> order.add(1));
        loop.queueMicrotask(() -> order.add(2));
        loop.queueMicrotask(() -> order.add(3));
        loop.drain();
        assertEquals(List.of(1, 2, 3), order);
    }

    @Test
    public void test_microtask_enqueues_more() {
        final var loop = new EventLoop();
        final var order = new ArrayList<Integer>();
        loop.queueMicrotask(() -> {
            order.add(1);
            loop.queueMicrotask(() -> order.add(2));
        });
        loop.drain();
        assertEquals(List.of(1, 2), order);
    }

    @Test
    public void test_unref_timer_alone_does_not_keep_drain_alive() {
        final var loop = new EventLoop();
        final var fired = new ArrayList<String>();
        loop.setUnrefTimer(() -> fired.add("unref"), 60_000);
        final var started = System.nanoTime();
        loop.drain();
        assertTrue(System.nanoTime() - started < 5_000_000_000L);
        assertEquals(List.of(), fired);
    }

    @Test
    public void test_unref_timer_fires_while_a_ref_timer_is_pending() {
        final var loop = new EventLoop();
        final var order = new ArrayList<String>();
        loop.setUnrefTimer(() -> order.add("unref"), 1);
        loop.setTimer(() -> order.add("ref"), 20, false);
        final var cancelled = loop.setTimer(() -> order.add("cancelled"), 30, false);
        loop.clearTimer(cancelled);
        loop.setUnrefTimer(() -> order.add("late unref"), 60_000);
        loop.drain();
        assertEquals(List.of("unref", "ref"), order);
    }

    @Test
    public void test_unref_timer_fires_while_draining_until_done() {
        final var loop = new EventLoop();
        final var order = new ArrayList<String>();
        loop.setUnrefTimer(() -> order.add("unref"), 5);
        loop.drainUntil(() -> !order.isEmpty());
        assertEquals(List.of("unref"), order);
    }

    @Test
    public void test_drain_empty() {
        final var loop = new EventLoop();
        assertDoesNotThrow(loop::drain);
    }

    @Test
    public void test_timer_fires_after_microtasks() {
        final var loop = new EventLoop();
        final var order = new ArrayList<String>();
        loop.setTimer(() -> order.add("timer"), 0, false);
        loop.queueMicrotask(() -> order.add("micro"));
        loop.drain();
        assertEquals(List.of("micro", "timer"), order);
    }

    @Test
    public void test_timers_fire_in_due_order() {
        final var loop = new EventLoop();
        final var fired = new ArrayList<Integer>();
        final var earliestDue = new HashMap<Integer, Long>();
        final var latestDue = new HashMap<Integer, Long>();
        for (final var delay : List.of(20, 5, 10)) {
            final var before = System.nanoTime();
            loop.setTimer(() -> fired.add(delay), delay, false);
            earliestDue.put(delay, before + TimeUnit.MILLISECONDS.toNanos(delay));
            latestDue.put(delay, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delay));
        }
        loop.drain();
        assertEquals(3, fired.size());
        for (var i = 1; i < fired.size(); i++) {
            assertTrue(earliestDue.get(fired.get(i - 1)) <= latestDue.get(fired.get(i)), fired::toString);
        }
    }

    @Test
    public void test_equal_delay_timers_fire_fifo() {
        final var loop = new EventLoop();
        final var order = new ArrayList<Integer>();
        loop.setTimer(() -> order.add(1), 0, false);
        loop.setTimer(() -> order.add(2), 0, false);
        loop.setTimer(() -> order.add(3), 0, false);
        loop.drain();
        assertEquals(List.of(1, 2, 3), order);
    }

    @Test
    public void test_cleared_timer_does_not_fire() {
        final var loop = new EventLoop();
        final var order = new ArrayList<Integer>();
        final var id = loop.setTimer(() -> order.add(1), 0, false);
        loop.clearTimer(id);
        loop.drain();
        assertTrue(order.isEmpty());
    }

    @Test
    public void test_interval_reschedules_until_cleared() {
        final var loop = new EventLoop();
        final var counter = new int[]{0};
        final long[] id = new long[1];
        id[0] = loop.setTimer(() -> {
            counter[0]++;
            if (counter[0] == 3) {
                loop.clearTimer(id[0]);
            }
        }, 0, true);
        loop.drain();
        assertEquals(3, counter[0]);
    }

    @Test
    public void test_callback_throw_does_not_abort() {
        final var loop = new EventLoop();
        final var order = new ArrayList<Integer>();
        loop.setTimer(() -> {
            throw new org.ccg.mpp.simplejs.exceptions.JsThrowException(
                    org.ccg.mpp.simplejs.values.JsUndefined.getInstance());
        }, 0, false);
        loop.setTimer(() -> order.add(2), 0, false);
        loop.drain();
        assertEquals(List.of(2), order);
    }

    @Test
    public void test_wait_actually_elapses() {
        final var loop = new EventLoop();
        loop.setTimer(() -> {
        }, 20, false);
        final var startNanos = System.nanoTime();
        loop.drain();
        final var elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000L;
        assertTrue(elapsedMillis >= 15, "expected at least ~15ms elapsed, got " + elapsedMillis);
    }

    @Test
    public void test_drain_throws_when_timer_due_past_deadline() {
        final var loop = new EventLoop();
        loop.setTimer(() -> {
        }, 10_000, false);
        withDeadline(loop, System.nanoTime() + 20_000_000L);
        assertThrows(ScriptTimeoutException.class, loop::drain);
    }

    @Test
    public void test_drain_deadline_allows_timer_due_before_it() {
        final var loop = new EventLoop();
        final var order = new ArrayList<Integer>();
        loop.setTimer(() -> order.add(1), 0, false);
        withDeadline(loop, System.nanoTime() + 5_000_000_000L);
        assertDoesNotThrow(loop::drain);
        assertEquals(List.of(1), order);
    }

    private static void withDeadline(EventLoop loop, long deadlineNanos) {
        final var ops = mock(InterpreterOps.class);
        when(ops.deadlineNanos()).thenReturn(deadlineNanos);
        loop.wireInterpreter(ops, null);
    }

    private static Map<?, ?> liveTimers(EventLoop loop) throws Exception {
        return TestUtils.getPrivateField(loop, "live", Map.class);
    }

    @Test
    public void test_clearing_an_id_not_yet_issued_does_not_cancel_a_later_timer() {
        final var loop = new EventLoop();
        final var order = new ArrayList<Integer>();
        loop.clearTimer(1);
        final var id = loop.setTimer(() -> order.add(1), 0, false);
        loop.drain();
        assertEquals(1L, id);
        assertEquals(List.of(1), order);
    }

    @Test
    public void test_clearing_unknown_ids_retains_nothing() throws Exception {
        final var loop = new EventLoop();
        for (var id = 1L; id <= 100_000L; id++) {
            loop.clearTimer(-id);
        }
        assertTrue(liveTimers(loop).isEmpty());
    }

    @Test
    public void test_clearing_a_fired_timer_is_a_no_op() throws Exception {
        final var loop = new EventLoop();
        final var order = new ArrayList<Integer>();
        final var fired = loop.setTimer(() -> order.add(1), 0, false);
        loop.drain();
        loop.clearTimer(fired);
        loop.setTimer(() -> order.add(2), 0, false);
        loop.drain();
        assertEquals(List.of(1, 2), order);
        assertTrue(liveTimers(loop).isEmpty());
    }

    @Test
    public void test_an_interval_cleared_inside_its_own_callback_stops() throws Exception {
        final var loop = new EventLoop();
        final var ticks = new ArrayList<Integer>();
        final var id = new long[1];
        id[0] = loop.setTimer(() -> {
            ticks.add(ticks.size());
            if (ticks.size() == 3) {
                loop.clearTimer(id[0]);
            }
        }, 0, true);
        loop.drain();
        assertEquals(List.of(0, 1, 2), ticks);
        assertTrue(liveTimers(loop).isEmpty());
    }

    @Test
    public void test_a_cleared_timer_releases_its_charge() {
        final var loop = new EventLoop();
        final var ops = mock(InterpreterOps.class);
        loop.wireInterpreter(ops, null);
        for (var i = 0; i < 1_000; i++) {
            loop.clearTimer(loop.setTimer(() -> {
            }, 0, false));
        }
        loop.drain();
        verify(ops, times(1_000)).charge(160L);
        verify(ops, times(1_000)).release(160L);
    }
}
