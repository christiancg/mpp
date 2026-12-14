package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.Push;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class PushResourcesTest {
    private static final String SOURCE = "export async function query(sql) { return sql; }";
    private static final String STORED_POOL = "{\"name\":\"pgPool\",\"kind\":\"service\",\"description\":\"old\","
            + "\"enabled\":false,\"version\":3,\"disabledReason\":null,\"options\":{\"callTimeoutMs\":100},"
            + "\"exports\":[\"query\"],\"definer\":\"bob\",\"source\":\"export function old() {}\",\"instance\":null}";
    private static final String STORED_SECRET = "{\"name\":\"stripeKey\",\"kind\":\"secret\",\"description\":null,"
            + "\"enabled\":true,\"version\":1,\"disabledReason\":null,\"hasValue\":true}";
    private static final String STORED_CONFIG = "{\"name\":\"flags\",\"kind\":\"config\",\"description\":null,"
            + "\"enabled\":true,\"version\":1,\"disabledReason\":null,\"value\":1}";
    private final EJson eJson = IocContainer.get(EJson.class);
    @TempDir
    Path mirror;
    private FakeLineServer server;
    private final ByteArrayOutputStream errors = new ByteArrayOutputStream();

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeLineServer();
        server.reply("LIST_PROJECTS", FakeLineServer.ok("LIST_PROJECTS", "\"projects\":[\"shop\"]"));
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    private void stored(String... resources) {
        server.reply("LIST_RESOURCES",
                FakeLineServer.ok("LIST_RESOURCES", "\"resources\":[" + String.join(",", resources) + "]"));
    }

    private int push() throws IOException {
        try (var connection = server.connect()) {
            return new Push(connection, new ClientOptions.PushOptions(mirror.toString(), "shop", false),
                    new PrintStream(errors, true, StandardCharsets.UTF_8)).run();
        }
    }

    private void write(String relative, String content) throws IOException {
        final var file = mirror.resolve(relative);
        Files.createDirectories(Objects.requireNonNull(file.getParent()));
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private List<String> saved() {
        return server.requests().stream()
                .filter(request -> "SAVE_RESOURCE".equals(Connection.stringOf(request, "type"))).map(eJson::toJson)
                .toList();
    }

    private String err() {
        return errors.toString(StandardCharsets.UTF_8);
    }

    private void assertRefusedBeforeAnyWrite(String expected) {
        final var failure = assertThrows(ClientException.class, this::push);
        assertEquals(ClientException.FAILED, failure.exitCode());
        assertEquals("nothing was pushed: " + expected, failure.getMessage());
        assertTrue(saved().isEmpty(), saved().toString());
        assertFalse(server.types().contains("CREATE_PROJECT"), server.types().toString());
    }

    @Test
    public void test_a_new_service_is_created_by_one_save_from_both_files_after_procedures() throws IOException {
        write("procedures/use.js", "export default 1;");
        write("resources/pgPool.js", SOURCE);
        write("resources/pgPool.json",
                "{\"kind\":\"service\",\"description\":\"pool\",\"options\":{\"maxPendingCalls\":8}}");
        write("resources/flags.json", "{\"name\":\"flags\",\"kind\":\"config\",\"value\":{\"beta\":true}}");
        stored();

        assertEquals(ClientException.OK, push());

        assertEquals(List.of("LIST_PROJECTS", "LIST_RESOURCES", "LIST_PROCEDURES", "SAVE_PROCEDURE", "SAVE_RESOURCE",
                "SAVE_RESOURCE", "CLOSE_CONNECTION"), server.types());
        assertEquals(List.of(
                "{\"type\":\"SAVE_RESOURCE\",\"projectName\":\"shop\",\"name\":\"pgPool\",\"kind\":\"service\","
                        + "\"description\":\"pool\",\"source\":\"" + SOURCE + "\",\"options\":{\"maxPendingCalls\":8}}",
                "{\"type\":\"SAVE_RESOURCE\",\"projectName\":\"shop\",\"name\":\"flags\",\"kind\":\"config\","
                        + "\"value\":{\"beta\":true}}"),
                saved());
        assertTrue(
                err().contains(
                        "pushed resources/pgPool.js\npushed resources/flags.json\npushed resources/pgPool.json\n"),
                err());
        assertTrue(err().contains("pushed 4 items to shop"), err());
    }

    @Test
    public void test_each_file_of_an_existing_service_pushes_its_own_half() throws IOException {
        write("resources/pgPool.js", SOURCE);
        stored(STORED_POOL);
        assertEquals(ClientException.OK, push());
        assertEquals(List.of("{\"type\":\"SAVE_RESOURCE\",\"projectName\":\"shop\",\"name\":\"pgPool\","
                + "\"kind\":\"service\",\"description\":\"old\",\"enabled\":false,\"source\":\"" + SOURCE + "\","
                + "\"options\":{\"callTimeoutMs\":100}}"), saved());

        Files.delete(mirror.resolve("resources/pgPool.js"));
        write("resources/pgPool.json", "{\"kind\":\"service\",\"enabled\":true}");
        assertEquals(ClientException.OK, push());
        assertEquals("{\"type\":\"SAVE_RESOURCE\",\"projectName\":\"shop\",\"name\":\"pgPool\",\"kind\":\"service\","
                + "\"enabled\":true,\"source\":\"export function old() {}\"}", saved().get(1));
    }

    @Test
    public void test_both_files_of_an_existing_service_send_the_local_source_with_the_local_definition()
            throws IOException {
        write("resources/pgPool.js", SOURCE);
        write("resources/pgPool.json", "{\"kind\":\"service\",\"description\":\"new\"}");
        stored(STORED_POOL);

        assertEquals(ClientException.OK, push());

        assertEquals(2, saved().size());
        assertTrue(saved().get(1).contains("\"description\":\"new\",\"source\":\"" + SOURCE + "\""), saved().get(1));
    }

    @Test
    public void test_an_existing_secret_pushes_only_its_description_and_enabled() throws IOException {
        write("resources/stripeKey.json", "{\"kind\":\"secret\",\"description\":\"live key\",\"enabled\":false}");
        stored(STORED_SECRET);

        assertEquals(ClientException.OK, push());

        assertEquals(List.of("{\"type\":\"SAVE_RESOURCE\",\"projectName\":\"shop\",\"name\":\"stripeKey\","
                + "\"kind\":\"secret\",\"description\":\"live key\",\"enabled\":false}"), saved());
    }

    @Test
    public void test_a_new_secret_is_refused_and_a_new_project_is_not_listed() throws IOException {
        server.reply("LIST_PROJECTS", FakeLineServer.ok("LIST_PROJECTS", "\"projects\":[]"));
        write("resources/stripeKey.json", "{\"kind\":\"secret\"}");

        assertRefusedBeforeAnyWrite("resources/stripeKey.json: a secret is created with a client (SAVE_RESOURCE with"
                + " its value), never from the mirror");
        assertFalse(server.types().contains("LIST_RESOURCES"), server.types().toString());
    }

    @Test
    public void test_a_secret_value_in_the_mirror_is_refused_before_anything_is_sent() throws IOException {
        write("resources/stripeKey.json", "{\"kind\":\"secret\",\"value\":\"sk_live\"}");

        assertRefusedBeforeAnyWrite("resources/stripeKey.json: a secret's value never goes in the mirror: set it with"
                + " a client (SAVE_RESOURCE, or MPP: Set Secret Value... in VS Code)");
        assertEquals(List.of("CLOSE_CONNECTION"), server.types());
    }

    @Test
    public void test_a_source_without_a_service_is_refused() throws IOException {
        write("resources/flags.js", SOURCE);
        stored(STORED_CONFIG);
        assertRefusedBeforeAnyWrite("resources/flags.js: flags is a config, and only a service has a .js source");

        stored();
        assertRefusedBeforeAnyWrite("resources/flags.js: create resources/flags.json with \"kind\": \"service\" first");

        write("resources/flags.json", "{\"kind\":\"config\",\"value\":1}");
        assertRefusedBeforeAnyWrite("resources/flags.js: flags is a config, and only a service has a .js source");
    }

    @Test
    public void test_a_new_service_without_its_source_is_refused() throws IOException {
        write("resources/pgPool.json", "{\"kind\":\"service\"}");
        stored(STORED_CONFIG);

        assertRefusedBeforeAnyWrite("resources/pgPool.json: a service needs its source in resources/pgPool.js");
    }

    @Test
    public void test_a_definition_the_extension_would_refuse_is_refused_before_anything_is_sent() throws IOException {
        assertDefinitionRefused("{\"kind\":\"cache\"}", "\"kind\" must be one of config, secret, service");
        assertDefinitionRefused("{\"value\":1}", "\"kind\" must be one of config, secret, service");
        assertDefinitionRefused("{\"kind\":\"config\"}", "\"value\" is required");
        assertDefinitionRefused("{\"kind\":\"config\",\"value\":1,\"options\":{}}", "unknown field(s) \"options\"");
        assertDefinitionRefused("{\"kind\":\"service\",\"version\":3,\"source\":\"x\"}",
                "unknown field(s) \"version\", \"source\"");
        assertDefinitionRefused("{\"kind\":\"config\",\"value\":1,\"name\":\"other\"}",
                "\"name\" is \"other\" but the file name says \"flags\"");
        assertDefinitionRefused("{\"kind\":\"config\",\"value\":1,\"description\":5}",
                "\"description\" must be a string");
        assertDefinitionRefused("{\"kind\":\"config\",\"value\":1,\"enabled\":\"yes\"}",
                "\"enabled\" must be a boolean");
        assertDefinitionRefused("{\"kind\":\"service\",\"options\":[1]}", "\"options\" must be an object");
    }

    private void assertDefinitionRefused(String content, String problem) throws IOException {
        write("resources/flags.json", content);
        assertRefusedBeforeAnyWrite("resources/flags.json: " + problem);
        assertFalse(server.types().contains("LIST_PROJECTS"), server.types().toString());
    }

    @Test
    public void test_null_optional_fields_are_left_out_and_a_null_config_value_is_kept() throws IOException {
        write("resources/flags.json", "{\"kind\":\"config\",\"value\":null,\"description\":null,\"enabled\":null}");
        stored();

        assertEquals(ClientException.OK, push());

        assertEquals(List.of("{\"type\":\"SAVE_RESOURCE\",\"projectName\":\"shop\",\"name\":\"flags\","
                + "\"kind\":\"config\",\"value\":null}"), saved());
    }

    @Test
    public void test_a_refused_resource_save_stops_the_push_naming_its_file() throws IOException {
        write("resources/flags.json", "{\"kind\":\"config\",\"value\":1}");
        stored(STORED_SECRET.replace("stripeKey", "flags"));
        server.reply("SAVE_RESOURCE", FakeLineServer.error("SAVE_RESOURCE", "ERROR", "400-58"));

        assertEquals(ClientException.FAILED, push());

        assertTrue(err().contains("push stopped at resources/flags.json: 400-58 refused"), err());
    }
}
