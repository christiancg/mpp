package org.ccg.mpp.unit.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.ccg.mpp.data.EntrypointDefinition;
import org.ccg.mpp.data.MiddlewareCriteria;
import org.ccg.mpp.data.MiddlewareMatch;
import org.ccg.mpp.data.MiddlewareTarget;
import org.ccg.mpp.data.RequestTarget;
import org.junit.jupiter.api.Test;

public class MiddlewareMatchTest {
    private static final EntrypointDefinition LIST_ORDERS = entrypoint("listOrders", "GET", "/orders");
    private static final EntrypointDefinition GET_ORDER = entrypoint("getOrder", "GET", "/orders/{id}");
    private static final EntrypointDefinition CREATE_ORDER = entrypoint("createOrder", "POST", "/orders");
    private static final EntrypointDefinition ARCHIVE = entrypoint("archive", "GET", "/orders-archive");
    private static final EntrypointDefinition TENANT = entrypoint("tenant", "GET", "/{tenant}/orders");
    private static final EntrypointDefinition ROOT = entrypoint("root", "GET", "/");

    private static EntrypointDefinition entrypoint(String name, String method, String path) {
        return new EntrypointDefinition(name, method, path, "p", 0L, true, "alice", null, 1L, 0L, 0L, "alice");
    }

    private static MiddlewareCriteria prefix(String pathPrefix) {
        return new MiddlewareCriteria(List.of(), pathPrefix, List.of());
    }

    private static MiddlewareCriteria names(String... entrypoints) {
        return new MiddlewareCriteria(List.of(), null, List.of(entrypoints));
    }

    @Test
    public void test_everything_wraps_every_entrypoint() {
        for (final var entrypoint : List.of(LIST_ORDERS, GET_ORDER, CREATE_ORDER, ARCHIVE, TENANT, ROOT)) {
            assertTrue(MiddlewareMatch.EVERYTHING.wraps(entrypoint), entrypoint.getName());
        }
        assertTrue(MiddlewareMatch.EVERYTHING.isEverything());
    }

    @Test
    public void test_a_prefix_covers_whole_segments_only() {
        final var match = new MiddlewareMatch(prefix("/orders"), List.of());

        assertTrue(match.wraps(LIST_ORDERS));
        assertTrue(match.wraps(GET_ORDER));
        assertFalse(match.wraps(ARCHIVE));
        assertFalse(match.wraps(ROOT));
    }

    @Test
    public void test_a_literal_never_matches_a_parameter_segment() {
        assertFalse(new MiddlewareMatch(prefix("/orders"), List.of()).wraps(TENANT));
        assertFalse(new MiddlewareMatch(prefix("/orders/latest"), List.of()).wraps(GET_ORDER));
    }

    @Test
    public void test_the_root_prefix_covers_everything() {
        assertTrue(new MiddlewareMatch(prefix("/"), List.of()).wraps(TENANT));
    }

    @Test
    public void test_criteria_are_anded() {
        final var match = new MiddlewareMatch(new MiddlewareCriteria(List.of("GET"), "/orders", List.of("getOrder")),
                List.of());

        assertTrue(match.wraps(GET_ORDER));
        assertFalse(match.wraps(LIST_ORDERS));
        assertFalse(match.wraps(CREATE_ORDER));
    }

    @Test
    public void test_methods_and_names_compare_exactly() {
        assertFalse(new MiddlewareMatch(new MiddlewareCriteria(List.of("POST"), null, List.of()), List.of())
                .wraps(GET_ORDER));
        assertFalse(new MiddlewareMatch(names("GetOrder"), List.of()).wraps(GET_ORDER));
    }

    @Test
    public void test_exclude_by_name_leaves_one_entrypoint_out() {
        final var match = new MiddlewareMatch(prefix("/orders"), List.of(names("listOrders")));

        assertTrue(match.wraps(GET_ORDER));
        assertTrue(match.wraps(CREATE_ORDER));
        assertFalse(match.wraps(LIST_ORDERS));
    }

    @Test
    public void test_exclude_rules_are_ored() {
        final var match = new MiddlewareMatch(MiddlewareCriteria.ANY, List.of(names("listOrders"), prefix("/{x}")));

        assertFalse(match.wraps(LIST_ORDERS));
        assertTrue(match.wraps(GET_ORDER));
        assertFalse(new MiddlewareMatch(MiddlewareCriteria.ANY, List.of(names("listOrders"), names("getOrder")))
                .wraps(GET_ORDER));
    }

    @Test
    public void test_exclude_rule_criteria_are_anded() {
        final var match = new MiddlewareMatch(MiddlewareCriteria.ANY,
                List.of(new MiddlewareCriteria(List.of("GET"), "/orders", List.of())));

        assertFalse(match.wraps(GET_ORDER));
        assertFalse(match.wraps(LIST_ORDERS));
        assertTrue(match.wraps(CREATE_ORDER));
    }

    @Test
    public void test_excluding_an_uncovered_entrypoint_changes_nothing() {
        final var match = new MiddlewareMatch(prefix("/orders"), List.of(names("root")));

        assertFalse(match.wraps(ROOT));
        assertTrue(match.wraps(GET_ORDER));
    }

    @Test
    public void test_round_trips_exclude_through_json() {
        final var match = new MiddlewareMatch(new MiddlewareCriteria(List.of("GET", "POST"), "/orders", List.of()),
                List.of(names("listOrders"), new MiddlewareCriteria(List.of("GET"), "/orders/public", List.of())));

        assertEquals(match, MiddlewareMatch.fromJsonObject(match.toJsonObject()));
    }

