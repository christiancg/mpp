package org.ccg.mpp.unit.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class ResourceDefinitionTest {
    private static final EJson eJson = new EJson();

    private static JsonObject body(String json) {
        return eJson.fromJson(json, JsonObject.class);
    }

    private static ResourceDefinition resource(String kind, String bodyJson) {
        return new ResourceDefinition("res", kind, true, "described", body(bodyJson), 4, 10, 20, "alice");
    }

    @ParameterizedTest
    @ValueSource(strings = {ResourceDefinition.CONFIG + "|{\"value\":{\"beta\":true,\"n\":[1,2]}}",
            ResourceDefinition.SECRET + "|{\"sealed\":{\"keyId\":\"9f2c41d0\",\"iv\":\"aXY=\",\"data\":\"ZGF0YQ==\"}}",
            ResourceDefinition.SERVICE + "|{\"source\":\"export function q() {}\",\"exports\":[\"q\"],"
                    + "\"definer\":\"alice\",\"options\":{\"idleTimeoutMs\":300000}}"})
    public void test_each_kind_round_trips_its_body(String kindAndBody) {
        final var separator = kindAndBody.indexOf('|');
        final var original = resource(kindAndBody.substring(0, separator), kindAndBody.substring(separator + 1));

        final var copy = ResourceDefinition.fromJsonObject(body(eJson.toJson(original.toJsonObject())));

        assertEquals(original, copy);
        assertEquals(original.hashCode(), copy.hashCode());
        assertEquals(original.getBody(), copy.getBody());
        assertEquals("described", copy.getDescription());
        assertEquals(4, copy.getVersion());
        assertEquals(10, copy.getCreatedAt());
        assertEquals(20, copy.getUpdatedAt());
        assertEquals("alice", copy.getUpdatedBy());
        assertTrue(copy.toString().contains("kind=" + original.getKind()));
    }

    @Test
    public void test_an_unknown_kind_on_read_is_an_error_not_a_skip() {
        final var json = resource(ResourceDefinition.CONFIG, "{\"value\":1}").toJsonObject();
        json.add("kind", new JsonString("ratelimiter"));

        final var refused = assertThrows(IllegalArgumentException.class, () -> ResourceDefinition.fromJsonObject(json));
        assertTrue(refused.getMessage().contains("ratelimiter"), refused.getMessage());

        json.remove("kind");
        assertThrows(IllegalArgumentException.class, () -> ResourceDefinition.fromJsonObject(json));
    }

    @Test
    public void test_a_definition_without_a_body_is_an_error() {
        final var json = resource(ResourceDefinition.CONFIG, "{\"value\":1}").toJsonObject();
        json.add("body", new JsonString("x"));

        assertThrows(IllegalArgumentException.class, () -> ResourceDefinition.fromJsonObject(json));
    }

    @Test
    public void test_the_body_is_never_shared_with_a_caller() {
        final var definition = resource(ResourceDefinition.CONFIG, "{\"value\":{\"a\":1}}");

        definition.getBody().add("value", new JsonString("changed"));
        definition.bodyValue("value").asJsonObject().add("b", new JsonString("x"));

        assertEquals(body("{\"value\":{\"a\":1}}"), definition.getBody());
        assertNull(definition.bodyValue("missing"));
    }

    @Test
    public void test_the_definer_is_read_from_a_service_body_only() {
        assertEquals("alice", resource(ResourceDefinition.SERVICE, "{\"definer\":\"alice\"}").getDefiner());
        assertNull(resource(ResourceDefinition.CONFIG, "{\"value\":1}").getDefiner());
    }

    @Test
    public void test_a_disabled_copy_records_the_reason_and_raises_the_version() {
        final var original = resource(ResourceDefinition.SERVICE, "{\"definer\":\"alice\"}");

        final var disabled = original.disabledCopy("lost RUN", 99);

        assertFalse(disabled.isEnabled());
        assertEquals("lost RUN", disabled.getDisabledReason());
        assertEquals(5, disabled.getVersion());
        assertEquals(99, disabled.getUpdatedAt());
        assertTrue(original.isEnabled());
        assertNotEquals(original, disabled);
        assertEquals(disabled, ResourceDefinition.fromJsonObject(disabled.toJsonObject()));
    }

    @Test
    public void test_a_missing_description_is_left_out_and_reads_back_as_null() {
        final var definition = new ResourceDefinition("res", ResourceDefinition.CONFIG, false, null,
                body("{\"value\":1}"), 1, 1, 1, null);

        final var json = definition.toJsonObject();

        assertFalse(json.has("description"));
        assertNull(ResourceDefinition.fromJsonObject(json).getDescription());
    }
}
