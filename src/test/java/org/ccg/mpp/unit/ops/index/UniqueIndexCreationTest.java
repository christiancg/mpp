package org.ccg.mpp.unit.ops.index;

import static org.ccg.mpp.test.UniqueIndexFixture.assertAccepted;
import static org.ccg.mpp.test.UniqueIndexFixture.assertDuplicate;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.data.admin.AdminCollectionEntry;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.req.CreateIndexRequest;
import org.ccg.mpp.ops.req.DropIndexRequest;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.UniqueIndexFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class UniqueIndexCreationTest {
    private final UniqueIndexFixture fixture = new UniqueIndexFixture();
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);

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

    private Set<String> indexes() {
        return cache.getIndexesForCollection(TestGlobals.PROJECT, TestGlobals.COLL);
    }

    private Set<String> uniqueIndexes() {
        return cache.getUniqueIndexes(TestGlobals.PROJECT, TestGlobals.COLL);
    }

    private void twoWithTheSameEmail() {
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x\"}"));
        assertAccepted(fixture.save("{\"_id\":\"b\",\"email\":\"X\"}"));
    }

    @Test
    public void existingDuplicatesRefuseTheIndexAndLeaveNothing() {
        twoWithTheSameEmail();

        final var refused = fixture.createIndex("email", true);

        assertDuplicate(refused);
        assertTrue(refused.getMessage().contains("a and b") || refused.getMessage().contains("b and a"),
                refused.getMessage());
        assertTrue(indexes().isEmpty());
        assertFalse(fs.indexMarkers().isMarked(TestGlobals.PROJECT, TestGlobals.COLL, "email"));
        assertAccepted(fixture.delete("b"));
        fixture.unique("email");
        assertEquals(Set.of("email"), uniqueIndexes());
    }

    @Test
    public void existingDuplicateArraysAndCompoundKeysAreFound() {
        assertAccepted(fixture.save("{\"_id\":\"a\",\"tags\":[1,2],\"t\":\"k\"}"));
        assertAccepted(fixture.save("{\"_id\":\"b\",\"tags\":[1,2],\"t\":\"K\"}"));

        assertDuplicate(fixture.createIndex("tags", true));
        assertDuplicate(fixture.createIndex("t,tags", true));
    }

    @Test
    public void aPlainIndexIsPromotedOnlyWhenItHoldsNoDuplicates() {
        twoWithTheSameEmail();
        assertAccepted(fixture.createIndex("email", false));
        assertDuplicate(fixture.createIndex("email", true));
        assertEquals(Set.of("email"), indexes());
        assertTrue(uniqueIndexes().isEmpty());

        assertAccepted(fixture.delete("b"));
        fixture.unique("email");
        assertEquals(Set.of("email"), uniqueIndexes());
        assertDuplicate(fixture.save("{\"_id\":\"c\",\"email\":\"x\"}"));
    }

    @Test
    public void askingForAPlainIndexLeavesAUniqueOneUnique() {
        fixture.unique("email");

        final var again = fixture.createIndex("email", false);

        assertAccepted(again);
        assertEquals("Index already exists for field: email", again.getMessage());
        assertEquals(Set.of("email"), uniqueIndexes());
    }

    @Test
    public void droppingTheIndexLiftsTheRule() {
        fixture.unique("email");
        assertAccepted(fixture.save("{\"_id\":\"a\",\"email\":\"x\"}"));
        assertAccepted(processor.processMessage(new DropIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, "email")));

        assertTrue(uniqueIndexes().isEmpty());
        assertAccepted(fixture.save("{\"_id\":\"b\",\"email\":\"x\"}"));
    }

    @Test
    public void aUniqueRequestNamesOneIndex() {
        final var request = CreateIndexRequest.ofFields(TestGlobals.PROJECT, TestGlobals.COLL, List.of("a", "b"));
        request.setUnique(true);

        final var refused = RequestValidator.validate(request);

        assertFalse(refused.isValid());
        assertTrue(refused.getErrorMessage().contains("\"a,b\""), refused.getErrorMessage());
    }

    @Test
    public void badCompoundNamesAreRefused() {
        for (final var name : List.of("a,", ",a", "a,a", "a,b,c,d,e", "a,_id", "x".repeat(70) + "," + "y".repeat(70))) {
            assertFalse(isValidName(name), name);
        }
        assertTrue(isValidName("a,b,c,d"));
    }

    private static boolean isValidName(String indexName) {
        return RequestValidator.validate(new CreateIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, indexName))
                .isValid();
    }

    @Test
    public void theAdminEntryKeepsTheRule() {
        fixture.unique("tenant,email");
        final var stored = cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);

        final var read = AdminCollectionEntry.fromJsonObject(stored.getData());

        assertEquals(Set.of("tenant,email"), read.getUniqueIndexes());
        assertEquals(read.getIndexes(), stored.getIndexes());
    }
}
