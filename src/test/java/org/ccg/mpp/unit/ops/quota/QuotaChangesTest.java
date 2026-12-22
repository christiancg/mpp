package org.ccg.mpp.unit.ops.quota;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotas;
import org.ccg.mpp.ops.quota.QuotaChanges;
import org.ccg.mpp.ops.req.CreateProjectRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.SetProjectQuotasRequest;
import org.junit.jupiter.api.Test;

public class QuotaChangesTest {
    private static JsonObject quotas(String name, Object value) {
        final var object = new JsonObject();
        if (value == null) {
            object.add(name, JsonNull.INSTANCE);
        } else if (value instanceof String text) {
            object.add(name, new JsonString(text));
        } else {
            object.add(name, new JsonNumber((Number) value));
        }
        return object;
    }

    private static String refusal(JsonObject quotas) {
        final var result = QuotaChanges.validate(quotas, true);
        assertFalse(result.isValid());
        assertEquals(ErrorCode.INVALID_PROJECT_QUOTA, result.getErrorCode());
        return result.getErrorMessage();
    }

    @Test
    public void test_absent_quotas_are_optional_on_create_and_required_on_set() {
        assertTrue(QuotaChanges.validate(null, false).isValid());
        assertTrue(refusal(null).contains("quotas is required"));
        assertTrue(QuotaChanges.validate(new JsonObject(), false).isValid());
        assertTrue(refusal(new JsonObject()).contains("at least one quota"));
    }

    @Test
    public void test_each_bad_value_is_refused_with_its_reason() {
        assertTrue(refusal(quotas("bogus", 1)).contains("quotas.bogus is not a project quota"));
        assertTrue(refusal(quotas("services", 1.5)).contains("whole number"));
        assertTrue(refusal(quotas("services", "4")).contains("whole number"));
        assertTrue(refusal(quotas("services", 1e300)).contains("whole number"));
        assertTrue(refusal(quotas("services", -1)).contains("must not be negative"));
        assertTrue(refusal(quotas("collections", 0)).contains("is invalid"));
        assertTrue(QuotaChanges.validate(quotas("services", null), true).isValid());
        assertTrue(QuotaChanges.validate(quotas("dataBytes", 0), true).isValid());
    }

    @Test
    public void test_parse_keeps_nulls_as_resets_and_applied_merges() {
        final var object = quotas("services", 4);
        object.add("dataBytes", JsonNull.INSTANCE);
        final var changes = QuotaChanges.parse(object);
        assertEquals(2, changes.size());
        final var applied = QuotaChanges.applied(Map.of("dataBytes", 9L, "collections", 3L), changes);
        assertEquals(Map.of("services", 4L, "collections", 3L), applied);
        assertTrue(QuotaChanges.parse(null).isEmpty());
        assertTrue(new QuotaChanges.Change(ProjectQuota.SERVICES, null).resets());
        assertFalse(new QuotaChanges.Change(ProjectQuota.SERVICES, 1L).resets());
    }

    @Test
    public void test_requests_hand_out_typed_changes_with_resets_and_no_json() {
        final var set = (SetProjectQuotasRequest) RequestParser.parseRequest(
                "{\"type\":\"SET_PROJECT_QUOTAS\",\"projectName\":\"shop\",\"quotas\":{\"services\":4,\"dataBytes\":null}}");
        assertEquals(List.of(new QuotaChanges.Change(ProjectQuota.SERVICES, 4L),
                new QuotaChanges.Change(ProjectQuota.DATA_BYTES, null)), set.getQuotaChanges());
        final var create = (CreateProjectRequest) RequestParser
                .parseRequest("{\"type\":\"CREATE_PROJECT\",\"projectName\":\"shop\"}");
        assertTrue(create.getQuotaChanges().isEmpty());
    }

    @Test
    public void test_above_default_finds_the_first_value_past_the_server_default() {
        final var quotas = IocContainer.get(ProjectQuotas.class);
        final var limit = quotas.defaultOf(ProjectQuota.SERVICES);
        assertNull(QuotaChanges.aboveDefault(List.of(new QuotaChanges.Change(ProjectQuota.SERVICES, limit),
                new QuotaChanges.Change(ProjectQuota.COLLECTIONS, null)), quotas));
        final var above = new QuotaChanges.Change(ProjectQuota.SERVICES, limit + 1);
        assertEquals(above, QuotaChanges.aboveDefault(List.of(above), quotas));
    }
}
