package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.LiveDecision;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.junit.jupiter.api.Test;

public class LiveModuleTest {
    private static final SimpleJs simpleJs = IocContainer.get(SimpleJs.class);
    private static final String IMPORT = "import { stream } from \"live\";\n";
    private static final String ORDERS = "{collection: \"orders\", pipeline: []}";

    private record Bindings(LiveDecision liveDecision) implements HostBindings {
        @Override
        public JsonObject args() {
            return new JsonObject();
        }

        @Override
        public ProjectAccess project() {
            return null;
        }

        @Override
        public Consumer<String> console() {
            return _ -> {
            };
        }

        @Override
        public ResourceLimits limits() {
            return new ResourceLimits(-1, 30_000L, 200, 8L * 1024 * 1024);
        }
    }

    private static ScriptResult run(LiveDecision decision, String body) {
        return simpleJs.run(IMPORT + body, new Bindings(decision));
    }

    private static void assertRefused(String body, String errorName, String fragment) {
        final var result = run(new LiveDecision(2), body);
        assertTrue(result.isError(), "expected " + errorName);
        assertEquals(errorName, result.getErrorName(), result.getErrorMessage());
        assertTrue(result.getErrorMessage().contains(fragment), result.getErrorMessage());
    }

    @Test
    public void test_a_single_query_becomes_the_message_event() {
        final var decision = new LiveDecision(8);
        final var result = run(decision, "stream({collection: \"orders\", pipeline: [{type: \"COUNT\"}]});\nreturn 5;");

        assertFalse(result.isError(), result.getErrorMessage());
        final var stream = decision.outcome();
        assertEquals(List.of(LiveDecision.DEFAULT_EVENT), List.copyOf(stream.queries().keySet()));
        final var query = stream.queries().get(LiveDecision.DEFAULT_EVENT);
        assertEquals("orders", query.collectionName());
        assertNull(query.projectName());
        assertEquals(1, query.pipeline().size());
        assertNull(stream.whileQuery());
    }

    @Test
    public void test_named_queries_options_and_another_project() {
        final var decision = new LiveDecision(8);
        final var result = run(decision,
                "stream({order: " + ORDERS + ", lines: {collection: \"lines\", pipeline: [],"
                        + " project: \"other\"}}, {headers: {\"x-a\": \"1\", \"set-cookie\": [\"a=1\", \"b=2\"]},"
                        + " while: {collection: \"sessions\", pipeline: []}});");

        assertFalse(result.isError(), result.getErrorMessage());
        final var stream = decision.outcome();
        assertEquals(List.of("order", "lines"), List.copyOf(stream.queries().keySet()));
        assertEquals("other", stream.queries().get("lines").projectName());
        assertEquals("sessions", stream.whileQuery().collectionName());
        assertEquals("1", stream.headers().get("x-a").asJsonString().getValue());
    }

    @Test
    public void test_the_while_query_does_not_count_against_the_limit() {
        final var decision = new LiveDecision(1);
        final var result = run(decision, "stream(" + ORDERS + ", {while: " + ORDERS + "});");

        assertFalse(result.isError(), result.getErrorMessage());
    }

    @Test
    public void test_a_second_call_is_a_type_error() {
        assertRefused("stream(" + ORDERS + ");\nstream(" + ORDERS + ");", "TypeError", "already");
    }

    @Test
    public void test_malformed_queries_are_refused() {
        assertRefused("stream();", "TypeError", "query");
        assertRefused("stream({});", "TypeError", "at least one");
        assertRefused("stream({collection: 5, pipeline: []});", "TypeError", "collection");
        assertRefused("stream({collection: \"o\", pipeline: \"x\"});", "TypeError", "steps");
        assertRefused("stream({collection: \"o\", pipeline: [], sort: 1});", "TypeError", "sort");
        assertRefused("stream({collection: \"o\", pipeline: [], project: 3});", "TypeError", "project");
        assertRefused("stream({a: 1});", "TypeError", "object");
    }

    @Test
    public void test_event_names_are_checked() {
        assertRefused("stream({\"a b\": " + ORDERS + "});", "TypeError", "a b");
        assertRefused("stream({end: " + ORDERS + "});", "TypeError", "end");
        assertRefused("stream({a: " + ORDERS + ", b: " + ORDERS + ", c: " + ORDERS + "});", "RangeError", "2");
    }

    @Test
    public void test_options_are_checked() {
        assertRefused("stream(" + ORDERS + ", {retry: 1});", "TypeError", "retry");
        assertRefused("stream(" + ORDERS + ", {headers: {\"Content-Type\": \"x\"}});", "TypeError", "Content-Type");
        assertRefused("stream(" + ORDERS + ", {headers: {\"x-a\": []}});", "TypeError", "x-a");
        assertRefused("stream(" + ORDERS + ", {while: 4});", "TypeError", "while");
    }

    @Test
    public void test_the_module_exists_only_in_a_live_run() {
        final var result = run(null, "stream(" + ORDERS + ");");

        assertTrue(result.isError());
    }
}
