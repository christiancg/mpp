package org.ccg.mpp.unit.client.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.ccg.mpp.client.mcp.DocSections;
import org.junit.jupiter.api.Test;

public class DocSectionsTest {
    private static final String DOCUMENT = String.join("\n", "# Title", "intro", "## First", "first text",
            "### Sub `A` (admin only)", "sub text", "## Second", "```", "## not a heading", "```", "second text",
            "#### Deep", "deep text", "## First", "again");

    private static DocSections sections() {
        return DocSections.of(Map.of("doc", DOCUMENT));
    }

    private static String text(String uri) {
        return sections().read(uri).orElseThrow().text();
    }

    @Test
    public void test_headings_become_slugged_uris() {
        final var uris = sections().sections().stream().map(DocSections.Section::uri).toList();
        assertEquals(List.of("mpp://doc/first", "mpp://doc/sub-a-admin-only", "mpp://doc/second", "mpp://doc/first-1"),
                uris);
        assertEquals("Sub `A` (admin only)", sections().read("mpp://doc/sub-a-admin-only").orElseThrow().name());
    }

    @Test
    public void test_section_runs_to_next_heading_of_same_or_higher_level() {
        assertEquals("## First\nfirst text\n### Sub `A` (admin only)\nsub text", text("mpp://doc/first"));
        assertEquals("### Sub `A` (admin only)\nsub text", text("mpp://doc/sub-a-admin-only"));
        assertTrue(text("mpp://doc/second").contains("## not a heading"));
        assertTrue(text("mpp://doc/second").contains("deep text"));
        assertEquals("## First\nagain", text("mpp://doc/first-1"));
    }

    @Test
    public void test_unknown_uri_is_absent() {
        assertFalse(sections().read("mpp://doc/title").isPresent());
        assertFalse(sections().read("mpp://doc/deep").isPresent());
        assertFalse(sections().read("mpp://other/first").isPresent());
    }

    @Test
    public void test_slug_matches_github() {
        assertEquals("cancel_script_run-admin-only", DocSections.slug("`CANCEL_SCRIPT_RUN` (admin only)"));
        assertEquals("users--permissions", DocSections.slug("Users & Permissions"));
        assertEquals("save-insert-or-update", DocSections.slug("`SAVE` (insert or update)"));
    }

    @Test
    public void test_bundled_documents_are_all_served() {
        final var loaded = DocSections.load();
        for (final var uri : List.of("mpp://protocol/save_entrypoint", "mpp://protocol/permission-model",
                "mpp://simplejs/the-db-module", "mpp://files/static-sites")) {
            assertTrue(loaded.read(uri).isPresent(), uri);
        }
        for (final var document : DocSections.DOCUMENTS) {
            assertTrue(loaded.sections().stream().anyMatch(s -> s.uri().startsWith("mpp://" + document + "/")));
        }
    }
}
