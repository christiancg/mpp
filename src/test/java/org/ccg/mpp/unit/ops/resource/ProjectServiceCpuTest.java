package org.ccg.mpp.unit.ops.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.ccg.mpp.ops.resource.ProjectServiceCpu;
import org.junit.jupiter.api.Test;

public class ProjectServiceCpuTest {
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    private final AtomicLong now = new AtomicLong(100 * SECOND);
    private final ProjectServiceCpu cpu = new ProjectServiceCpu(now::get);

    private ProjectServiceCpu.Window shop() {
        return cpu.windowOf("shop");
    }

    @Test
    public void test_a_forgotten_project_starts_fresh_while_an_old_handle_charges_only_itself() {
        final var draining = shop();
        draining.turnEnded(1_000L);
        cpu.forgetProject("shop");
        draining.turnEnded(1_000L);
        draining.throttled();
        assertTrue(cpu.totalsByProject().isEmpty());
        assertEquals(0L, cpu.recentPerSecond("shop"));
        assertEquals(0L, shop().pauseNanos(10L));
        assertEquals(new ProjectServiceCpu.Totals(0L, 0L), cpu.totalsByProject().get("shop"));
    }

    @Test
    public void test_a_project_under_its_budget_never_waits() {
        assertEquals(0L, shop().pauseNanos(10L));
        shop().turnEnded(50L);
        assertEquals(0L, shop().pauseNanos(10L));
        assertEquals(5L, cpu.recentPerSecond("shop"));
        assertEquals(0L, cpu.recentPerSecond("other"));
    }

    @Test
    public void test_past_the_window_budget_it_waits_until_the_oldest_second_ages_out() {
        shop().turnEnded(60L);
        now.addAndGet(3 * SECOND + 250_000_000L);
        shop().turnEnded(40L);
        assertEquals(7 * SECOND - 250_000_000L, shop().pauseNanos(10L));
        now.addAndGet(7 * SECOND);
        assertEquals(0L, shop().pauseNanos(10L));
    }

    @Test
    public void test_a_reused_bucket_forgets_its_old_second() {
        shop().turnEnded(100L);
        now.addAndGet(10 * SECOND);
        shop().turnEnded(1L);
        assertEquals(0L, shop().pauseNanos(1L));
        assertEquals(0L, cpu.recentPerSecond("shop"));
    }

    @Test
    public void test_totals_count_instructions_and_throttled_turns_until_forgotten() {
        shop().turnEnded(7L);
        shop().turnEnded(0L);
        shop().throttled();
        final var totals = cpu.totalsByProject().get("shop");
        assertEquals(new ProjectServiceCpu.Totals(7L, 1L), totals);
        cpu.forgetProject("shop");
        assertTrue(cpu.totalsByProject().isEmpty());
    }

    @Test
    public void test_a_huge_budget_does_not_overflow() {
        shop().turnEnded(Long.MAX_VALUE / 2);
        assertEquals(0L, shop().pauseNanos(Long.MAX_VALUE));
    }
}
