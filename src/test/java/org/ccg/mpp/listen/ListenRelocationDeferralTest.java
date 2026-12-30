package org.ccg.mpp.listen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.events.DocumentEvent;
import org.ccg.mpp.bckg_ops.events.Event;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.req.CreateCollectionRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ListenRelocationDeferralTest {
    private static final String COLL = "relocatingColl";
    private static final String KEY = Cache.getCollectionIdentifier(TestGlobals.PROJECT, COLL);

    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ListenManager listenManager = IocContainer.get(ListenManager.class);
    private final Configuration config = Configuration.getInstance();
    private final List<Boolean> heldBackAtEachEvent = new ArrayList<>();
    private BackgroundTaskManager originalTaskManager;
    private Long originalMaxPageBytes;
    private Long originalMaxDocumentBytes;
    private EventType failOn;

    private final class RecordingTaskManager extends BackgroundTaskManager {
        @Override
        public void submitBackgroundTask(Event op) {
            if (op instanceof DocumentEvent entityEvent && entityEvent.getCollName().equals(COLL)) {
                heldBackAtEachEvent.add(listenManager.applySnapshot(Set.of(KEY)) == null);
                if (entityEvent.getType() == failOn) {
                    throw new IllegalStateException("simulated failure mid-relocation");
                }
            }
        }
    }

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        originalTaskManager = TestUtils.getPrivateStaticField(SaveOperationHelper.class, "taskManager",
                BackgroundTaskManager.class);
        TestUtils.setPrivateStaticField(SaveOperationHelper.class, "taskManager", new RecordingTaskManager());
        originalMaxPageBytes = config.getMaxPageBytes();
        originalMaxDocumentBytes = config.getMaxDocumentBytes();
        TestUtils.setPrivateField(config, "maxPageBytes", 2000L);
        TestUtils.setPrivateField(config, "maxDocumentBytes", 100_000L);
        assertEquals(OperationStatus.OK,
                processor.processMessage(new CreateCollectionRequest(TestGlobals.PROJECT, COLL)).getStatus());
        save("keep", "k".repeat(280));
        save("a", "small");
        heldBackAtEachEvent.clear();
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateStaticField(SaveOperationHelper.class, "taskManager", originalTaskManager);
        TestUtils.setPrivateField(config, "maxPageBytes", originalMaxPageBytes);
        TestUtils.setPrivateField(config, "maxDocumentBytes", originalMaxDocumentBytes);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static SaveRequest saveOf(String id, String value) {
        final var request = new SaveRequest(TestGlobals.PROJECT, COLL);
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString(id));
        object.add("v", new JsonString(value));
        request.setDocument(object);
        request.set_id(id);
        return request;
    }

    private void save(String id, String value) {
        assertEquals(OperationStatus.OK, processor.processMessage(saveOf(id, value)).getStatus());
    }

    @Test
    public void test_a_relocating_save_holds_listens_back_for_the_whole_move() {
        save("a", "x".repeat(1780));

        assertEquals(List.of(true, true), heldBackAtEachEvent,
                "between the delete and the insert a lock-free listen re-run saw the document missing and pushed it");
        assertNotNull(listenManager.applySnapshot(Set.of(KEY)), "the hold must end with the save");
    }

    @Test
    public void test_an_in_place_save_does_not_hold_listens_back() {
        save("keep", "k".repeat(200));

        assertEquals(List.of(false), heldBackAtEachEvent);
    }

    @Test
    public void test_a_relocation_that_fails_still_releases_the_hold() {
        failOn = EventType.DELETED;

        final var response = processor.processMessage(saveOf("a", "x".repeat(1780)));

        assertNotEquals(OperationStatus.OK, response.getStatus());
        assertTrue(heldBackAtEachEvent.getFirst());
        assertNotNull(listenManager.applySnapshot(Set.of(KEY)), "a failed relocation left every listen held back");
    }
}