    @Test
    public void test_an_empty_exclude_is_not_written() {
        final var json = new MiddlewareMatch(prefix("/orders"), List.of()).toJsonObject();

        assertFalse(json.has("exclude"));
        assertEquals("/orders", json.get("pathPrefix").asJsonString().getValue());
        assertEquals(MiddlewareMatch.EVERYTHING, MiddlewareMatch.fromJsonObject(null));
        assertEquals(MiddlewareCriteria.ANY, MiddlewareCriteria.fromJsonObject(null));
    }

    private static RequestTarget file(String... segments) {
        return new RequestTarget(MiddlewareTarget.FILE, "site", "GET", List.of(segments));
    }

    private static RequestTarget unrouted(String method, String... segments) {
        return new RequestTarget(MiddlewareTarget.UNROUTED, null, method, List.of(segments));
    }

    private static MiddlewareCriteria targets(String pathPrefix, MiddlewareTarget... kinds) {
        return new MiddlewareCriteria(List.of(), pathPrefix, List.of(), Set.of(kinds));
    }

    @Test
    public void test_missing_targets_in_match_means_entrypoints_only() {
        assertTrue(MiddlewareMatch.EVERYTHING.wraps(RequestTarget.of(LIST_ORDERS)));
        assertFalse(MiddlewareMatch.EVERYTHING.wraps(file("admin", "index.html")));
        assertFalse(MiddlewareMatch.EVERYTHING.wraps(unrouted("OPTIONS", "orders")));
        assertFalse(new MiddlewareMatch(prefix("/admin"), List.of()).wraps(file("admin", "index.html")));
    }

    @Test
    public void test_missing_targets_in_exclude_rule_means_every_kind() {
        final var match = new MiddlewareMatch(
                targets(null, MiddlewareTarget.ENTRYPOINT, MiddlewareTarget.FILE, MiddlewareTarget.UNROUTED),
                List.of(prefix("/public")));

        assertFalse(match.wraps(file("public", "app.js")));
        assertFalse(match.wraps(unrouted("GET", "public", "missing")));
        assertTrue(match.wraps(file("admin", "index.html")));
        assertTrue(match.wraps(RequestTarget.of(LIST_ORDERS)));
    }

    @Test
    public void test_exclude_rule_with_only_targets_excludes_that_kind() {
        final var match = new MiddlewareMatch(
                targets(null, MiddlewareTarget.ENTRYPOINT, MiddlewareTarget.FILE, MiddlewareTarget.UNROUTED),
                List.of(targets(null, MiddlewareTarget.FILE)));

        assertFalse(match.wraps(file("admin", "index.html")));
        assertTrue(match.wraps(unrouted("GET", "missing")));
        assertTrue(match.wraps(GET_ORDER));
    }

    @Test
    public void test_entrypoint_names_never_hold_for_file_or_unrouted() {
        final var named = new MiddlewareCriteria(List.of(), null, List.of("site"),
                Set.of(MiddlewareTarget.ENTRYPOINT, MiddlewareTarget.FILE));
        final var match = new MiddlewareMatch(named, List.of());

        assertFalse(match.wraps(file("index.html")));
        assertTrue(match.wraps(RequestTarget.of(entrypoint("site", "GET", "/site"))));
        final var exclusion = new MiddlewareMatch(targets(null, MiddlewareTarget.FILE), List.of(names("site")));
        assertTrue(exclusion.wraps(file("index.html")));
    }

    @Test
    public void test_path_prefix_on_request_segments() {
        final var match = new MiddlewareMatch(targets("/admin", MiddlewareTarget.FILE, MiddlewareTarget.UNROUTED),
                List.of());

        assertTrue(match.wraps(file("admin", "index.html")));
        assertTrue(match.wraps(file("admin")));
        assertFalse(match.wraps(file("admin/index.html")));
        assertFalse(match.wraps(file("Admin", "index.html")));
        assertFalse(match.wraps(file("public", "admin")));
        assertTrue(match.wraps(unrouted("DELETE", "admin", "x")));
    }

    @Test
    public void test_methods_hold_against_the_request_method() {
        final var match = new MiddlewareMatch(new MiddlewareCriteria(List.of("OPTIONS"), null, List.of(),
                Set.of(MiddlewareTarget.ENTRYPOINT, MiddlewareTarget.UNROUTED)), List.of());

        assertTrue(match.wraps(unrouted("OPTIONS", "orders", "o1")));
        assertFalse(match.wraps(unrouted("GET", "orders", "o1")));
        assertFalse(match.wraps(LIST_ORDERS));
    }

    @Test
    public void test_wraps_entrypoint_definition_unchanged() {
        final var match = new MiddlewareMatch(new MiddlewareCriteria(List.of("GET"), "/orders", List.of()),
                List.of(names("listOrders")));

        for (final var entrypoint : List.of(LIST_ORDERS, GET_ORDER, CREATE_ORDER, ARCHIVE, TENANT, ROOT)) {
            assertEquals(match.wraps(entrypoint), match.wraps(RequestTarget.of(entrypoint)), entrypoint.getName());
        }
        assertTrue(match.wraps(GET_ORDER));
        assertFalse(match.wraps(LIST_ORDERS));
    }
}
