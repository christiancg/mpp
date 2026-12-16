package org.ccg.mpp.unit.ops.index;

import static org.ccg.mpp.test.UniqueIndexFixture.assertAccepted;
import static org.ccg.mpp.test.UniqueIndexFixture.assertDuplicate;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cluster.HybridClock;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.req.ReindexRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.UniqueIndexFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class CompoundIndexMaintenanceTest {
    private static final String INDEX = "tenant,email";
    private final UniqueIndexFixture fixture = new UniqueIndexFixture();
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final HybridClock clock = IocContainer.get(HybridClock.class);

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        fixture.unique(INDEX);
        assertAccepted(fixture.bulkSave("{\"_id\":\"a\",\"tenant\":\"t\",\"email\":\"x\"}",
                "{\"_id\":\"b\",\"tenant\":\"t\",\"email\":\"y\"}", "{\"_id\":\"c\",\"tenant\":\"t\"}"));
        fixture.runBackgroundMaintenance();
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private List<List<String>> indexedIds() throws Exception {
        final var entries = Objects.requireNonNullElse(
                cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, INDEX, String.class),
                List.<FieldIndexEntry<String>>of());
        return entries.stream().map(entry -> List.copyOf(new TreeSet<>(entry.getIds())))
                .sorted(Comparator.comparing(List::getFirst)).toList();
    }

    @Test
    public void anUpdateMovesTheEntryAndADeleteRemovesIt() throws Exception {
        assertEquals(List.of(List.of("a"), List.of("b")), indexedIds());

        assertAccepted(fixture.save("{\"_id\":\"a\",\"tenant\":\"t\",\"email\":null}"));
        fixture.runBackgroundMaintenance();
        assertEquals(List.of(List.of("b")), indexedIds());

        assertAccepted(fixture.save("{\"_id\":\"c\",\"tenant\":\"t\",\"email\":\"x\"}"));
        assertAccepted(fixture.delete("b"));
        fixture.runBackgroundMaintenance();
        assertEquals(List.of(List.of("c")), indexedIds());
    }

    @Test
    public void reindexRebuildsTheSameEntriesAndKeepsTheRule() throws Exception {
        assertAccepted(
                processor.processMessage(new ReindexRequest(TestGlobals.PROJECT, TestGlobals.COLL, List.of(INDEX))));

        assertEquals(List.of(List.of("a"), List.of("b")), indexedIds());
        assertEquals(Set.of(INDEX), cache.getUniqueIndexes(TestGlobals.PROJECT, TestGlobals.COLL));
        assertDuplicate(fixture.save("{\"_id\":\"d\",\"tenant\":\"T\",\"email\":\"Y\"}"));
    }

    @Test
    public void aReplicatedDuplicateIsAppliedAndReindexKeepsBoth() throws Exception {
        assertAccepted(SaveOperationHelper.executeSave(
                fixture.saveRequest("{\"_id\":\"d\",\"tenant\":\"t\",\"email\":\"x\"}"), clock.next(), (_, _) -> {
                }));

        assertEquals(Set.of("a", "b", "c", "d"), fixture.storedIds());
        assertAccepted(
                processor.processMessage(new ReindexRequest(TestGlobals.PROJECT, TestGlobals.COLL, List.of(INDEX))));
        assertEquals(List.of(List.of("a", "d"), List.of("b")), indexedIds());
        assertDuplicate(fixture.save("{\"_id\":\"e\",\"tenant\":\"t\",\"email\":\"x\"}"));
        assertAccepted(fixture.save("{\"_id\":\"b\",\"tenant\":\"t\",\"email\":\"z\"}"));
    }
}
