package org.ccg.mpp.ops;

import static org.ccg.mpp.test.UniqueIndexFixture.assertAccepted;
import static org.ccg.mpp.test.UniqueIndexFixture.assertDuplicate;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.fs.RecordingForcer;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.test.RequiresDirectorySync;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.UniqueIndexFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@RequiresDirectorySync
public class UniqueGroupCommitTest {
    private static final FileSystem fs = IocContainer.get(FileSystem.class);
    private static final Cache cache = IocContainer.get(Cache.class);

    private final UniqueIndexFixture fixture = new UniqueIndexFixture();
    private RecordingForcer recorder;
    private GroupCommitFixture group;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        fixture.unique("email");
        recorder = RecordingForcer.install(true);
        group = new GroupCommitFixture(recorder);
    }

    @AfterEach
    public void tearDown() throws Exception {
        fs.indexMarkers().clear(TestGlobals.PROJECT, TestGlobals.COLL, "email");
        recorder.close();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @Test
    public void twoWritersOfOneValueInOneGroupAdmitTheFirst() throws Exception {
        final var responses = group.runQueued(List.of(() -> fixture.save("{\"_id\":\"a\",\"email\":\"x\"}"),
                () -> fixture.save("{\"_id\":\"b\",\"email\":\"X\"}"),
                () -> fixture.save("{\"_id\":\"c\",\"email\":\"z\"}")));

        assertAccepted(responses.get(0));
        assertDuplicate(responses.get(1));
        assertAccepted(responses.get(2));
        assertEquals(Set.of("a", "c"), fixture.storedIds());
    }

    @Test
    public void aDeleteEarlierInTheGroupFreesTheValue() throws Exception {
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x\"}"));
        fixture.runBackgroundMaintenance();

        final var responses = group
                .runQueued(List.of(() -> fixture.delete("a"), () -> fixture.save("{\"_id\":\"b\",\"email\":\"x\"}")));

        assertAccepted(responses.get(0));
        assertAccepted(responses.get(1));
    }

    @Test
    public void aDeleteEarlierInTheGroupFreesTheValueWhenTheIndexIsUnfinished() throws Exception {
        storeTwoDocumentsAndStopTrustingTheIndex();

        final var responses = group
                .runQueued(List.of(() -> fixture.delete("a"), () -> fixture.save("{\"_id\":\"b\",\"email\":\"x\"}")));

        assertAccepted(responses.get(0));
        assertAccepted(responses.get(1));
    }

    @Test
    public void anUpdateEarlierInTheGroupFreesTheOldValueAndHoldsTheNewOneWhenTheIndexIsUnfinished() throws Exception {
        storeTwoDocumentsAndStopTrustingTheIndex();

        final var responses = group.runQueued(List.of(() -> fixture.save("{\"_id\":\"a\",\"email\":\"y\"}"),
                () -> fixture.save("{\"_id\":\"b\",\"email\":\"x\"}"),
                () -> fixture.save("{\"_id\":\"c\",\"email\":\"Y\"}"),
                () -> fixture.save("{\"_id\":\"d\",\"email\":\"other\"}")));

        assertAccepted(responses.get(0));
        assertAccepted(responses.get(1));
        assertDuplicate(responses.get(2));
        assertDuplicate(responses.get(3));
    }

    @Test
    public void aDeleteEarlierInTheGroupFreesAnArrayValueTheIndexHoldsNoneOf() throws Exception {
        storeTwoDocumentsAndStopTrustingTheIndex();
        fs.indexMarkers().clear(TestGlobals.PROJECT, TestGlobals.COLL, "email");
        assertAccepted(fixture.save("{\"_id\":\"list\",\"email\":[1,2]}"));
        cache.evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);

        final var responses = group.runQueued(
                List.of(() -> fixture.delete("list"), () -> fixture.save("{\"_id\":\"b\",\"email\":[1,2]}")));

        assertAccepted(responses.get(0));
        assertAccepted(responses.get(1));
    }

    private void storeTwoDocumentsAndStopTrustingTheIndex() throws Exception {
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x\"}"));
        assertAccepted(fixture.save("{\"_id\":\"k\",\"email\":\"other\",\"pad\":\"" + "p".repeat(2000) + "\"}"));
        fixture.runBackgroundMaintenance();
        fs.indexMarkers().mark(TestGlobals.PROJECT, TestGlobals.COLL, "email");
        cache.evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);
    }
}
