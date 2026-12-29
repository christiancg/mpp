package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.FieldChangeRequests.compare;
import static org.ccg.mpp.test.FieldChangeRequests.document;
import static org.ccg.mpp.test.FieldChangeRequests.increment;
import static org.ccg.mpp.test.FieldChangeRequests.json;
import static org.ccg.mpp.test.FieldChangeRequests.saveMessage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Set;
import java.util.TreeSet;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.SchemaValidationHelper;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.resp.AggregateResponse;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveWhereResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SaveFieldChangeTest {
    private static final int DOCUMENTS = 12;
    private static final String COLLECTION = "'project':'" + TestGlobals.PROJECT + "','collection':'" + TestGlobals.COLL
            + "'";
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final Configuration configuration = Configuration.getInstance();

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        for (var i = 0; i < DOCUMENTS; i++) {
            assertEquals(OperationStatus.OK, save("'object':" + seeded(i)).getStatus());
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "updateMaxMatches", ConfigKey.UPDATE_MAX_MATCHES.defaultValue());
        TestUtils.setPrivateField(configuration, "maxDocumentSize", ConfigKey.MAX_DOCUMENT_SIZE.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static String seeded(int i) {
        return "{'_id':'d" + i + "','n':" + i + ",'code':'c" + i + "','group':'" + (i % 3 == 0 ? "a" : "b")
                + "','meta':{'keep':1,'drop':2}}";
    }

    private OperationResponse send(String message) {
        return processor.processMessage(RequestParser.parseRequest(json(message)));
    }

    private OperationResponse save(String members) {
        return processor.processMessage(RequestParser.parseRequest(saveMessage(members)));
    }

    private JsonObject find(int i) {
        return assertInstanceOf(FindByIdResponse.class,
                send("{'type':'FIND_BY_ID'," + COLLECTION + ",'_id':'d" + i + "'}")).getObject();
    }

    private Set<String> ids(String steps) {
        final var ids = new TreeSet<String>();
        if (send("{'type':'AGGREGATE'," + COLLECTION + ",'aggregationSteps':" + steps
                + "}") instanceof AggregateResponse rows) {
            rows.getResults().forEach(row -> ids.add(row.get(Globals.PK_FIELD).asJsonString().getValue()));
        }
        return ids;
    }

    private static void assertUpdated(long count, OperationResponse response) {
        assertEquals(count,
                assertInstanceOf(SaveWhereResponse.class, response, response.getMessage()).getUpdatedCount());
    }

    private void assertRefusedWhole(ErrorCode expected, OperationResponse response) {
        assertEquals(expected.getCode(), response.getErrorCode(), response.getMessage());
        assertEquals(OperationType.SAVE, response.getType());
        assertNothingChanged();
    }

    private void assertNothingChanged() {
        for (var i = 0; i < DOCUMENTS; i++) {
            assertEquals(document(seeded(i)), find(i));
        }
    }

    @Test
    public void test_one_document_by_id() {
        assertUpdated(1, save("'_id':'d1','unset':['meta.drop','group'],'set':[{'fieldName':'state','value':'x'},"
                + "{'fieldName':'n','operator':{'type':'SUBS','operands':['n',5]}}]"));

        assertEquals(document("{'_id':'d1','n':-4,'code':'c1','meta':{'keep':1},'state':'x'}"), find(1));
        assertEquals(document(seeded(2)), find(2));
    }

    @Test
    public void test_every_match_is_computed_from_its_own_fields() {
        assertUpdated(4, save("'condition':" + compare("group", "EQUALS", "'a'") + "," + increment("n", 100)));

        for (var i = 0; i < DOCUMENTS; i++) {
            assertEquals(i % 3 == 0 ? i + 100 : i, find(i).get("n").asJsonNumber().doubleValue());
        }
    }

    @Test
    public void test_an_unknown_id_is_404_2_and_is_never_created() {
        for (final var id : new String[]{"nobody", "D1"}) {
            final var response = save("'_id':'" + id + "'," + increment("n", 1));

            assertEquals(OperationStatus.NOT_FOUND, response.getStatus());
            assertRefusedWhole(ErrorCode.DOCUMENT_NOT_FOUND, response);
        }
        assertEquals(DOCUMENTS, ids("[{'type':'SKIP','skip':0}]").size());
    }

    @Test
    public void test_a_condition_matching_nothing_is_ok_with_zero() {
        assertUpdated(0, save("'condition':" + compare("n", "GREATER_THAN", "500") + "," + increment("n", 1)));
        assertNothingChanged();
    }

    @Test
    public void test_setting_the_filtered_field_changes_each_match_once() {
        assertUpdated(6, save("'condition':" + compare("n", "SMALLER_THAN", "6") + "," + increment("n", 1)));

        for (var i = 0; i < DOCUMENTS; i++) {
            assertEquals(i < 6 ? i + 1 : i, find(i).get("n").asJsonNumber().doubleValue());
        }
    }

    @Test
    public void test_an_update_that_changes_nothing_still_counts() {
        assertUpdated(1, save("'_id':'d1','unset':['missing']"));
        assertNothingChanged();
    }

    @Test
    public void test_index_and_scan_agree_after_an_update() {
        assertEquals(OperationStatus.OK,
                send("{'type':'CREATE_INDEX'," + COLLECTION + ",'fieldName':'n'}").getStatus());
        assertUpdated(4, save("'condition':" + compare("group", "EQUALS", "'a'") + "," + increment("n", 100)));
        assertUpdated(1, save("'_id':'d1','unset':['n']"));

        final var filter = "{'type':'FILTER','operator':" + compare("n", "GREATER_THAN", "50") + "}";
        assertEquals(Set.of("d0", "d3", "d6", "d9"), ids("[" + filter + "]"));
        assertEquals(ids("[{'type':'SKIP','skip':0}," + filter + "]"), ids("[" + filter + "]"));
        assertEquals(Set.of(), ids("[{'type':'FILTER','operator':" + compare("n", "EQUALS", "1") + "}]"));
    }

    @Test
    public void test_one_bad_document_among_many_writes_nothing() {
        assertEquals(OperationStatus.OK, save("'object':{'_id':'odd','n':'many','group':'a'}").getStatus());

        final var response = save("'condition':" + compare("group", "EQUALS", "'a'") + "," + increment("n", 1));

        assertRefusedWhole(ErrorCode.UPDATE_NOT_APPLICABLE, response);
        assertEquals("The update can't be applied to a matching document: odd, can't set n: n is not a number",
                response.getMessage());
    }

    @Test
    public void test_the_schema_judges_the_updated_document() {
        assertEquals(OperationStatus.OK, send("{'type':'SAVE_SCHEMA'," + COLLECTION
                + ",'schema':{'type':'object','required':['code'],'properties':{'n':{'type':'number','minimum':0}}}}")
                .getStatus());

        assertRefusedWhole(ErrorCode.SCHEMA_VALIDATION_FAILED, save("'_id':'d1'," + increment("n", -2)));
        assertRefusedWhole(ErrorCode.SCHEMA_VALIDATION_FAILED, save("'_id':'d1','unset':['code']"));
        assertNull(SchemaValidationHelper
                .check(RequestParser.parseRequest(saveMessage("'_id':'d1'," + increment("n", -2)))));
        assertUpdated(1, save("'_id':'d1'," + increment("n", -1)));
    }

    @Test
    public void test_max_document_size_and_the_match_cap() throws Exception {
        TestUtils.setPrivateField(configuration, "maxDocumentSize", "1Kb");
        assertRefusedWhole(ErrorCode.DOCUMENT_TOO_LARGE,
                save("'_id':'d1','set':[{'fieldName':'x','value':'" + "x".repeat(2048) + "'}]"));

        TestUtils.setPrivateField(configuration, "updateMaxMatches", "3");
        assertRefusedWhole(ErrorCode.UPDATE_MATCHES_TOO_MANY,
                save("'condition':" + compare("group", "EQUALS", "'a'") + "," + increment("n", 1)));
    }

    @Test
    public void test_a_unique_index_refuses_a_duplicate_made_by_an_update() {
        assertEquals(OperationStatus.OK,
                send("{'type':'CREATE_INDEX'," + COLLECTION + ",'fieldName':'code','unique':true}").getStatus());

        assertRefusedWhole(ErrorCode.DUPLICATE_KEY, save("'_id':'d1','set':[{'fieldName':'code','value':'c2'}]"));
        assertUpdated(1, save("'_id':'d1','set':[{'fieldName':'code','value':'fresh'}]"));
    }

    @Test
    public void test_a_script_that_throws_writes_nothing() {
        assertRefusedWhole(ErrorCode.SCRIPT_FAILED, save("'_id':'d1','set':[{'fieldName':'n','operator':"
                + "{'type':'SCRIPT','script':'export default d => { throw new Error(1); }'}}]"));
    }

    @Test
    public void test_an_unregistered_collection_is_404_11() {
        final var response = send("{'type':'SAVE','project':'" + TestGlobals.PROJECT
                + "','collection':'neverCreated','_id':'a','unset':['b']}");

        assertEquals("404-11", response.getErrorCode());
    }
}
