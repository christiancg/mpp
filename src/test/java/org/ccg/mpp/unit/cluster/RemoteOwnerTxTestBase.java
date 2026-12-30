package org.ccg.mpp.unit.cluster;

import static org.ccg.mpp.test.ClusterTestHarness.node;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.UUID;
import org.ccg.mpp.cluster.ClusterRouter;
import org.ccg.mpp.cluster.ownership.OwnershipManager;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.admin.AdminCollectionEntry;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.TxCommitLog;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.test.ClusterTestHarness;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

abstract class RemoteOwnerTxTestBase {
    final ClusterTestHarness cluster = new ClusterTestHarness();
    final Configuration config = Configuration.getInstance();
    final ClusterRouter router = IocContainer.get(ClusterRouter.class);
    final OwnershipManager ownership = IocContainer.get(OwnershipManager.class);
    final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    final FileSystem fs = IocContainer.get(FileSystem.class);
    final EJson eJson = IocContainer.get(EJson.class);
    String coll;
    UUID clientId;

    abstract String collectionPrefix();

    void beforeClusterStart() {
    }

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.resetClients();
        beforeClusterStart();
        cluster.start(false, 10_000L);
        TestUtils.setPrivateField(config, "clusterEnabled", true);
        cluster.configureMembership(2, node("self", 19990), node("other", cluster.serverPort()));
        coll = collectionOwnedByOther();
        AdminOperationHelper.saveCollectionEntry(new AdminCollectionEntry(TestGlobals.PROJECT, coll));
        fs.createCollectionFile(TestGlobals.PROJECT, coll);
        clientId = clientTracker.addClient(TestUtils.clientSocket());
    }

    @AfterEach
    public void tearDown() throws Exception {
        releaseSessions();
        cluster.stop();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    void releaseSessions() throws Exception {
        for (final var session : clientTracker.txSessionsSnapshot().values()) {
            final var transaction = clientTracker.getActiveTransaction(session.clientId());
            if (transaction != null) {
                TxCommitLog.clearLocalCommit(transaction.getTransactionId().toString());
            }
        }
    }

    private String collectionOwnedByOther() {
        for (var i = 0; i < 500; i++) {
            final var candidate = collectionPrefix() + i;
            if (!ownership.isOwner(TestGlobals.PROJECT, candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("no collection owned by the other node");
    }

    static JsonObject document(String id) {
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString(id));
        return object;
    }

    void makeTheOwnerTheOnlyNode() throws Exception {
        cluster.configureMembership(1, node("other", cluster.serverPort()));
    }

    void removeCollectionFolder() {
        final var folder = new File(
                TestGlobals.PATH + Globals.FILE_SEPARATOR + TestGlobals.PROJECT + Globals.FILE_SEPARATOR + coll);
        final var files = folder.listFiles();
        if (files != null) {
            for (final var file : files) {
                assertTrue(file.delete(), "could not delete " + file);
            }
        }
        assertTrue(folder.delete(), "could not delete " + folder);
    }

    OperationStatus findStatus(String id) {
        final var find = new FindByIdRequest(TestGlobals.PROJECT, coll);
        find.set_id(id);
        return processor.processMessage(find).getStatus();
    }
}
