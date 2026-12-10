package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientMode;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.ClientOptions.CollectionRef;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.config.ConfigKey;
import org.junit.jupiter.api.Test;

public class ClientOptionsTest {
    private static ClientOptions parse(String... args) {
        return ClientOptions.parse(args, Map.of());
    }

    private static void assertUsageError(String... args) {
        final var error = assertThrows(ClientException.class, () -> parse(args));
        assertEquals(ClientException.USAGE, error.exitCode());
    }

    @Test
    public void test_each_mode_parses() {
        assertEquals(ClientMode.SHELL, parse("--shell").mode());
        assertEquals(ClientMode.EXEC, parse("--exec", "{}").mode());
        assertEquals(ClientMode.DUMP, parse("--dump").mode());
        assertEquals(ClientMode.RESTORE, parse("--restore").mode());
        assertEquals(ClientMode.HEALTH, parse("--health").mode());
    }

    @Test
    public void test_health_takes_the_connection_flags_but_not_the_dump_ones() {
        final var options = parse("--health", "--port", "9000", "--tls", "--insecure");
        assertEquals(9000, options.port());
        assertTrue(options.tls());
        assertUsageError("--health", "--compress");
        assertUsageError("--health", "--dump");
    }

    @Test
    public void test_defaults() {
        final var options = parse("--dump");
        assertEquals(ClientOptions.DEFAULT_HOST, options.host());
        assertEquals(Integer.parseInt(ConfigKey.PORT.defaultValue()), options.port());
        assertEquals(ClientOptions.DEFAULT_USER, options.user());
        assertNull(options.password());
        assertFalse(options.tls());
        assertFalse(options.insecure());
        assertFalse(options.compress());
        assertTrue(options.commands().isEmpty());
        assertTrue(options.projects().isEmpty());
        assertTrue(options.collections().isEmpty());
    }

    @Test
    public void test_connection_flags_parse() {
        final var options = parse("--shell", "--host", "db.example", "--port", "9000", "--user", "bob", "--tls",
                "--insecure");
        assertEquals("db.example", options.host());
        assertEquals(9000, options.port());
        assertEquals("bob", options.user());
        assertTrue(options.tls());
        assertTrue(options.insecure());
    }

    @Test
    public void test_exec_values_accumulate_and_a_bare_exec_reads_stdin() {
        assertEquals(List.of("{\"a\":1}", "{\"b\":2}"), parse("--exec", "{\"a\":1}", "--exec", "{\"b\":2}").commands());
        assertTrue(parse("--exec", "--port", "1").commands().isEmpty());
        assertTrue(parse("--exec").commands().isEmpty());
    }

    @Test
    public void test_env_password_used_when_no_flag() {
        final var options = ClientOptions.parse(new String[]{"--restore"},
                Map.of(ClientOptions.PASSWORD_ENV, "fromEnv"));
        assertEquals("fromEnv", options.password());
    }

    @Test
    public void test_flag_password_beats_env() {
        final var options = ClientOptions.parse(new String[]{"--restore", "--password", "fromFlag"},
                Map.of(ClientOptions.PASSWORD_ENV, "fromEnv"));
        assertEquals("fromFlag", options.password());
    }

    @Test
    public void test_two_modes_rejected() {
        assertUsageError("--shell", "--dump");
        assertUsageError("--exec", "{}", "--restore");
        assertUsageError("--dump", "--dump");
    }

    @Test
    public void test_no_mode_rejected() {
        assertUsageError("--host", "localhost");
    }

    @Test
    public void test_unknown_flag_rejected() {
        assertUsageError("--dump", "--everything");
        assertUsageError("--dump", "stray");
    }

    @Test
    public void test_the_old_databases_flag_is_unknown() {
        assertUsageError("--dump", "--databases", "shop");
    }

    @Test
    public void test_missing_value_rejected() {
        assertUsageError("--dump", "--host");
        assertUsageError("--dump", "--user", "--compress");
    }

