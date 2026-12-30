package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.junit.jupiter.api.Test;

public class NodeCryptoBudgetTest {
    private static final long MEMORY_BUDGET = 64L * 1024 * 1024;
    private static final long DEADLINE_MILLIS = 300L;
    private static final long OVERRUN_MILLIS = 10_000L;
    private static final long SIGNATURES = 100;
    private static final long KEY_OPERATION_TICKS = (1L << 16) / 1024;

    private record Bindings(ResourceLimits limits, Consumer<String> console) implements HostBindings {
        @Override
        public JsonObject args() {
            return new JsonObject();
        }

        @Override
        public ProjectAccess project() {
            return null;
        }
    }

    private static ScriptResult run(String source, long deadlineMillis, long memoryBudgetBytes) {
        return new SimpleJs().run(source,
                new Bindings(new ResourceLimits(-1, deadlineMillis, 200, memoryBudgetBytes), _ -> {
                }));
    }

    private static void assertStoppedByTheDeadline(String source) {
        final var start = System.nanoTime();
        final var result = run(source, DEADLINE_MILLIS, MEMORY_BUDGET);
        final var elapsedMillis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(result.isError());
        assertEquals("ScriptTimeoutError", result.getErrorName(), result.getErrorMessage());
        assertTrue(elapsedMillis < OVERRUN_MILLIS, "ran " + elapsedMillis + " ms past the deadline");
    }

    @Test
    public void test_scrypt_charges_its_working_memory_to_the_script_budget() {
        final var result = run(
                "import { scryptSync } from 'crypto';"
                        + " return scryptSync('pw', 'salt', 8, { N: 2 ** 20, r: 8, maxmem: 2 ** 31 - 1 }).length;",
                OVERRUN_MILLIS, MEMORY_BUDGET);
        assertTrue(result.isError());
        assertEquals("ScriptMemoryError", result.getErrorName(), result.getErrorMessage());
    }

    @Test
    public void test_scrypt_fits_a_budget_that_covers_its_working_memory_and_releases_it() {
        final var result = run("import { scryptSync } from 'crypto'; let total = 0;"
                + " for (let i = 0; i < 6; i++) { total += scryptSync('pw', 'salt', 8, { N: 2 ** 14 }).length; }"
                + " return total;", OVERRUN_MILLIS * 3, 24L * 1024 * 1024);
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
    }

    @Test
    public void test_a_scrypt_loop_honours_the_deadline() {
        assertStoppedByTheDeadline("import { scryptSync } from 'crypto';"
                + " while (true) { scryptSync('pw', 'salt', 8, { N: 2 ** 14 }); }");
    }

    @Test
    public void test_a_long_pbkdf2_derivation_honours_the_deadline() {
        assertStoppedByTheDeadline(
                "import { pbkdf2Sync } from 'crypto';" + " pbkdf2Sync('pw', 'salt', 10000000, 64, 'sha512');");
    }

    @Test
    public void test_hashing_a_large_buffer_in_a_loop_honours_the_deadline() {
        assertStoppedByTheDeadline("import { createHash } from 'crypto'; const data = Buffer.alloc(1 << 20);"
                + " while (true) { createHash('sha256').update(data).digest(); }");
    }

    @Test
    public void test_every_signature_charges_the_key_operation_cost_to_the_instruction_budget() {
        final var result = run(
                "import { generateKeyPairSync, sign } from 'crypto';"
                        + " const { privateKey } = generateKeyPairSync('ed25519');" + " for (let i = 0; i < "
                        + SIGNATURES + "; i++) { sign(null, Buffer.from('m'), privateKey); }" + " return 1;",
                OVERRUN_MILLIS * 3, MEMORY_BUDGET);
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        final var instructions = result.getMetrics().instructions();
        assertTrue(instructions >= SIGNATURES * KEY_OPERATION_TICKS, "charged only " + instructions + " instructions");
    }

    @Test
    public void test_rsa_key_generation_in_a_loop_honours_the_deadline() {
        assertStoppedByTheDeadline("import { generateKeyPairSync } from 'crypto';"
                + " while (true) { generateKeyPairSync('rsa', { modulusLength: 2048 }); }");
    }
}
