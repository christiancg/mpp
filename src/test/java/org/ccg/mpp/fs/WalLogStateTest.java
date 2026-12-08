package org.ccg.mpp.fs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class WalLogStateTest {
    private static final String PROJECT = "walStateProject";
    private static final String COLL = "walStateColl";

    @TempDir
    File tmp;

    private File log;

    @BeforeEach
    public void setUp() throws Exception {
        final var fixture = new StorageFixture(tmp, PROJECT, COLL);
        fixture.seed(0, "a", "b");
        log = fixture.paths.writeAheadLog(PROJECT, COLL);
    }

    private WalLogState state() throws IOException {
        return WalLogState.of(log, log.getAbsolutePath(), PROJECT, COLL);
    }

    @Test
    public void test_a_seeded_state_is_answered_without_reading_the_log() throws IOException {
        final var seeded = state();
        final var known = seeded.getKnownLength();
        Files.write(log.toPath(), new byte[]{'W', 'R', 0}, StandardOpenOption.APPEND);

        assertSame(seeded, state());
        assertEquals(known, state().getKnownLength(), "the log is not statted again");
    }

    @Test
    public void test_a_state_marked_for_reseeding_reads_the_log_again() throws IOException {
        final var known = state().getKnownLength();
        Files.write(log.toPath(), new byte[]{'W', 'R', 0}, StandardOpenOption.APPEND);

        state().reseedOnNextUse();

        assertEquals(known, state().getKnownLength());
        final var bytes = Files.readAllBytes(log.toPath());
        assertEquals(bytes.length, WalWriteGroup.writtenEnd(bytes, known) == known ? bytes.length : -1,
                "the reseed erases the torn end it finds");
    }
}