    @Test
    public void test_bad_port_rejected() {
        assertUsageError("--dump", "--port", "http");
        assertUsageError("--dump", "--port", "0");
        assertUsageError("--dump", "--port", "65536");
        assertUsageError("--dump", "--port", "123456");
    }

    @Test
    public void test_projects_list_split() {
        assertEquals(List.of("shop", "crm"), parse("--dump", "--projects", "shop, crm,shop").projects());
        assertUsageError("--dump", "--projects", "shop,,crm");
    }

    @Test
    public void test_insecure_without_tls_rejected() {
        assertUsageError("--shell", "--insecure");
    }

    @Test
    public void test_collections_parse_into_refs() {
        final var options = parse("--dump", "--collections", "shop.orders,crm.leads,shop.orders", "--compress");
        assertEquals(List.of(new CollectionRef("shop", "orders"), new CollectionRef("crm", "leads")),
                options.collections());
        assertTrue(options.compress());
    }

    @Test
    public void test_collection_item_without_a_dot_rejected() {
        assertUsageError("--dump", "--collections", "orders");
        assertUsageError("--dump", "--collections", "shop.");
    }

    @Test
    public void test_collection_item_with_two_dots_rejected() {
        assertUsageError("--dump", "--collections", "shop.orders.x");
    }

    @Test
    public void test_projects_and_collections_together_rejected() {
        assertUsageError("--dump", "--projects", "shop", "--collections", "crm.leads");
    }

    @Test
    public void test_filters_outside_dump_rejected() {
        assertUsageError("--restore", "--projects", "shop");
        assertUsageError("--shell", "--collections", "shop.orders");
        assertUsageError("--exec", "{}", "--compress");
    }

    @Test
    public void theReplyCapDefaultsToTheConnectionsAndCanBeLowered() {
        assertEquals(Connection.MAX_REPLY_BYTES, parse("--dump").maxReplyBytes());
        assertEquals(2048, parse("--dump", "--max-reply-bytes", "2048").maxReplyBytes());
    }

    @Test
    public void aReplyCapMustBeAPositiveNumberOfBytes() {
        for (final var value : new String[]{"0", "-1", "64mb", "99999999999"}) {
            final var error = assertThrows(ClientException.class, () -> parse("--dump", "--max-reply-bytes", value));
            assertEquals(ClientException.USAGE, error.exitCode(), value);
        }
    }

    @Test
    public void test_upload_and_download_parse_their_transfer() {
        final var upload = parse("--upload", "./dist", "--project", "shop", "--to", "/public", "--delete-extra");
        assertEquals(ClientMode.UPLOAD, upload.mode());
        assertEquals(new ClientOptions.Transfer("./dist", "shop", "/public", true, false), upload.transfer());
        final var download = parse("--download", "/public", "--project", "shop", "--to", "out", "--force");
        assertEquals(ClientMode.DOWNLOAD, download.mode());
        assertEquals(new ClientOptions.Transfer("/public", "shop", "out", false, true), download.transfer());
        assertNull(parse("--dump").transfer());
    }

    @Test
    public void test_transfer_flags_are_checked() {
        assertUsageError("--upload", "./dist", "--to", "/public");
        assertUsageError("--download", "/public", "--project", "shop");
        assertUsageError("--upload");
        assertUsageError("--upload", "./dist", "--project", "shop", "--to", "/public", "--force");
        assertUsageError("--download", "/public", "--project", "shop", "--to", "out", "--delete-extra");
        assertUsageError("--dump", "--project", "shop");
        assertUsageError("--upload", "a", "--download", "b", "--project", "shop", "--to", "c");
    }

    @Test
    public void test_no_files_applies_to_the_dump_only() {
        assertTrue(parse("--dump").includeFiles());
        assertFalse(parse("--dump", "--no-files").includeFiles());
        assertUsageError("--restore", "--no-files");
    }

    @Test
    public void test_mcp_mode() {
        final var options = parse("--mcp", "--user", "alice");
        assertEquals(ClientMode.MCP, options.mode());
        assertNull(options.localRoot());
        assertEquals("/work", parse("--mcp", "--local-root", "/work").localRoot());
    }

