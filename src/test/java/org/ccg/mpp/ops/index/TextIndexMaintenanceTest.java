package org.ccg.mpp.ops.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntConsumer;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fault.FaultAction;
import org.ccg.mpp.fault.FaultInjector;
import org.ccg.mpp.fault.FaultPoint;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.utils.TextIndexName;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TextIndexMaintenanceTest {
    private static final String FIELD = "body";
    private static final String TEXT_INDEX = TextIndexName.of(FIELD);
    private static final long UNBOUNDED = Long.MAX_VALUE;
    private Cache cache;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        cache = IocContainer.get(Cache.class);
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static DbEntry document(String id, JsonBaseElement body) {
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString(id));
        if (body != null) {
            object.add(FIELD, body);
        }
        return DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, object);
    }

    private static DbEntry document(String id, String body) {
        return document(id, new JsonString(body));
    }

    private static void build(List<DbEntry> documents, long budget) throws Exception {
        TextFieldBuilder.build(TestGlobals.PROJECT, TestGlobals.COLL, TEXT_INDEX, budget,
                sink -> documents.forEach(sink::accept));
    }

    private Map<String, Set<String>> postings() throws Exception {
        final var entries = cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, TEXT_INDEX,
                String.class);
        final var byWord = new TreeMap<String, Set<String>>();
        if (entries != null) {
            for (final var entry : entries) {
                byWord.put(entry.getValue(), new TreeSet<>(entry.getIds()));
            }
        }
        return byWord;
    }

    private Map<String, Set<String>> postingsFromDisk() throws Exception {
        cache.evictFieldIndexAllTypes(TestGlobals.PROJECT, TestGlobals.COLL, TEXT_INDEX);
        return postings();
    }

    private static List<String> filesOfTheIndex() {
        final var folder = new File(
                TestGlobals.PATH + File.separator + TestGlobals.PROJECT + File.separator + TestGlobals.COLL);
        final var names = folder.list((_, name) -> name.contains(TEXT_INDEX));
        return names == null ? List.of() : Arrays.stream(names).sorted().toList();
    }

    private static void maintain(DbEntry current, List<IndexedValue> priors) throws Exception {
        final var id = "a";
        final Map<String, List<IndexedValue>> byId = priors == null ? null : Map.of(id, priors);
        final var documents = new HashMap<String, DbEntry>();
        if (current != null) {
            documents.put(id, current);
        }
        FieldMaintenance.maintain(TestGlobals.PROJECT, TestGlobals.COLL, TEXT_INDEX, List.of(id), documents, byId,
                new CanonicalIds(TestGlobals.PROJECT, TestGlobals.COLL));
    }

    private static List<IndexedValue> prior(String body) {
        return Collections.singletonList(body == null ? null : IndexedValue.ofWords(new JsonString(body)));
    }

    @Test
    public void test_a_document_gives_every_word_of_its_plain_strings_once() throws Exception {
        final var array = new JsonArray();
        array.add(new JsonString("Red shoe"));
        array.add(new JsonString("shoe box"));
        array.add(new JsonNumber(3));
        build(List.of(document("a", "The red, red fox"), document("b", array), document("c", (JsonBaseElement) null),
                document("d", "Café")), UNBOUNDED);

        assertEquals(Map.of("box", Set.of("b"), "cafe", Set.of("d"), "fox", Set.of("a"), "red", Set.of("a", "b"),
                "shoe", Set.of("b"), "the", Set.of("a")), postingsFromDisk());
    }

    @Test
    public void test_several_runs_merge_to_the_file_one_pass_writes() throws Exception {
        final var documents = new ArrayList<DbEntry>();
        for (var i = 0; i < 300; i++) {
            documents.add(document("d" + i, "word" + i % 37 + " common other" + i % 11));
        }
        build(documents, UNBOUNDED);
        final var inOnePass = postingsFromDisk();

        build(documents, 2_000);

        assertEquals(inOnePass, postingsFromDisk());
        assertTrue(filesOfTheIndex().stream().noneMatch(name -> name.contains(".run")), filesOfTheIndex().toString());
    }

    @Test
    public void test_a_build_that_fails_after_a_run_leaves_no_file_behind() throws Exception {
        final var documents = new ArrayList<DbEntry>();
        for (var i = 0; i < 100; i++) {
            documents.add(document("d" + i, "word" + i));
        }
        final var faultInjector = IocContainer.get(FaultInjector.class);
        final var originalHalt = TestUtils.getPrivateField(faultInjector, "halt", IntConsumer.class);
        TestUtils.setPrivateField(faultInjector, "enabled", true);
        TestUtils.setPrivateField(faultInjector, "halt", (IntConsumer) _ -> {
            throw new IllegalStateException("halted");
        });
        try {
            faultInjector.arm(FaultPoint.TEXT_INDEX_RUN_WRITTEN, FaultAction.HALT,
                    Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL));
            assertThrows(IllegalStateException.class, () -> build(documents, 500));
            assertFalse(filesOfTheIndex().isEmpty(), "the first run landed before the fault");
            IocContainer.get(FileSystem.class).dropIndex(TestGlobals.PROJECT, TestGlobals.COLL, TEXT_INDEX);
        } finally {
            faultInjector.releaseAll();
            TestUtils.setPrivateField(faultInjector, "enabled", false);
            TestUtils.setPrivateField(faultInjector, "halt", originalHalt);
        }

        assertEquals(List.of(), filesOfTheIndex());
    }

    @Test
    public void test_a_drop_sweeps_leftover_runs_and_their_temporary_copies() throws Exception {
        build(List.of(document("a", "x")), UNBOUNDED);
        final var folder = new File(
                TestGlobals.PATH + File.separator + TestGlobals.PROJECT + File.separator + TestGlobals.COLL);
        final var base = TestGlobals.COLL + "-" + TEXT_INDEX + "-String";
        for (final var leftover : List.of(".run0", ".run12.repair", ".runx")) {
            assertTrue(new File(folder, base + leftover).createNewFile());
        }

        IocContainer.get(FileSystem.class).dropIndex(TestGlobals.PROJECT, TestGlobals.COLL, TEXT_INDEX);

        assertEquals(List.of(base + ".runx"), filesOfTheIndex());
        assertTrue(new File(folder, base + ".runx").delete());
    }

    @Test
    public void test_an_update_removes_only_the_words_it_lost() throws Exception {
        build(List.of(document("a", "alpha beta")), UNBOUNDED);

        maintain(document("a", "beta gamma"), prior("alpha beta"));

        assertEquals(Map.of("beta", Set.of("a"), "gamma", Set.of("a")), postings());
        assertEquals(postings(), postingsFromDisk());
    }

    @Test
    public void test_an_insert_and_a_delete() throws Exception {
        build(List.of(), UNBOUNDED);

        maintain(document("a", "one two"), prior(null));
        assertEquals(Map.of("one", Set.of("a"), "two", Set.of("a")), postingsFromDisk());

        maintain(null, prior("one two"));
        assertEquals(Map.of(), postingsFromDisk());
    }

    @Test
    public void test_writes_applied_out_of_order_converge_on_the_current_words() throws Exception {
        for (final var order : List.of(List.of("y z", "x y"), List.of("x y", "y z"))) {
            build(List.of(document("a", "x y")), UNBOUNDED);
            for (final var priorBody : order) {
                maintain(document("a", "y"), prior(priorBody));
            }
            assertEquals(Map.of("y", Set.of("a")), postingsFromDisk(), "order " + order);
        }
    }

    @Test
    public void test_several_priors_of_one_id_in_one_batch() throws Exception {
        build(List.of(document("a", "x y")), UNBOUNDED);
        final var priors = new ArrayList<IndexedValue>();
        priors.add(IndexedValue.ofWords(new JsonString("x y")));
        priors.add(IndexedValue.ofWords(new JsonString("y z")));

        maintain(document("a", "y w"), priors);

        assertEquals(Map.of("w", Set.of("a"), "y", Set.of("a")), postingsFromDisk());
    }

    @Test
    public void test_a_batch_without_priors_reads_the_words_the_index_holds() throws Exception {
        build(List.of(document("a", "x y"), document("b", "x")), UNBOUNDED);

        maintain(document("a", "y z"), null);

        assertEquals(Map.of("x", Set.of("b"), "y", Set.of("a"), "z", Set.of("a")), postingsFromDisk());
    }
}
