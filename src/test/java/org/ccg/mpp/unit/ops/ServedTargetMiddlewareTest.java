package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.ccg.mpp.data.MiddlewarePhase;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ScriptAdmission;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.ScriptRunRecord;
import org.ccg.mpp.ops.middleware.MiddlewareChains;
import org.ccg.mpp.ops.req.MiddlewareMatchSpec;
import org.ccg.mpp.ops.req.SaveMiddlewareRequest;
import org.ccg.mpp.ops.site.MountTable;
import org.ccg.mpp.test.MiddlewareSpecs;
import org.ccg.mpp.test.ProjectFilesFixture;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ServedTargetMiddlewareTest extends MiddlewareHttpFixture {
    private static final String SITE = BASE + "/site";
    private static final String APP_JS = "console.log(1)";

    @BeforeEach
    void startSite() throws Exception {
        ProjectFilesFixture.start();
        StaticSiteFixture.clearDefinitions();
        StaticSiteFixture.write("/public/app.js", APP_JS);
        StaticSiteFixture.write("/public/admin/index.html", "<h1>admin</h1>");
        StaticSiteFixture.mount("site", "/site", "/public", ADMIN, _ -> {
        });
    }

    @AfterEach
    void stopSite() {
        ProjectFilesFixture.stop();
    }

    @AfterAll
    static void forgetMounts() {
        IocContainer.get(MountTable.class).forgetProject(TestGlobals.PROJECT);
    }

    private static MiddlewareMatchSpec targeting(List<String> methods, String pathPrefix, String... targets) {
        final var match = MiddlewareSpecs.match(methods, pathPrefix, null, null);
        match.setTargets(List.of(targets));
        return match;
    }

    private static SaveMiddlewareRequest targeted(String name, MiddlewarePhase phase, MiddlewareMatchSpec match,
            String script) {
        final var request = middlewareRequest(name, phase, 0, script);
        request.setMatch(match);
        return request;
    }

    private static void targeted(String name, MiddlewarePhase phase, String script, String... targets) {
        middleware(targeted(name, phase, targeting(null, null, targets), script), ADMIN);
    }

    private static String streamed(HttpResponse response) throws Exception {
        return new String(StaticSiteFixture.bodyOf(response), StandardCharsets.UTF_8);
    }

    private static void restoreAdmission(ScriptAdmission admission) {
        admission.reconfigure(configuration.getMaxConcurrentScripts(), configuration.getScriptQueueWaitMs(),
                configuration.getMaxConcurrentScriptsPerUser(), configuration.getMaxConcurrentScriptsPerProject());
    }

    @Test
    public void test_file_without_selecting_middleware_takes_no_slot_and_same_bytes() throws Exception {
        targeted("notFound", MiddlewarePhase.EGRESS, "next();", "UNROUTED");
        final var admission = IocContainer.get(ScriptAdmission.class);
        admission.reconfigure(0, 0L, 1, 0);
        try {
            final var held = assertInstanceOf(ScriptAdmission.Permit.class,
                    admission.acquire(ADMIN, TestGlobals.PROJECT, false));
            try (held) {
                final var response = call("GET " + SITE + "/app.js");
                assertEquals(200, response.status());
                assertEquals(APP_JS, streamed(response));
            }
        } finally {
            restoreAdmission(admission);
        }
    }

    @Test
    public void test_default_match_does_not_wrap_files_or_unrouted() throws Exception {
        middleware("everything", MiddlewarePhase.INGRESS, 0, "reject(418, \"teapot\");");

        assertEquals(200, call("GET " + SITE + "/app.js").status());
        assertEquals(404, call("GET " + BASE + "/missing").status());
    }

    @Test
    public void test_file_ingress_reject_never_reads_the_file() throws Exception {
        middleware(targeted("guard", MiddlewarePhase.INGRESS, targeting(null, "/site/admin", "FILE"),
                "if (args.headers.cookie === \"sid=ok\") { next(); } else { reject(401, {error: \"login\"}); }"),
                ADMIN);
        final var refused = call("GET " + SITE + "/admin/index.html");

        assertEquals(401, refused.status());
        assertNull(refused.stream());
        assertEquals("login", text(json(refused), "error"));
        final var allowed = call("GET " + SITE + "/admin/index.html", "Cookie: sid=ok\r\n", "");
        assertEquals("<h1>admin</h1>", streamed(allowed));
        assertEquals(APP_JS, streamed(call("GET " + SITE + "/app.js")));
    }

    @Test
    public void test_file_egress_header_keeps_the_stream() throws Exception {
        targeted("stamp", MiddlewarePhase.EGRESS, "next({headers: {\"x-served\": args.response.status + \"\"}});",
                "FILE");
        final var response = call("GET " + SITE + "/app.js");

        assertEquals("200", response.header("x-served"));
        assertNotNull(response.stream());
        assertNotNull(response.header("ETag"));
        assertEquals(APP_JS, streamed(response));
    }

    @Test
    public void test_file_egress_body_replaces_the_file() throws Exception {
        targeted("replace", MiddlewarePhase.EGRESS, "next({body: \"replaced\"});", "FILE");
        final var response = call("GET " + SITE + "/app.js");

        assertNull(response.stream());
        assertNull(response.header("ETag"));
        assertEquals("replaced", body(response));
        assertEquals("text/plain; charset=utf-8", response.header("Content-Type"));
    }

    @Test
    public void test_head_on_file_is_matched_as_get() throws Exception {
        middleware(targeted("getOnly", MiddlewarePhase.INGRESS, targeting(List.of("GET"), null, "FILE"),
                "reject(401, null, {\"x-method\": args.method});"), ADMIN);
        final var response = call("HEAD " + SITE + "/app.js");

        assertEquals(401, response.status());
        assertEquals("HEAD", response.header("x-method"));
    }

    @Test
    public void test_304_and_206_pass_through_egress() throws Exception {
        targeted("stamp", MiddlewarePhase.EGRESS, "next({headers: {\"x-seen\": \"yes\"}});", "FILE");
        final var etag = call("GET " + SITE + "/app.js").header("ETag");
        final var notModified = call("GET " + SITE + "/app.js", "If-None-Match: " + etag + "\r\n", "");
        final var partial = call("GET " + SITE + "/app.js", "Range: bytes=0-6\r\n", "");

        assertEquals(304, notModified.status());
        assertEquals("yes", notModified.header("x-seen"));
        assertEquals(206, partial.status());
        assertEquals("bytes 0-6/14", partial.header("Content-Range"));
        assertEquals("console", streamed(partial));
    }

    @Test
    public void test_unrouted_404_replaced_by_egress() throws Exception {
        targeted("notFound", MiddlewarePhase.EGRESS,
                "next({body: \"<h1>nothing at \" + args.path + \"</h1>\", headers: {\"content-type\": \"text/html\"}});",
                "UNROUTED");
        final var response = call("GET " + BASE + "/missing");

        assertEquals(404, response.status());
        assertEquals("<h1>nothing at /missing</h1>", body(response));
        assertEquals("text/html", response.header("Content-Type"));
    }

    @Test
    public void test_unrouted_options_preflight_answered_by_ingress() throws Exception {
        expose("getOrder", "GET", "/orders/{id}", "return 1;");
        middleware(targeted("cors", MiddlewarePhase.INGRESS,
                targeting(List.of("OPTIONS"), null, "ENTRYPOINT", "UNROUTED"),
                "reject(204, null, {\"access-control-allow-origin\": \"*\", \"access-control-allow-methods\": \"GET\"});"),
                ADMIN);
        final var preflight = call("OPTIONS " + BASE + "/orders/o1");

        assertEquals(204, preflight.status());
        assertEquals("*", preflight.header("access-control-allow-origin"));
        assertEquals(200, call("GET " + BASE + "/orders/o1").status());
    }

    @Test
    public void test_unrouted_405_keeps_allow_when_no_one_rejects() throws Exception {
        expose("getOrder", "GET", "/orders/{id}", "return 1;");
        targeted("pass", MiddlewarePhase.INGRESS, "next();", "UNROUTED");
        final var response = call("POST " + BASE + "/orders/o1");

        assertEquals(405, response.status());
        assertEquals("GET", response.header("Allow"));
    }

    @Test
    public void test_unreadable_middlewares_answer_500_for_files() throws Exception {
        fs.metadataFiles().writeMiddleware(TestGlobals.PROJECT, "broken", "{not json");
        cache.removeMiddleware(TestGlobals.PROJECT, "broken");
        IocContainer.get(MiddlewareChains.class).forgetProject(TestGlobals.PROJECT);
        IocContainer.get(MiddlewareChains.class).reload(TestGlobals.PROJECT);
        try {
            assertEquals(500, call("GET " + SITE + "/app.js").status());
            assertEquals(500, call("GET " + BASE + "/missing").status());
        } finally {
            fs.metadataFiles().deleteMiddleware(TestGlobals.PROJECT, "broken");
        }
    }

    @Test
    public void test_scripts_disabled_answers_503_when_a_file_middleware_matches() throws Exception {
        middleware(targeted("guard", MiddlewarePhase.INGRESS, targeting(null, "/site/admin", "FILE"), "next();"),
                ADMIN);
        TestUtils.setPrivateField(configuration, "scriptsEnabled", false);

        assertEquals(503, call("GET " + SITE + "/admin/index.html").status());
        assertEquals(200, call("GET " + SITE + "/app.js").status());
    }

    @Test
    public void test_slot_counted_against_mount_definer_and_first_middleware_definer() throws Exception {
        targeted("fileLog", MiddlewarePhase.EGRESS, "next();", "FILE");
        middleware(targeted("unroutedLog", MiddlewarePhase.EGRESS, targeting(null, null, "UNROUTED"), "next();"),
                RUN_ONLY);
        final var admission = IocContainer.get(ScriptAdmission.class);
        admission.reconfigure(0, 0L, 1, 0);
        try {
            final var admin = assertInstanceOf(ScriptAdmission.Permit.class,
                    admission.acquire(ADMIN, TestGlobals.PROJECT, false));
            try (admin) {
                assertEquals(503, call("GET " + SITE + "/app.js").status());
                assertEquals(404, call("GET " + BASE + "/missing").status());
            }
            final var runner = assertInstanceOf(ScriptAdmission.Permit.class,
                    admission.acquire(RUN_ONLY, TestGlobals.PROJECT, false));
            try (runner) {
                assertEquals(503, call("GET " + BASE + "/missing").status());
                assertEquals(200, call("GET " + SITE + "/app.js").status());
            }
        } finally {
            restoreAdmission(admission);
        }
    }

    @Test
    public void test_args_target_kind_and_name_per_kind() throws Exception {
        expose("getOrder", "GET", "/orders/{id}", "return 1;");
        targeted("echo", MiddlewarePhase.EGRESS,
                "reject(200, {kind: args.target.kind, name: args.target.name, entrypointName: args.entrypointName});",
                "ENTRYPOINT", "FILE", "UNROUTED");

        final var entrypoint = json(call("GET " + BASE + "/orders/o1"));
        assertEquals("ENTRYPOINT", text(entrypoint, "kind"));
        assertEquals("getOrder", text(entrypoint, "name"));
        assertEquals("getOrder", text(entrypoint, "entrypointName"));
        final var file = json(call("GET " + SITE + "/app.js"));
        assertEquals("FILE", text(file, "kind"));
        assertEquals("site", text(file, "name"));
        assertTrue(file.get("entrypointName").isJsonNull());
        final var unrouted = json(call("GET " + BASE + "/missing"));
        assertEquals("UNROUTED", text(unrouted, "kind"));
        assertTrue(unrouted.get("name").isJsonNull());
    }

    @Test
    public void test_ingress_next_headers_do_not_reach_the_file_server() throws Exception {
        final var etag = call("GET " + SITE + "/app.js").header("ETag");
        targeted("conditional", MiddlewarePhase.INGRESS,
                "next({headers: {\"if-none-match\": " + "'" + etag + "'" + "}});", "FILE");
        final var response = call("GET " + SITE + "/app.js");

        assertEquals(200, response.status());
        assertEquals(APP_JS, streamed(response));
    }

    @Test
    public void test_unknown_project_runs_no_middleware() throws Exception {
        targeted("everything", MiddlewarePhase.INGRESS, "reject(418);", "ENTRYPOINT", "FILE", "UNROUTED");

        assertEquals(404, call("GET /noSuchProject/site/app.js").status());
        assertEquals(418, call("GET " + BASE + "/missing").status());
    }

    @Test
    public void test_failed_file_middleware_answers_500_with_run_id() throws Exception {
        targeted("boom", MiddlewarePhase.INGRESS, "throw new Error('secret');", "FILE");
        final var recorded = recording(() -> call("GET " + SITE + "/app.js"));

        assertEquals(500, recorded.response().status());
        final var runId = text(json(recorded.response()), "runId");
        assertFalse(body(recorded.response()).contains("secret"));
        final var run = recorded.runs().stream().filter(candidate -> candidate.kind() == ScriptRunKind.MIDDLEWARE)
                .findFirst().orElseThrow();
        assertEquals(runId, run.runId());
        assertEquals(ScriptRunRecord.OUTCOME_ERROR, run.outcome());
    }
}
