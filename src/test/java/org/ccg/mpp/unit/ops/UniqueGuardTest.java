package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.UniqueIndexFixture.assertAccepted;
import static org.ccg.mpp.test.UniqueIndexFixture.assertCollision;
import static org.ccg.mpp.test.UniqueIndexFixture.assertDuplicate;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.UniqueIndexFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class UniqueGuardTest {
    private final UniqueIndexFixture fixture = new UniqueIndexFixture();

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @Test
    public void aDuplicateIsRefusedWhileTheHolderIsStillPending() throws Exception {
        fixture.unique("email");
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x@y.z\"}"));

        assertDuplicate(fixture.save("{\"_id\":\"b\",\"email\":\"x@y.z\"}"));
        assertEquals(Set.of("a"), fixture.storedIds());
    }

    @Test
    public void aDuplicateIsRefusedOnceTheHolderIsIndexed() throws Exception {
        fixture.unique("email");
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x@y.z\"}"));
        fixture.runBackgroundMaintenance();

        assertDuplicate(fixture.save("{\"_id\":\"b\",\"email\":\"X@Y.Z\"}"));
    }

    @Test
    public void theRefusalNamesTheIndexTheRefusedDocumentAndTheHolder() {
        fixture.unique("email");
        assertAccepted(fixture.save("{\"_id\":\"holder\",\"email\":\"x\"}"));

        assertCollision("writer", "holder", fixture.save("{\"_id\":\"writer\",\"email\":\"x\"}"));
        assertCollision("second", "first",
                fixture.bulkSave("{\"_id\":\"first\",\"email\":\"y\"}", "{\"_id\":\"second\",\"email\":\"Y\"}"));
    }

    @Test
    public void nullAndMissingNeverCollide() {
        fixture.unique("email");
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":null}"));
        assertAccepted(fixture.save("{\"_id\":\"b\",\"email\":null}"));
        assertAccepted(fixture.save("{\"_id\":\"c\"}"));
        assertAccepted(fixture.save("{\"_id\":\"d\"}"));
    }

    @Test
    public void aCompoundKeyNeedsEveryPartEqual() throws Exception {
        fixture.unique("tenant,email");
        assertAccepted(fixture.save("{\"_id\":\"a\",\"tenant\":\"t1\",\"email\":\"x\"}"));
        assertAccepted(fixture.save("{\"_id\":\"b\",\"tenant\":\"t2\",\"email\":\"x\"}"));
        assertAccepted(fixture.save("{\"_id\":\"c\",\"tenant\":\"t1\",\"email\":null}"));
        assertAccepted(fixture.save("{\"_id\":\"d\",\"tenant\":\"t1\",\"email\":null}"));

        assertDuplicate(fixture.save("{\"_id\":\"e\",\"tenant\":\"T1\",\"email\":\"X\"}"));
        fixture.runBackgroundMaintenance();
        assertDuplicate(fixture.save("{\"_id\":\"e\",\"tenant\":\"T1\",\"email\":\"X\"}"));
    }

    @Test
    public void everyKindOfValueIsCompared() throws Exception {
        fixture.unique("v");
        final var values = new String[]{"1", "true", "\"1\"", "[1,2]", "{\"a\":1}",
                "\"#datetime(2026-01-01T00:00:00)\""};
        for (var i = 0; i < values.length; i++) {
            assertAccepted(fixture.save("{\"_id\":\"a" + i + "\",\"v\":" + values[i] + "}"));
        }
        for (final var value : values) {
            assertDuplicate(fixture.save("{\"_id\":\"b\",\"v\":" + value + "}"));
        }
        fixture.runBackgroundMaintenance();
        for (final var value : values) {
            assertDuplicate(fixture.save("{\"_id\":\"b\",\"v\":" + value + "}"));
        }
    }

    @Test
    public void aDocumentKeepsItsOwnValueAndFreesItWhenItMoves() throws Exception {
        fixture.unique("email");
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x\"}"));
        fixture.runBackgroundMaintenance();
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x\",\"n\":1}"));
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"y\"}"));

        assertAccepted(fixture.save("{\"_id\":\"b\",\"email\":\"x\"}"));
        assertDuplicate(fixture.save("{\"_id\":\"c\",\"email\":\"y\"}"));
    }

    @Test
    public void aDeletedHolderFreesItsValue() throws Exception {
        fixture.unique("email");
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x\"}"));
        fixture.runBackgroundMaintenance();
        assertAccepted(fixture.delete("a"));

        assertAccepted(fixture.save("{\"_id\":\"b\",\"email\":\"x\"}"));
    }

    @Test
    public void aBulkIsJudgedByTheStateItLeaves() throws Exception {
        fixture.unique("email");
        assertAccepted(fixture.bulkSave("{\"_id\":\"a\",\"email\":\"x\"}", "{\"_id\":\"b\",\"email\":\"y\"}"));
        fixture.runBackgroundMaintenance();

        assertAccepted(fixture.bulkSave("{\"_id\":\"a\",\"email\":\"y\"}", "{\"_id\":\"b\",\"email\":\"x\"}"));
        assertDuplicate(fixture.bulkSave("{\"_id\":\"c\",\"email\":\"z\"}", "{\"_id\":\"d\",\"email\":\"Z\"}"));
        assertDuplicate(fixture.bulkSave("{\"_id\":\"c\",\"email\":\"z\"}", "{\"_id\":\"d\",\"email\":\"x\"}"));
        assertEquals(Set.of("a", "b"), fixture.storedIds());
    }

    @Test
    public void everyUniqueIndexIsChecked() {
        fixture.unique("email");
        fixture.unique("phone");
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x\",\"phone\":\"1\"}"));

        assertDuplicate(fixture.save("{\"_id\":\"b\",\"email\":\"y\",\"phone\":\"1\"}"));
        assertDuplicate(fixture.save("{\"_id\":\"b\",\"email\":\"x\",\"phone\":\"2\"}"));
    }

    @Test
    public void theCheckHoldsWhenTheIndexIsNotResident() throws Exception {
        fixture.unique("email");
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x\"}"));
        fixture.runBackgroundMaintenance();
        IocContainer.get(Cache.class).userCache().evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);

        assertDuplicate(fixture.save("{\"_id\":\"b\",\"email\":\"x\"}"));
        assertAccepted(fixture.save("{\"_id\":\"b\",\"email\":\"w\"}"));
    }
}