    @Test
    public void test_mcp_with_another_mode_is_usage_error() {
        assertUsageError("--mcp", "--exec", "{}");
        assertUsageError("--shell", "--mcp");
    }

    @Test
    public void test_local_root_needs_value_and_only_applies_to_mcp() {
        assertUsageError("--mcp", "--local-root");
        assertUsageError("--mcp", "--local-root", "--tls");
        assertUsageError("--shell", "--local-root", "/work");
    }

    @Test
    public void test_push_parses_its_folder_project_and_shared_flag() {
        final var push = parse("--push", "./mirror", "--project", "shop", "--with-shared", "--port", "9000");
        assertEquals(ClientMode.PUSH, push.mode());
        assertEquals(new ClientOptions.PushOptions("./mirror", "shop", true), push.push());
        assertEquals(9000, push.port());
        assertFalse(parse("--push", "m", "--project", "shop").push().withShared());
        assertNull(push.tests());
        assertNull(push.transfer());
        assertNull(parse("--dump").push());
    }

    @Test
    public void test_push_flags_are_checked() {
        assertUsageError("--push", "./mirror");
        assertUsageError("--push", "--project", "shop");
        assertUsageError("--push", "m", "--project", "shop", "--to", "/x");
        assertUsageError("--push", "m", "--project", "shop", "--delete-extra");
        assertUsageError("--upload", "a", "--project", "shop", "--to", "/x", "--with-shared");
        assertUsageError("--dump", "--with-shared");
    }

    @Test
    public void test_test_takes_zero_one_or_several_paths_up_to_the_next_flag() {
        assertEquals(List.of(ClientOptions.DEFAULT_TEST_PATH), parse("--test", "--project", "shop").tests().paths());
        assertEquals(List.of(ClientOptions.DEFAULT_TEST_PATH), parse("--project", "shop", "--test").tests().paths());
        assertEquals(List.of("a.test.js"), parse("--test", "a.test.js", "--project", "shop").tests().paths());
        final var several = parse("--test", "tests/a", "tests/b.test.js", "--project", "shop", "--test", "more");
        assertEquals(ClientMode.TEST, several.mode());
        assertEquals(List.of("tests/a", "tests/b.test.js", "more"), several.tests().paths());
    }

    @Test
    public void test_test_patterns_repeat_and_junit_is_kept() {
        final var options = parse("--test", "--project", "shop", "--test-name-pattern", "^a$", "--test-name-pattern",
                "b > c", "--junit", "out/junit.xml");
        assertEquals(new ClientOptions.TestOptions(List.of("tests"), "shop", List.of("^a$", "b > c"), "out/junit.xml"),
                options.tests());
        assertEquals(List.of(), parse("--test", "--project", "shop").tests().namePatterns());
        assertNull(parse("--test", "--project", "shop").tests().junit());
    }

    @Test
    public void test_test_flags_are_checked() {
        assertUsageError("--test");
        assertUsageError("--test", "--project", "shop", "--junit");
        assertUsageError("--test", "--project", "shop", "--test-name-pattern");
        assertUsageError("--push", "m", "--project", "shop", "--junit", "x.xml");
        assertUsageError("--dump", "--test-name-pattern", "x");
        assertUsageError("--test", "--project", "shop", "--to", "/x");
        assertUsageError("--shell", "--project", "shop");
    }

    @Test
    public void test_push_and_test_obey_the_one_mode_rule() {
        assertUsageError("--push", "m", "--test", "--project", "shop");
        assertUsageError("--test", "--push", "m", "--project", "shop");
        assertUsageError("--test", "--exec", "{}", "--project", "shop");
        assertUsageError("--push", "a", "--push", "b", "--project", "shop");
        final var error = assertThrows(ClientException.class, () -> parse("--push", "m", "--mcp"));
        assertTrue(error.getMessage().contains("--push, --test and --mcp"), error.getMessage());
        final var missing = assertThrows(ClientException.class, () -> parse("--port", "1"));
        assertTrue(missing.getMessage().contains("--push, --test or --mcp is required"), missing.getMessage());
    }
}
