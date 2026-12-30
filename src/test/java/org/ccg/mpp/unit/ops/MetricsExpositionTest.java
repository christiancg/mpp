package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.config.ServerVersion;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.MetricsExposition;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.ProjectStatsHelper;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.GetProjectStatsResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class MetricsExpositionTest {
    private static final List<String> FAMILIES = List.of("build_info", "uptime_seconds", "requests_total",
            "request_duration_seconds", "connections", "connections_refused_total", "in_flight_requests",
            "live_streams", "unsent_response_bytes", "unsent_response_limit_bytes", "cache_bytes", "cache_limit_bytes",
            "heap_used_bytes", "heap_max_bytes", "gc_collections_total", "gc_seconds_total", "background_queued",
            "trigger_runs_total", "trigger_runs_queued", "schedule_runs_total", "schedule_runs_queued",
            "scripts_running", "scripts_refused_total", "in_doubt_transactions", "script_debug_sessions",
            "script_debug_paused_runs", "script_debug_pauses_total", "fsync_total", "fsync_failures_total",
            "fsync_duration_seconds", "projects", "collections", "documents", "document_bytes", "service_instances",
            "service_reserved_memory_bytes", "service_instructions_total", "service_throttled_turns_total",
            "quota_refused_total");
    private static final String ADMIN = "metrics_exposition_admin";
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.createAdmin(ADMIN);
        for (final var id : List.of("a", "b", "c")) {
            save(id);
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void save(String id) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString(id));
        object.addProperty("payload", "metrics " + id);
        request.setDocument(object);
        request.set_id(id);
        assertEquals(OperationStatus.OK, processor.processMessage(request).getStatus());
    }

    private static double gauge(String text, String name) {
        final var matcher = Pattern.compile("(?m)^mpp_" + name + " (\\S+)$").matcher(text);
        assertTrue(matcher.find(), name + " missing from\n" + text);
        return Double.parseDouble(matcher.group(1));
    }

    @Test
    public void test_every_family_is_announced_exactly_once() {
        final var text = MetricsExposition.render();

        for (final var family : FAMILIES) {
            final var help = "# HELP mpp_" + family + " ";
            final var type = "# TYPE mpp_" + family + " ";
            assertEquals(1, text.split(Pattern.quote(help), -1).length - 1, family);
            assertEquals(1, text.split(Pattern.quote(type), -1).length - 1, family);
        }
        assertEquals(FAMILIES.size(), text.lines().filter(line -> line.startsWith("# TYPE ")).count());
    }

    @Test
    public void test_every_sample_belongs_to_the_family_announced_before_it() {
        String family = null;
        for (final var line : MetricsExposition.render().lines().toList()) {
            if (line.startsWith("# TYPE ")) {
                family = line.split(" ")[2];
            } else if (!line.startsWith("#")) {
                final var name = line.split("[{ ]")[0];
                assertTrue(family != null && (name.equals(family) || name.startsWith(family + "_")), line);
            }
        }
    }

    @Test
    public void test_build_info_names_the_release_and_both_format_versions() {
        final var text = MetricsExposition.render();

        assertTrue(text.contains("mpp_build_info{version=\"" + ServerVersion.current() + "\",protocol_version=\""
                + Globals.PROTOCOL_VERSION + "\",storage_format_version=\"" + Globals.STORAGE_FORMAT_VERSION
                + "\"} 1\n"), text);
    }

    @Test
    public void test_the_stored_totals_match_get_project_stats() {
        final var totals = assertInstanceOf(GetProjectStatsResponse.class,
                ProjectStatsHelper.processGetProjectStats(ADMIN)).getStats().get("totals").asJsonObject();

        final var text = MetricsExposition.render();

        assertEquals(totals.get("projectCount").asJsonNumber().getValue().doubleValue(), gauge(text, "projects"));
        assertEquals(totals.get("collectionCount").asJsonNumber().getValue().doubleValue(), gauge(text, "collections"));
        assertEquals(totals.get("documentCount").asJsonNumber().getValue().doubleValue(), gauge(text, "documents"));
        assertEquals(totals.get("sizeBytes").asJsonNumber().getValue().doubleValue(), gauge(text, "document_bytes"));
        assertTrue(gauge(text, "documents") >= 3, text);
    }

    @Test
    public void test_no_series_is_labelled_per_collection() {
        final var text = MetricsExposition.render();

        assertFalse(text.contains(TestGlobals.COLL), text);
        assertFalse(text.contains("collection="), text);
    }

    @Test
    public void test_renders_while_another_thread_holds_the_collection_write_lock() throws Exception {
        final var locking = IocContainer.get(ResourceLocking.class);
        final var collection = Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL);
        final var locked = new CountDownLatch(1);
        final var release = new CountDownLatch(1);
        final var holder = Thread.ofPlatform().start(() -> {
            try {
                locking.acquireWriteLocksNotHeld(List.of(collection), 5000);
                locked.countDown();
                release.await();
                locking.releaseWriteLocksHeldByCurrentThread(List.of(collection));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            assertTrue(locked.await(5, TimeUnit.SECONDS));

            final var rendered = CompletableFuture.supplyAsync(MetricsExposition::render).get(5, TimeUnit.SECONDS);

            assertTrue(rendered.contains("mpp_documents "));
        } finally {
            release.countDown();
            holder.join();
        }
    }
}
