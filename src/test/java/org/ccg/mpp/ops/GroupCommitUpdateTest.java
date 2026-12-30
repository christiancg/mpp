package org.ccg.mpp.ops;

import static org.ccg.mpp.test.FieldChangeRequests.increment;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.ccg.mpp.fs.RecordingForcer;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.FieldChangeRequests;
import org.ccg.mpp.test.RequiresDirectorySync;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@RequiresDirectorySync
public class GroupCommitUpdateTest {
    private RecordingForcer recorder;
    private GroupCommitFixture fixture;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        recorder = RecordingForcer.install(true);
        fixture = new GroupCommitFixture(recorder);
        seed("counter", 0);
    }

    @AfterEach
    public void tearDown() throws Exception {
        recorder.close();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void seed(String id, int value) {
        assertEquals(OperationStatus.OK, fixture
                .process(FieldChangeRequests.request("'document':{'_id':'" + id + "','n':" + value + "}")).getStatus());
    }

    private OperationResponse add(String id, int by) {
        return fixture.process(FieldChangeRequests.request("'_id':'" + id + "'," + increment("n", by)));
    }

    private double valueOf(String id) {
        final var find = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        find.set_id(id);
        return assertInstanceOf(FindByIdResponse.class, fixture.process(find)).getDocument().get("n").asJsonNumber()
                .doubleValue();
    }

    private static void assertUpdatedOne(OperationResponse response) {
        assertEquals(1L,
                assertInstanceOf(ConditionalSaveResponse.class, response, response.getMessage()).getUpdatedCount());
    }

    @Test
    public void test_updates_of_distinct_ids_share_one_force() throws Exception {
        for (var number = 0; number < 6; number++) {
            seed("c" + number, number);
        }

        final var responses = fixture.runQueued(GroupCommitFixture.times(6, number -> add("c" + number, 10)));

        responses.forEach(GroupCommitUpdateTest::assertUpdatedOne);
        assertEquals(1L, fixture.walForces());
        for (var number = 0; number < 6; number++) {
            assertEquals(number + 10, valueOf("c" + number));
        }
    }

    @Test
    public void test_updates_of_one_id_in_one_queue_each_read_the_one_before() throws Exception {
        final var responses = fixture.runQueued(GroupCommitFixture.times(5, _ -> add("counter", 1)));

        responses.forEach(GroupCommitUpdateTest::assertUpdatedOne);
        assertEquals(5, valueOf("counter"));
        assertEquals(5L, fixture.walForces(), "each update of the id waits for the previous one to settle");
    }

    @Test
    public void test_an_update_queued_after_a_plain_save_of_its_id_sees_the_save() throws Exception {
        final var responses = fixture.runQueued(
                List.of(() -> fixture.process(FieldChangeRequests.request("'document':{'_id':'counter','n':40}")),
                        () -> add("counter", 2)));

        assertEquals(OperationStatus.OK, responses.get(0).getStatus());
        assertUpdatedOne(responses.get(1));
        assertEquals(42, valueOf("counter"));
    }

    @Test
    public void test_an_update_queued_after_a_delete_of_its_id_finds_nothing() throws Exception {
        final var responses = fixture.runQueued(List.of(() -> fixture.delete("counter"), () -> add("counter", 1)));

        assertEquals(OperationStatus.OK, responses.get(0).getStatus());
        assertEquals(ErrorCode.DOCUMENT_NOT_FOUND.getCode(), responses.get(1).getErrorCode());
    }

    @Test
    public void test_an_update_after_a_taken_back_update_of_its_id_reads_the_stored_value() throws Exception {
        final var failedOnce = new AtomicBoolean();
        recorder.refusingWhen(
                (_, name) -> GroupCommitFixture.WAL.equals(name) && failedOnce.compareAndSet(false, true));

        final var responses = fixture.runQueued(List.of(() -> add("counter", 100), () -> add("counter", 1)));

        assertEquals(ErrorCode.ERROR_SAVING_DOCUMENT.getCode(), responses.get(0).getErrorCode());
        assertUpdatedOne(responses.get(1));
        assertEquals(1, valueOf("counter"));
    }

    @Test
    public void test_an_update_and_a_save_of_distinct_ids_share_one_force() throws Exception {
        final var responses = fixture
                .runQueued(List.of(() -> add("counter", 3), () -> fixture.save("other", "v"), () -> add("counter", 4)));

        assertUpdatedOne(responses.get(0));
        assertEquals(OperationStatus.OK, responses.get(1).getStatus());
        assertUpdatedOne(responses.get(2));
        assertEquals(7, valueOf("counter"));
        assertEquals(2L, fixture.walForces(), "the second update of counter starts the next batch");
    }

    @Test
    public void test_an_update_of_a_missing_id_alone_answers_not_found_and_forces_nothing() {
        recorder.clear();

        assertEquals(ErrorCode.DOCUMENT_NOT_FOUND.getCode(), add("absent", 1).getErrorCode());
        assertEquals(0L, fixture.walForces());
    }
}
