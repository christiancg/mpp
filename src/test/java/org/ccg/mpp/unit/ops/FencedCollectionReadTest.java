package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationLocks;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.admin.ReadPathHelper;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.ccg.mpp.ops.req.agg.step.CountAggregationStep;
import org.ccg.mpp.ops.req.agg.step.LimitAggregationStep;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FencedCollectionReadTest {
    private static final long LOCK_TIMEOUT_MS = 200L;

    private final Configuration configuration = Configuration.getInstance();
    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final String collIdentifier = Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL);
    private final CountDownLatch held = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private Thread holder;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.setPrivateField(configuration, "transactionLockTimeoutMs", LOCK_TIMEOUT_MS);
    }

    @AfterEach
    public void tearDown() throws Exception {
        release.countDown();
        if (holder != null) {
            holder.join(5_000L);
        }
        TestUtils.setPrivateField(configuration, "transactionLockTimeoutMs",
                ConfigKey.TRANSACTION_LOCK_TIMEOUT_MS.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void holdTheWriteLockFenced() throws InterruptedException {
        holder = Thread.ofPlatform().start(() -> {
            try {
                locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
                locks.fence(List.of(collIdentifier));
                held.countDown();
                release.await();
                locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(held.await(5, TimeUnit.SECONDS));
    }

    private OperationResponse read() {
        return OperationLocks.withReadLocks(false, List.of(collIdentifier), OperationType.AGGREGATE,
                ErrorCode.ERROR_AGGREGATING,
                () -> new OperationResponse(OperationType.AGGREGATE, OperationStatus.OK, "read"));
    }

    private OperationResponse pointRead() {
        return OperationLocks.withPointReadLock(false, collIdentifier, OperationType.FIND_BY_ID,
                ErrorCode.ERROR_AGGREGATING, false,
                () -> new OperationResponse(OperationType.FIND_BY_ID, OperationStatus.OK, "read"));
    }

    @Test
    public void aReadOfAFencedCollectionAnswersInsteadOfWaiting() throws Exception {
        holdTheWriteLockFenced();

        final var started = System.nanoTime();
        final var answer = read();
        final var point = pointRead();

        assertEquals(ErrorCode.COLLECTION_FENCED.getCode(), answer.getErrorCode());
        assertEquals(ErrorCode.COLLECTION_FENCED.getCode(), point.getErrorCode());
        assertTrue((System.nanoTime() - started) / 1_000_000L < 10 * LOCK_TIMEOUT_MS);
    }

    @Test
    public void anAggregateOfAFencedCollectionAnswersInsteadOfWaiting() throws Exception {
        TestUtils.createTestProjectAndCollection();
        holdTheWriteLockFenced();
        final var count = new AggregateRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        count.setPipeline(List.of(new CountAggregationStep()));
        final var scan = new AggregateRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        scan.setPipeline(List.of(new LimitAggregationStep(5)));

        assertEquals(ErrorCode.COLLECTION_FENCED.getCode(),
                ReadPathHelper.processAggregate(count, null).getErrorCode());
        assertEquals(ErrorCode.COLLECTION_FENCED.getCode(), ReadPathHelper.processAggregate(scan, null).getErrorCode());
    }

    @Test
    public void aReadAlreadyWaitingWhenTheFenceIsSetAnswersInsteadOfHanging() throws Exception {
        final var fenceNow = new CountDownLatch(1);
        holder = Thread.ofPlatform().start(() -> {
            try {
                locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
                held.countDown();
                fenceNow.await();
                locks.fence(List.of(collIdentifier));
                release.await();
                locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(held.await(5, TimeUnit.SECONDS));
        final var answer = new OperationResponse[1];
        final var reader = Thread.ofPlatform().start(() -> answer[0] = read());
        Thread.sleep(LOCK_TIMEOUT_MS);

        fenceNow.countDown();
        reader.join(10 * LOCK_TIMEOUT_MS);

        assertFalse(reader.isAlive(), "a read waiting before the fence must not wait out the whole commit");
        assertEquals(ErrorCode.COLLECTION_FENCED.getCode(), answer[0].getErrorCode());
    }

    @Test
    public void releasingTheFenceLetsReadsWaitAgain() throws Exception {
        holdTheWriteLockFenced();
        release.countDown();
        holder.join(5_000L);

        assertFalse(locks.fences(List.of(collIdentifier)));
        assertEquals(OperationStatus.OK, read().getStatus());
    }

    @Test
    public void aFenceNeedsTheWriteLock() {
        locks.fence(List.of(collIdentifier));

        assertFalse(locks.fences(List.of(collIdentifier)));
    }
}
