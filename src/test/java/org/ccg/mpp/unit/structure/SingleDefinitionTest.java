package org.ccg.mpp.unit.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.ccg.mpp.unit.structure.JavaSources.JavaSourceFile;
import org.junit.jupiter.api.Test;

public class SingleDefinitionTest {
    private static final String OPS = "src/main/java/org/ccg/mpp/ops/";
    private static final Set<String> SYNCED_FILE_MODES = Set.of("rwd", "rws");
    private static final Set<String> MAX_DOCUMENT_BYTES_READERS = Set.of(
            "src/main/java/org/ccg/mpp/config/Configuration.java", OPS + "DocumentSizeGuard.java",
            OPS + "TriggerRunLog.java");
    private static final Set<String> TRIGGER_STAGERS = Set.of(OPS + "OperationProcessor.java",
            OPS + "tx/CommittedOpTriggers.java");
    private static final Pattern MAX_DOCUMENT_BYTES_READ = Pattern.compile("\\bgetMaxDocumentBytes\\(");
    private static final Pattern TRIGGER_STAGING = Pattern.compile("\\bTriggerHelper\\.(stage\\w*|runStaged)\\(");
    private static final Pattern DIRECT_LISTEN_MARK = Pattern.compile("\\blistenManager\\.markDirty\\(");

    static Set<String> filesOpeningInASyncedMode(List<JavaSourceFile> files) {
        final var found = new TreeSet<String>();
        for (final var file : files) {
            if (file.text().stringLiterals().stream().anyMatch(SYNCED_FILE_MODES::contains)) {
                found.add(file.relativePath());
            }
        }
        return found;
    }

    static Set<String> filesWhoseCodeMatches(List<JavaSourceFile> files, Pattern pattern) {
        final var found = new TreeSet<String>();
        for (final var file : files) {
            if (pattern.matcher(file.text().code()).find()) {
                found.add(file.relativePath());
            }
        }
        return found;
    }

    @Test
    public void test_no_file_is_opened_in_a_synced_mode() {
        assertTrue(filesOpeningInASyncedMode(JavaSources.under(JavaSources.MAIN)).isEmpty(),
                "Durability is the explicit SyncedWrites forces at each write step; open files with \"rw\", never"
                        + " \"rwd\"/\"rws\"");
    }

    @Test
    public void test_only_the_size_guard_and_the_trigger_chunker_read_max_document_bytes() {
        assertEquals(MAX_DOCUMENT_BYTES_READERS,
                filesWhoseCodeMatches(JavaSources.under(JavaSources.MAIN), MAX_DOCUMENT_BYTES_READ),
                "maxDocumentBytes is refused in one place, DocumentSizeGuard; call it instead of reading the limit");
    }

    @Test
    public void test_triggers_are_staged_only_from_the_write_handlers() {
        assertEquals(TRIGGER_STAGERS, filesWhoseCodeMatches(JavaSources.under(JavaSources.MAIN), TRIGGER_STAGING),
                "Write side effects fire from OperationProcessor's write handlers and the transaction commit, never "
                        + "from a write helper that replicated applies also reach");
    }

    @Test
    public void test_listens_are_marked_dirty_only_through_a_sink() {
        assertEquals(Set.of(), filesWhoseCodeMatches(JavaSources.under(JavaSources.MAIN), DIRECT_LISTEN_MARK),
                "A write helper marks listens through the DirtySink its caller handed it, so a transaction or a "
                        + "replicated batch defers them; calling listenManager.markDirty notifies mid-batch");
    }

    @Test
    public void test_a_synthetic_direct_listen_mark_is_caught_but_not_a_sink_mark() {
        final var direct = JavaSources.parse("Direct.java",
                "class Direct { void f() { listenManager.markDirty(db, coll); } }");
        final var throughSink = JavaSources.parse("Sink.java",
                "class Sink { void f() { sink.markDirty(db, coll); } }\n// listenManager.markDirty(db, coll)\n");
        assertEquals(Set.of("Direct.java"), filesWhoseCodeMatches(List.of(direct, throughSink), DIRECT_LISTEN_MARK));
    }

    @Test
    public void test_a_synthetic_synced_open_is_caught() {
        final var file = JavaSources.parse("X.java",
                "class X { void f() throws Exception { new java.io.RandomAccessFile(\"a\", \"rwd\"); } }");
        assertEquals(Set.of("X.java"), filesOpeningInASyncedMode(List.of(file)));
    }

    @Test
    public void test_a_synthetic_reader_or_stager_is_caught_but_not_inside_a_string_or_comment() {
        final var reader = JavaSources.parse("Reader.java",
                "class Reader { long f() { return c.getMaxDocumentBytes(); } }");
        final var mentioned = JavaSources.parse("Mentioned.java",
                "class Mentioned { String s = \"getMaxDocumentBytes()\"; }\n// TriggerHelper.runStaged(x)\n");
        final var stager = JavaSources.parse("Stager.java",
                "class Stager { void f() { TriggerHelper.stageSave(r); } }");
        final var files = List.of(reader, mentioned, stager);
        assertEquals(Set.of("Reader.java"), filesWhoseCodeMatches(files, MAX_DOCUMENT_BYTES_READ));
        assertEquals(Set.of("Stager.java"), filesWhoseCodeMatches(files, TRIGGER_STAGING));
    }
}
