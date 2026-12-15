package org.ccg.mpp.unit.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.data.MiddlewareCriteria;
import org.ccg.mpp.data.MiddlewareDefinition;
import org.ccg.mpp.data.MiddlewareMatch;
import org.ccg.mpp.data.MiddlewarePhase;
import org.ccg.mpp.data.MiddlewareTarget;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.junit.jupiter.api.Test;

public class MiddlewareDefinitionTest {
    private static MiddlewareDefinition auth(MiddlewareMatch match, boolean enabled) {
        return new MiddlewareDefinition("auth", MiddlewarePhase.INGRESS, 10, match, "checkToken", 2000L, enabled,
                "alice", "Bearer filter").stamped(3L, 100L, 200L, "alice");
    }

    @Test
    public void test_round_trips_through_json() {
        final var match = new MiddlewareMatch(new MiddlewareCriteria(List.of("POST"), "/orders", List.of()),
                List.of(new MiddlewareCriteria(List.of(), null, List.of("listOrders"))));
        final var definition = auth(match, true);
        final var copy = MiddlewareDefinition.fromJsonObject(definition.toJsonObject());

        assertEquals(definition, copy);
        assertEquals(definition.hashCode(), copy.hashCode());
        assertEquals(MiddlewarePhase.INGRESS, copy.getPhase());
        assertEquals(10, copy.getOrder());
        assertEquals("/orders", copy.getMatch().include().pathPrefix());
        assertEquals(List.of("listOrders"), copy.getMatch().exclude().getFirst().entrypoints());
        assertEquals("checkToken", copy.getProcedureName());
        assertEquals(2000L, copy.getTimeoutMs());
        assertEquals("alice", copy.getDefiner());
        assertEquals("Bearer filter", copy.getDescription());
        assertEquals(3L, copy.getVersion());
        assertTrue(copy.toString().contains("auth"));
    }

    @Test
    public void test_an_empty_match_writes_no_match_key() {
        final var json = auth(MiddlewareMatch.EVERYTHING, true).toJsonObject();

        assertFalse(json.has("match"));
        assertEquals(MiddlewareMatch.EVERYTHING, MiddlewareDefinition.fromJsonObject(json).getMatch());
    }

    @Test
    public void test_skipped_and_revoked_are_distinct() {
        final var userDisabled = auth(MiddlewareMatch.EVERYTHING, false);
        final var revoked = auth(MiddlewareMatch.EVERYTHING, true).disabledCopy("definer lost RUN", 300L);

        assertTrue(userDisabled.isSkipped());
        assertFalse(userDisabled.isRevoked());
        assertTrue(revoked.isRevoked());
        assertFalse(revoked.isSkipped());
        assertFalse(auth(MiddlewareMatch.EVERYTHING, true).isSkipped());
        assertFalse(auth(MiddlewareMatch.EVERYTHING, true).isRevoked());
    }

    @Test
    public void test_disabled_copy_keeps_everything_else() {
        final var original = auth(MiddlewareMatch.EVERYTHING, true);
        final var disabled = original.disabledCopy("gone", 300L);

        assertNotEquals(original, disabled);
        assertEquals(original.getVersion() + 1, disabled.getVersion());
        assertEquals("gone", disabled.getDisabledReason());
        assertEquals(original.getProcedureName(), disabled.getProcedureName());
        assertEquals(original.getMatch(), disabled.getMatch());
        assertEquals(300L, disabled.getUpdatedAt());
    }

    @Test
    public void test_equality_covers_each_field() {
        final var base = auth(MiddlewareMatch.EVERYTHING, true);
        assertEquals(base, base);
        assertNotEquals(base, new MiddlewareDefinition("auth", MiddlewarePhase.EGRESS, 10, MiddlewareMatch.EVERYTHING,
                "checkToken", 2000L, true, "alice", "Bearer filter").stamped(3L, 100L, 200L, "alice"));
    }

    @Test
    public void test_targets_round_trip_and_omitted_when_empty() {
        final var match = new MiddlewareMatch(
                new MiddlewareCriteria(List.of(), "/admin", List.of(),
                        Set.of(MiddlewareTarget.UNROUTED, MiddlewareTarget.FILE)),
                List.of(new MiddlewareCriteria(List.of(), "/admin/public", List.of(), Set.of(MiddlewareTarget.FILE))));
        final var json = auth(match, true).toJsonObject();
        final var copy = MiddlewareDefinition.fromJsonObject(json);

        final var written = new ArrayList<String>();
        json.get("match").asJsonObject().get("targets").asJsonArray()
                .forEach(target -> written.add(target.asJsonString().getValue()));
        assertEquals(List.of("FILE", "UNROUTED"), written);
        assertEquals(Set.of(MiddlewareTarget.FILE, MiddlewareTarget.UNROUTED), copy.getMatch().include().targets());
        assertEquals(Set.of(MiddlewareTarget.FILE), copy.getMatch().exclude().getFirst().targets());
        final var plain = auth(new MiddlewareMatch(new MiddlewareCriteria(List.of("GET"), null, List.of()), List.of()),
                true).toJsonObject();
        assertFalse(plain.get("match").asJsonObject().has("targets"));
    }

    @Test
    public void test_an_unknown_target_is_kept_and_written_back() {
        final var stored = new EJson().fromJson("""
                {"name":"auth","phase":"INGRESS","order":0,"procedureName":"checkToken","enabled":true,"version":1,
                 "match":{"targets":["FILE","FILES"],"exclude":[{"targets":["BOGUS"]}]}}""", JsonObject.class);
        final var definition = MiddlewareDefinition.fromJsonObject(stored);

        assertEquals(Set.of(MiddlewareTarget.FILE), definition.getMatch().include().targets());
        assertEquals(List.of("FILES", "BOGUS"), definition.getMatch().unknownTargets());
        final var written = new ArrayList<String>();
        definition.toJsonObject().get("match").asJsonObject().get("targets").asJsonArray()
                .forEach(target -> written.add(target.asJsonString().getValue()));
        assertEquals(List.of("FILE", "FILES"), written);
        assertTrue(auth(MiddlewareMatch.EVERYTHING, true).getMatch().unknownTargets().isEmpty());
    }
}
