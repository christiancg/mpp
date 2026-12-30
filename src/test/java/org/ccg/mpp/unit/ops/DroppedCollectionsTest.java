package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.TriggerDeadLetterCap;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.ccg.mpp.ops.req.DropCollectionRequest;
import org.ccg.mpp.ops.req.DropProjectRequest;
import org.ccg.mpp.ops.resource.ServiceLifecycle;
import org.ccg.mpp.ops.resource.ServiceLifecycleHolder;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.utils.ReflectionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class DroppedCollectionsTest {
    private static final String KEY = TestGlobals.PROJECT + "|" + TestGlobals.COLL;

    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ListenManager listenManager = IocContainer.get(ListenManager.class);

    @BeforeEach
    public void setUp() throws Exception {
        listenManager.stopWorkers();
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterEach
    public void tearDown() throws Exception {
        listenManager.stopWorkers();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private Map<String, ?> applyStates() throws ReflectiveOperationException {
        final var tracker = TestUtils.getPrivateField(listenManager, "applyTracker", Object.class);
        return TestUtils.getPrivateField(tracker, "states", new ReflectionUtils.TypeToken<>() {
        });
    }

    private Map<String, ?> collectionToListens() throws ReflectiveOperationException {
        return TestUtils.getPrivateField(listenManager, "collectionToListens", new ReflectionUtils.TypeToken<>() {
        });
    }

    private UUID listen() {
        final var request = new AggregateRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setPipeline(List.of());
        return listenManager.register(UUID.randomUUID(), request, "hash");
    }

    private void applyOnce() {
        listenManager.openBatch(List.of(KEY)).close();
    }

    @Test
    public void dropForgetsApplyStateAndEmptySets() throws Exception {
        final var stopped = listen();
        assertTrue(listenManager.unregister(stopped));
        assertFalse(collectionToListens().containsKey(KEY), "the last listen leaving a key removes its set");

        listen();
        applyOnce();
        assertTrue(applyStates().containsKey(KEY));

        assertEquals(OperationStatus.OK,
                processor.processMessage(new DropCollectionRequest(TestGlobals.PROJECT, TestGlobals.COLL)).getStatus());

        assertFalse(applyStates().containsKey(KEY), "a dropped collection keeps no apply state");
        assertFalse(collectionToListens().containsKey(KEY), "the ended listen leaves no empty set behind");
    }

    @Test
    public void dropProjectForgetsEveryApplyStateOfIt() throws Exception {
        applyOnce();
        listenManager.openBatch(List.of("otherdb|" + TestGlobals.COLL)).close();

        assertEquals(OperationStatus.OK,
                processor.processMessage(new DropProjectRequest(TestGlobals.PROJECT)).getStatus());

        assertFalse(applyStates().containsKey(KEY));
        assertTrue(applyStates().containsKey("otherdb|" + TestGlobals.COLL));
    }

    @Test
    public void dropProjectEvictsTheDefinitionFolderLocks() throws Exception {
        final var folders = List.of(Globals.PROCEDURES_FOLDER, Globals.ENTRYPOINTS_FOLDER, Globals.MIDDLEWARES_FOLDER,
                Globals.STATIC_MOUNTS_FOLDER, Globals.RESOURCES_FOLDER);
        for (final var folder : folders) {
            locks.lock(TestGlobals.PROJECT, folder);
            locks.release(TestGlobals.PROJECT, folder);
        }
        final Map<String, ?> lockMap = TestUtils.getPrivateField(locks, "locks", new ReflectionUtils.TypeToken<>() {
        });
        final var proceduresKey = Cache.getCollectionIdentifier(TestGlobals.PROJECT, Globals.PROCEDURES_FOLDER);
        assertTrue(lockMap.containsKey(proceduresKey));
        final var remembered = Cache.canonicalNames(TestGlobals.PROJECT, Globals.PROCEDURES_FOLDER);

        assertEquals(OperationStatus.OK,
                processor.processMessage(new DropProjectRequest(TestGlobals.PROJECT)).getStatus());

        for (final var folder : folders) {
            assertFalse(lockMap.containsKey(Cache.getCollectionIdentifier(TestGlobals.PROJECT, folder)),
                    "the dropped project's " + folder + " lock is evicted");
        }
        assertNotSame(remembered, Cache.canonicalNames(TestGlobals.PROJECT, Globals.PROCEDURES_FOLDER),
                "evicting the lock looks the identifier up again, so the drop forgets it afterwards");
    }

    @Test
    public void dropProjectStopsItsServicesAndForgetsItsResources() throws Exception {
        final var stopped = new ArrayList<String>();
        final var hooks = IocContainer.get(ServiceLifecycleHolder.class);
        hooks.install(new ServiceLifecycle() {
            @Override
            public void retire(String projectName, String name) {
                stopped.add(projectName + "|" + name);
            }

            @Override
            public void retireProject(String projectName) {
                stopped.add(projectName);
            }

            @Override
            public JsonObject instanceOf(String projectName, String name) {
                return new JsonObject();
            }
        });
        final var body = new JsonObject();
        body.add("value", new JsonString("v"));
        final var resources = IocContainer.get(ResourceCache.class);
        resources.put(TestGlobals.PROJECT,
                new ResourceDefinition("flags", ResourceDefinition.CONFIG, true, null, body, 1L, 1L, 1L, null));
        try {
            assertEquals(OperationStatus.OK,
                    processor.processMessage(new DropProjectRequest(TestGlobals.PROJECT)).getStatus());

            assertEquals(List.of(TestGlobals.PROJECT), stopped);
            assertNull(resources.get(TestGlobals.PROJECT, "flags"));
        } finally {
            hooks.reset();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void dropProjectForgetsItsDeadLetterOverCapState() throws Exception {
        final Set<String> overCap = TestUtils.getPrivateStaticField(TriggerDeadLetterCap.class, "overCap", Set.class);
        overCap.add(TestGlobals.PROJECT);
        overCap.add("otherdb");
        try {
            assertEquals(OperationStatus.OK,
                    processor.processMessage(new DropProjectRequest(TestGlobals.PROJECT)).getStatus());

            assertFalse(overCap.contains(TestGlobals.PROJECT), "a dropped project leaves no over-cap state behind");
            assertTrue(overCap.contains("otherdb"));
        } finally {
            overCap.clear();
        }
    }
}
