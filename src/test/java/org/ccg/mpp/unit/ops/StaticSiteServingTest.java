package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.unit.ops.StaticSiteFixture.ADMIN;
import static org.ccg.mpp.unit.ops.StaticSiteFixture.PROJECT;
import static org.ccg.mpp.unit.ops.StaticSiteFixture.READER;
import static org.ccg.mpp.unit.ops.StaticSiteFixture.call;
import static org.ccg.mpp.unit.ops.StaticSiteFixture.mount;
import static org.ccg.mpp.unit.ops.StaticSiteFixture.write;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.fs.ManifestLockHolder;
import org.ccg.mpp.fs.ProjectFileStore;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.site.MountTable;
import org.ccg.mpp.test.ProjectFilesFixture;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class StaticSiteServingTest {
    private static final String BASE = "/" + PROJECT;
    private static final Configuration configuration = Configuration.getInstance();

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        StaticSiteFixture.createUsers();
    }

    @AfterAll
    static void tearDown() throws Exception {
        IocContainer.get(MountTable.class).forgetProject(PROJECT);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void start() throws Exception {
        ProjectFilesFixture.start();
        StaticSiteFixture.clearDefinitions();
        write("/public/index.html", "<h1>home</h1>");
        write("/public/app.js", "console.log(1)");
        write("/public/docs/index.html", "docs");
        write("/public/.secret", "hidden");
        mount("site", "/", "/public");
    }

    @AfterEach
    void stop() {
        configuration.override(ConfigKey.HTTP_HOST_PROJECTS, "");
        ProjectFilesFixture.stop();
    }

    @Test
    public void test_the_root_serves_the_index_with_the_site_headers() throws Exception {
        final var reply = call("GET " + BASE + "/");
        assertEquals(200, reply.status());
        assertEquals("<h1>home</h1>", reply.text());
        assertEquals("text/html; charset=utf-8", reply.header("Content-Type"));
        assertEquals("no-cache", reply.header("Cache-Control"));
        assertEquals("bytes", reply.header("Accept-Ranges"));
        assertEquals("nosniff", reply.header("X-Content-Type-Options"));
        assertEquals("Accept-Encoding", reply.header("Vary"));
        assertEquals(13, reply.response().contentLength());
        assertFalse(reply.header("ETag").isEmpty());
        assertFalse(reply.header("Last-Modified").isEmpty());
    }

    @Test
    public void test_a_file_and_head() throws Exception {
        assertEquals("console.log(1)", call("GET " + BASE + "/app.js").text());
        final var head = call("HEAD " + BASE + "/app.js");
        assertEquals(200, head.status());
        assertEquals(14, head.response().contentLength());
        assertEquals("text/javascript; charset=utf-8", head.header("Content-Type"));
    }

    @Test
    public void test_a_folder_redirects_to_its_slash_and_serves_its_index() throws Exception {
        final var redirect = call("GET " + BASE + "/docs?q=1");
        assertEquals(308, redirect.status());
        assertEquals(BASE + "/docs/?q=1", redirect.header("Location"));
        assertEquals("docs", call("GET " + BASE + "/docs/").text());
        assertEquals(308, call("GET " + BASE).status());
    }

    @Test
    public void test_missing_files_hidden_files_and_escapes_are_404() throws Exception {
        assertEquals(404, call("GET " + BASE + "/nope.css").status());
        assertEquals(404, call("GET " + BASE + "/.secret").status());
        assertEquals(404, call("GET " + BASE + "/%2E%2E/public/app.js").status());
        assertEquals(404, call("GET " + BASE + "/docs%2Findex.html").status());
        assertEquals(404, call("GET " + BASE + "/bad*name").status());
    }

    @Test
    public void test_serve_hidden_fallback_and_a_disabled_index() throws Exception {
        mount("site", "/", "/public", ADMIN, request -> {
            request.setServeHidden(true);
            request.setFallbackFile("index.html");
            request.setIndexFile("");
        });
        assertEquals("hidden", call("GET " + BASE + "/.secret").text());
        final var deepLink = call("GET " + BASE + "/orders/42");
        assertEquals(200, deepLink.status());
        assertEquals("<h1>home</h1>", deepLink.text());
        assertEquals(404, call("GET " + BASE + "/docs/").status());
    }

    @Test
    public void test_conditional_requests_answer_304() throws Exception {
        final var first = call("GET " + BASE + "/app.js");
        final var etag = first.header("ETag");
        final var notModified = call("GET " + BASE + "/app.js", Map.of("If-None-Match", etag));
        assertEquals(304, notModified.status());
        assertEquals(etag, notModified.header("ETag"));
        assertEquals(0, notModified.body().length);
        assertEquals(304,
                call("GET " + BASE + "/app.js", Map.of("If-Modified-Since", first.header("Last-Modified"))).status());
        write("/public/app.js", "console.log(2)");
        assertEquals(200, call("GET " + BASE + "/app.js", Map.of("If-None-Match", etag)).status());
    }

    @Test
    public void test_ranges_answer_206_and_416() throws Exception {
        final var partial = call("GET " + BASE + "/app.js", Map.of("Range", "bytes=0-6"));
        assertEquals(206, partial.status());
        assertEquals("console", partial.text());
        assertEquals("bytes 0-6/14", partial.header("Content-Range"));
        final var refused = call("GET " + BASE + "/app.js", Map.of("Range", "bytes=99-"));
        assertEquals(416, refused.status());
        assertEquals("bytes */14", refused.header("Content-Range"));
        write("/public/empty.txt", "");
        final var empty = call("GET " + BASE + "/empty.txt");
        assertEquals(200, empty.status());
        assertEquals(0, empty.body().length);
    }

    @Test
    public void test_precompressed_siblings_are_negotiated() throws Exception {
        write("/public/app.js.br", new byte[]{1, 2, 3});
        write("/public/app.js.gz", new byte[]{4, 5});
        final var brotli = call("GET " + BASE + "/app.js", Map.of("Accept-Encoding", "gzip, br"));
        assertEquals("br", brotli.header("Content-Encoding"));
        assertEquals("text/javascript; charset=utf-8", brotli.header("Content-Type"));
        assertArrayEquals(new byte[]{1, 2, 3}, brotli.body());
        final var gzip = call("GET " + BASE + "/app.js", Map.of("Accept-Encoding", "br;q=0, gzip;q=0.5"));
        assertEquals("gzip", gzip.header("Content-Encoding"));
        assertArrayEquals(new byte[]{4, 5}, gzip.body());
        final var plain = call("GET " + BASE + "/app.js", Map.of("Accept-Encoding", "identity"));
        assertNull(plain.header("Content-Encoding"));
        assertEquals("console.log(1)", plain.text());
    }

    @Test
    public void test_entrypoints_win_and_other_methods_keep_their_answer() throws Exception {
        StaticSiteFixture.expose("api", "GET", "/app.js", "return 'from the entrypoint';");
        StaticSiteFixture.expose("orders", "POST", "/orders", "return 'posted';");
        assertEquals("from the entrypoint", call("GET " + BASE + "/app.js").text());
        final var head = call("HEAD " + BASE + "/app.js");
        assertEquals(405, head.status());
        assertEquals("GET", head.header("Allow"));
        assertEquals(200, call("HEAD " + BASE + "/index.html").status());
        assertEquals(404, call("GET " + BASE + "/orders").status());
        final var put = call("PUT " + BASE + "/orders");
        assertEquals(405, put.status());
        assertEquals("POST", put.header("Allow"));
        assertEquals(404, call("DELETE " + BASE + "/index.html").status());
    }

    @Test
    public void test_the_longest_prefix_wins() throws Exception {
        write("/manual/index.html", "manual");
        mount("manual", "/docs", "/manual");
        assertEquals("manual", call("GET " + BASE + "/docs/").text());
        assertEquals("console.log(1)", call("GET " + BASE + "/app.js").text());
    }

    @Test
    public void test_a_mapped_host_serves_the_project_at_its_root() throws Exception {
        configuration.override(ConfigKey.HTTP_HOST_PROJECTS, "shop.test=" + PROJECT);
        assertEquals("<h1>home</h1>", call("GET /", Map.of("Host", "Shop.Test:8990")).text());
        assertEquals("console.log(1)", call("GET /app.js", Map.of("Host", "shop.test")).text());
        assertEquals("console.log(1)", call("GET " + BASE + "/app.js", Map.of("Host", "other.test")).text());
        configuration.override(ConfigKey.HTTP_HOST_PROJECTS, "ghost.test=no_such_project");
        assertEquals(404, call("GET /", Map.of("Host", "ghost.test")).status());
    }

    @Test
    public void test_unknown_projects_and_the_bare_root_are_404() throws Exception {
        assertEquals(404, call("GET /no_such_project/").status());
        assertEquals(404, call("GET /").status());
        assertEquals(400, call("GET " + BASE + "/%zz").status());
    }

    @Test
    public void test_a_definer_who_loses_read_disables_the_mount() throws Exception {
        write("/reader/page.txt", "reader");
        mount("readers", "/reader", "/reader", READER, _ -> {
        });
        assertEquals("reader", call("GET " + BASE + "/reader/page.txt").text());
        StaticSiteFixture.grantReader(null);
        try {
            assertEquals(404, call("GET " + BASE + "/reader/page.txt").status());
            assertFalse(IocContainer.get(Cache.class).getStaticMount(PROJECT, "readers").isEnabled());
        } finally {
            StaticSiteFixture.grantReader(PermissionLevel.READ);
        }
    }

    @Test
    public void test_a_project_held_exclusively_answers_503_with_retry_after() throws Exception {
        final var locks = IocContainer.get(ResourceLocking.class);
        final var timeout = configuration.getTransactionLockTimeoutMs();
        final var held = new CountDownLatch(1);
        final var release = new CountDownLatch(1);
        final var holder = Thread.ofVirtual().start(() -> {
            try {
                if (locks.tryLockProjectExclusive(PROJECT, 5000)) {
                    held.countDown();
                    release.await();
                    locks.releaseProjectExclusive(PROJECT);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        TestUtils.setPrivateField(configuration, "transactionLockTimeoutMs", 50L);
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS));
            final var busy = call("GET " + BASE + "/index.html");
            assertEquals(503, busy.status());
            assertEquals(String.valueOf(Globals.HTTP_RETRY_AFTER_SECONDS), busy.header("Retry-After"));
        } finally {
            TestUtils.setPrivateField(configuration, "transactionLockTimeoutMs", timeout);
            release.countDown();
            holder.join();
        }
        assertEquals("<h1>home</h1>", call("GET " + BASE + "/index.html").text());
    }

    @Test
    public void test_files_a_writer_holds_past_the_read_timeout_answer_503() throws Exception {
        final var timeout = configuration.longValue(ConfigKey.HTTP_READ_TIMEOUT_MS);
        configuration.override(ConfigKey.HTTP_READ_TIMEOUT_MS, "50");
        try (var _ = ManifestLockHolder.hold(IocContainer.get(ProjectFileStore.class), PROJECT)) {
            final var busy = call("GET " + BASE + "/index.html");
            assertEquals(503, busy.status());
            assertEquals(String.valueOf(Globals.HTTP_RETRY_AFTER_SECONDS), busy.header("Retry-After"));
        } finally {
            configuration.override(ConfigKey.HTTP_READ_TIMEOUT_MS, String.valueOf(timeout));
        }
        assertEquals("<h1>home</h1>", call("GET " + BASE + "/index.html").text());
    }
}
