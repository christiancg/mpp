package io.github.christiancg.mpp.client.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

public class StaticMountDefinitionTest {
    @Test
    public void test_a_bare_definition_leaves_every_option_to_the_server() {
        final var mount = StaticMountDefinition.builder("site", "/", "/public").build();
        assertEquals("site", mount.name());
        assertEquals("/", mount.pathPrefix());
        assertEquals("/public", mount.directory());
        assertTrue(mount.indexFile().isEmpty());
        assertTrue(mount.fallbackFile().isEmpty());
        assertTrue(mount.cacheControl().isEmpty());
        assertTrue(mount.serveHidden().isEmpty());
        assertTrue(mount.description().isEmpty());
        assertTrue(mount.enabled().isEmpty());
        assertTrue(mount.ifVersion().isEmpty());
    }

    @Test
    public void test_a_definition_exposes_what_was_set() {
        final var mount = StaticMountDefinition.builder("docs", "/docs", "/site").indexFile("home.html")
                .fallbackFile("404.html").cacheControl("max-age=60").serveHidden(true).description("d").enabled(false)
                .ifVersion(7).build();
        assertEquals("home.html", mount.indexFile().orElseThrow());
        assertEquals("404.html", mount.fallbackFile().orElseThrow());
        assertEquals("max-age=60", mount.cacheControl().orElseThrow());
        assertEquals(true, mount.serveHidden().orElseThrow());
        assertEquals("d", mount.description().orElseThrow());
        assertEquals(false, mount.enabled().orElseThrow());
        assertEquals(OptionalLong.of(7), mount.ifVersion());
        assertEquals("",
                StaticMountDefinition.builder("d", "/d", "/d").noIndexFile().build().indexFile().orElseThrow());
    }
}
