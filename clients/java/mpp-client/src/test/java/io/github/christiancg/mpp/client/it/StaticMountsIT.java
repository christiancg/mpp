package io.github.christiancg.mpp.client.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.Project;
import io.github.christiancg.mpp.client.error.ConflictException;
import io.github.christiancg.mpp.client.files.StaticMountDefinition;
import io.github.christiancg.mpp.client.files.StaticMountInfo;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class StaticMountsIT extends ServerIT {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private final int httpPort = freePort();
    private Project project;

    @Override
    protected Map<String, String> config() {
        return Map.of("httpPort", String.valueOf(httpPort));
    }

    @BeforeAll
    public void createProject() {
        project = client.project("mounts_it");
        project.create();
    }

    @Test
    public void test_a_mount_is_saved_listed_refused_on_a_taken_prefix_and_deleted() {
        final var saved = project.staticMounts().save(StaticMountDefinition.builder("site", "/site", "/public")
                .fallbackFile("index.html").cacheControl("max-age=60").description("The storefront").build());
        assertEquals(1, saved.version());
        final var listed = project.staticMounts().list();
        assertEquals(List.of("site"), listed.stream().map(StaticMountInfo::name).toList());
        final var site = listed.get(0);
        assertEquals("/site", site.pathPrefix());
        assertEquals("/public", site.directory());
        assertEquals("index.html", site.indexFile().orElseThrow());
        assertEquals("index.html", site.fallbackFile().orElseThrow());
        assertEquals("max-age=60", site.cacheControl());
        assertFalse(site.serveHidden());
        assertTrue(site.enabled());
        assertEquals("/mounts_it/site", site.url());
        assertEquals("The storefront", site.description().orElseThrow());
        assertEquals(1, site.version());
        final var taken = assertThrows(ConflictException.class, () -> project.staticMounts()
                .save(StaticMountDefinition.builder("other", "/site/", "/elsewhere").build()));
        assertTrue(taken.hasCode(ErrorCode.STATIC_MOUNT_PREFIX_CONFLICT));
        final var replaced = project.staticMounts()
                .save(StaticMountDefinition.builder("site", "/site", "/public").noIndexFile().ifVersion(1).build());
        assertEquals(2, replaced.version());
        assertTrue(project.staticMounts().list().get(0).indexFile().isEmpty());
        project.staticMounts().delete("site");
        assertTrue(project.staticMounts().list().isEmpty());
    }

    @Test
    public void test_a_saved_mount_serves_the_project_files_over_http() throws Exception {
        project.files().writeText("/www/index.html", "<h1>home</h1>");
        project.files().writeText("/www/app.js", "console.log(1);");
        project.staticMounts().save(StaticMountDefinition.builder("web", "/web", "/www").build());
        final var index = get("/mounts_it/web/");
        assertEquals(200, index.statusCode());
        assertEquals("<h1>home</h1>", index.body());
        final var script = get("/mounts_it/web/app.js");
        assertEquals(200, script.statusCode());
        assertEquals("console.log(1);", script.body());
        assertEquals("no-cache", script.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(404, get("/mounts_it/web/missing.css").statusCode());
        project.staticMounts().delete("web");
        assertEquals(404, get("/mounts_it/web/app.js").statusCode());
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        final var request = HttpRequest.newBuilder(URI.create("http://localhost:" + httpPort + path)).GET().build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
