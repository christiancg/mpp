package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.UniqueIndexFixture.assertAccepted;
import static org.ccg.mpp.test.UniqueIndexFixture.assertCollision;
import static org.ccg.mpp.test.UniqueIndexFixture.assertDuplicate;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;
import java.util.UUID;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.req.CommitTransactionRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.StartTransactionRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.UniqueIndexFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class UniqueTransactionTest {
    private final UniqueIndexFixture fixture = new UniqueIndexFixture();
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private UUID clientId;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.resetClients();
        fixture.unique("email");
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x\"}"));
        fixture.runBackgroundMaintenance();
        clientId = IocContainer.get(ClientTracker.class).addClient(TestUtils.clientSocket());
        assertAccepted(processor.processMessage(new StartTransactionRequest(), clientId));
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private OperationResponse save(String json) {
        return processor.processMessage(fixture.saveRequest(json), clientId);
    }

    private OperationResponse bulk(String... documents) {
        return processor.processMessage(fixture.bulkRequest(documents), clientId);
    }

    private OperationResponse deleteHolder() {
        final var request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id("a");
        return processor.processMessage(request, clientId);
    }

    private void commit() {
        assertAccepted(processor.processMessage(new CommitTransactionRequest(), clientId));
    }

    @Test
    public void aBufferedWriteCollidesWithCommittedAndBufferedOnes() throws Exception {
        assertCollision("b", "a", save("{\"_id\":\"b\",\"email\":\"X\"}"));
        assertAccepted(save("{\"_id\":\"b\",\"email\":\"y\"}"));
        assertCollision("c", "b", save("{\"_id\":\"c\",\"email\":\"y\"}"));
        assertDuplicate(bulk("{\"_id\":\"c\",\"email\":\"w\"}", "{\"_id\":\"d\",\"email\":\"y\"}"));
        commit();

        assertEquals(Set.of("a", "b"), fixture.storedIds());
    }

    @Test
    public void aValueFreedInsideTheTransactionCanBeTaken() throws Exception {
        assertAccepted(deleteHolder());
        assertAccepted(save("{\"_id\":\"b\",\"email\":\"x\"}"));
        commit();

        assertEquals(Set.of("b"), fixture.storedIds());
        assertDuplicate(fixture.save("{\"_id\":\"c\",\"email\":\"x\"}"));
    }

    @Test
    public void aBufferedUpdateFreesTheOldValueAndHoldsTheNewOne() throws Exception {
        assertAccepted(save("{\"_id\":\"a\",\"email\":\"moved\"}"));
        assertAccepted(bulk("{\"_id\":\"b\",\"email\":\"x\"}"));
        assertDuplicate(save("{\"_id\":\"c\",\"email\":\"moved\"}"));
        commit();

        assertEquals(Set.of("a", "b"), fixture.storedIds());
    }
}
