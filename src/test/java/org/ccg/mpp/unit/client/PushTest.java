package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientMain;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.DumpScope;
import org.ccg.mpp.client.Push;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.unit.client.support.FakeFileTree;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class PushTest {
    @TempDir
    Path mirror;
    private FakeLineServer server;
    private FakeFileTree tree;
    private final ByteArrayOutputStream errors = new ByteArrayOutputStream();

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeLineServer();
        tree = new FakeFileTree();
        tree.serveOn(server);
        server.reply("LIST_PROJECTS", FakeLineServer.ok("LIST_PROJECTS", "\"projects\":[\"other\"]"));
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    private int push(boolean withShared) throws IOException {
        try (var connection = server.connect()) {
            return new Push(connection, new ClientOptions.PushOptions(mirror.toString(), "shop", withShared),
                    new PrintStream(errors, true, StandardCharsets.UTF_8)).run();
        }
    }

    private void write(String relative, String content) throws IOException {
        final var file = mirror.resolve(relative);
        Files.createDirectories(Objects.requireNonNull(file.getParent()));
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private String err() {
        return errors.toString(StandardCharsets.UTF_8);
    }

    private List<JsonObject> sent(String type) {
        final var found = new ArrayList<JsonObject>();
        for (final var request : server.requests()) {
            if (type.equals(Connection.stringOf(request, "type"))) {
                found.add(request);
            }
        }
        return found;
    }

    private List<String> sentNames(String type, String field) {
        return sent(type).stream().map(request -> Connection.stringOf(request, field)).toList();
    }

    private void writeFullMirror() throws IOException {
        write("procedures/a.js", "import { b } from \"procedures/b\";\nexport default b;");
        write("procedures/b.js", "export const b = 1;");
        write("shared/pg.js", "export const pg = 1;");
        write("collections/orders/schema.json", "{\"type\":\"object\"}");
        write("collections/orders/triggers/audit.json", "{\"procedureName\":\"a\",\"events\":[\"CREATED\"]}");
        write("schedules/nightly.json", "{\"procedureName\":\"a\",\"cron\":\"0 0 * * *\"}");
        write("entrypoints/get-a.json", "{\"method\":\"GET\",\"path\":\"/a\",\"procedureName\":\"a\"}");
        write("middlewares/auth.json", "{\"name\":\"auth\",\"phase\":\"before\",\"procedureName\":\"a\"}");
        write("mounts/site.json", "{\"pathPrefix\":\"/\",\"folder\":\"/site\"}");
        write("files/site/index.html", "<h1>hi</h1>");
        write("data/customers/c-1.json", "{\"where\":\"#geo(1.5,2.5)\"}");
        write("tests/a.test.js", "it(\"x\", () => {});");
    }

    @Test
    public void test_a_mirror_is_pushed_project_and_collections_first_then_in_the_extensions_order()
            throws IOException {
        writeFullMirror();

        assertEquals(ClientException.OK, push(false));

        assertEquals(List.of("LIST_PROJECTS", "CREATE_PROJECT", "CREATE_COLLECTION", "CREATE_COLLECTION",
                "LIST_PROCEDURES", "SAVE_PROCEDURE", "SAVE_PROCEDURE", "SAVE_SCHEMA", "SAVE_TRIGGER", "SAVE_SCHEDULE",
                "SAVE_ENTRYPOINT", "SAVE_MIDDLEWARE", "SAVE_STATIC_MOUNT", "WRITE_FILE", "MOVE_FILE", "SAVE",
                "CLOSE_CONNECTION"), server.types());
        assertEquals(List.of("customers", "orders"), sentNames("CREATE_COLLECTION", "collectionName"));
        assertEquals(List.of("b", "a"), sentNames("SAVE_PROCEDURE", "name"));
        assertEquals("export const b = 1;", Connection.stringOf(sent("SAVE_PROCEDURE").getFirst(), "script"));
        final var trigger = sent("SAVE_TRIGGER").getFirst();
        assertEquals("audit", Connection.stringOf(trigger, "name"));
        assertEquals("orders", Connection.stringOf(trigger, "collectionName"));
        assertEquals("shop", Connection.stringOf(trigger, "projectName"));
        assertEquals(List.of("nightly"), sentNames("SAVE_SCHEDULE", "name"));
        assertEquals(List.of("get-a"), sentNames("SAVE_ENTRYPOINT", "name"));
        assertEquals("object",
                Connection.stringOf(sent("SAVE_SCHEMA").getFirst().get("schema").asJsonObject(), "type"));
        final var document = sent("SAVE").getFirst().get("object").asJsonObject();
        assertEquals("c-1", Connection.stringOf(document, "_id"));
        assertTrue(document.get("where").isJsonCustom(), document.toString());
        assertTrue(server.lines().stream().anyMatch(line -> line.contains("\"#geo(1.5,2.5)\"")),
                server.lines().toString());
        assertArrayEquals("<h1>hi</h1>".getBytes(StandardCharsets.UTF_8), tree.files().get("/site/index.html"));
        assertTrue(err().contains("created project shop"), err());
        assertTrue(err().contains("pushed procedures/b.js\npushed procedures/a.js\n"), err());
        assertTrue(err().contains("pushed 10 items to shop, skipped 1 shared modules (--with-shared pushes them)"),
                err());
        assertFalse(err().contains("tests/"), err());
    }

    @Test
    public void test_an_existing_project_is_not_created_and_a_concurrent_creation_is_tolerated() throws IOException {
        write("procedures/a.js", "export default 1;");
        server.reply("LIST_PROJECTS", FakeLineServer.ok("LIST_PROJECTS", "\"projects\":[\"shop\"]"));
        assertEquals(ClientException.OK, push(false));
        assertTrue(sent("CREATE_PROJECT").isEmpty());

        server.reply("LIST_PROJECTS", FakeLineServer.ok("LIST_PROJECTS", "\"projects\":[]"));
        server.reply("CREATE_PROJECT", FakeLineServer.error("CREATE_PROJECT", "CONFLICT", "409-2"));
        assertEquals(ClientException.OK, push(false));
        assertEquals(1, sent("CREATE_PROJECT").size());
    }

    @Test
    public void test_a_refused_project_creation_stops_before_any_write() throws IOException {
        write("procedures/a.js", "export default 1;");
        server.reply("CREATE_PROJECT", FakeLineServer.error("CREATE_PROJECT", "FORBIDDEN", "403-1"));
        final var failure = assertThrows(ClientException.class, () -> push(false));
        assertEquals(ClientException.FAILED, failure.exitCode());
        assertTrue(failure.getMessage().contains("cannot create the project shop: 403-1 refused"),
                failure.getMessage());
        assertTrue(sent("SAVE_PROCEDURE").isEmpty());
    }

    @Test
    public void test_a_procedure_keeps_its_stored_description_and_enabled() throws IOException {
        write("procedures/a.js", "export default 1;");
        write("procedures/b.js", "export default 2;");
        server.reply("LIST_PROCEDURES", FakeLineServer.ok("LIST_PROCEDURES",
                "\"procedures\":[{\"name\":\"a\",\"description\":\"keeps me\",\"enabled\":false,\"version\":3}]"));

        assertEquals(ClientException.OK, push(false));

        final var saved = sent("SAVE_PROCEDURE");
        assertEquals("keeps me", Connection.stringOf(saved.getFirst(), "description"));
        assertFalse(saved.getFirst().get("enabled").asJsonBoolean().getValue());
        assertFalse(saved.get(1).has("description"));
        assertFalse(saved.get(1).has("enabled"));
        assertFalse(saved.getFirst().has("ifVersion"));
    }

    @Test
    public void test_with_shared_saves_modules_first_in_import_order_and_merges_their_projects() throws IOException {
        write("shared/pg.js", "import { wire } from \"shared/wire\";\nexport const pg = wire;");
        write("shared/wire.js", "export const wire = 1;");
        write("shared/everywhere.js", "export const e = 1;");
        write("procedures/a.js", "import { pg } from \"shared/pg\";\nexport default pg;");
        server.reply("LIST_SHARED_MODULES",
                FakeLineServer.ok("LIST_SHARED_MODULES",
                        "\"sharedModules\":[{\"name\":\"pg\",\"projects\":[\"billing\"],\"allProjects\":false,"
                                + "\"description\":\"driver\",\"enabled\":true},"
                                + "{\"name\":\"everywhere\",\"projects\":[],\"allProjects\":true}]"));

        assertEquals(ClientException.OK, push(true));

        final var types = server.types();
        assertTrue(types.indexOf("SAVE_SHARED_MODULE") < types.indexOf("SAVE_PROCEDURE"), types.toString());
        assertEquals(List.of("everywhere", "wire", "pg"), sentNames("SAVE_SHARED_MODULE", "name"));
        final var modules = sent("SAVE_SHARED_MODULE");
        assertFalse(modules.getFirst().has("projectName"));
        assertTrue(modules.getFirst().get("allProjects").asJsonBoolean().getValue());
        assertFalse(modules.getFirst().has("projects"));
        assertEquals(List.of("shop"), DumpScope.stringsOf(modules.get(1), "projects"));
        assertEquals(List.of("billing", "shop"), DumpScope.stringsOf(modules.get(2), "projects"));
        assertEquals("driver", Connection.stringOf(modules.get(2), "description"));
        assertTrue(err().contains("pushed 4 items to shop\n"), err());
    }

    @Test
    public void test_a_name_mismatch_is_refused_before_anything_is_sent() throws IOException {
        write("procedures/a.js", "export default 1;");
        write("entrypoints/get-a.json",
                "{\"name\":\"other\",\"method\":\"GET\",\"path\":\"/a\",\"procedureName\":\"a\"}");

        final var failure = assertThrows(ClientException.class, () -> push(false));

        assertEquals(ClientException.FAILED, failure.exitCode());
        assertEquals("nothing was pushed: entrypoints/get-a.json: \"name\" is \"other\" but the file name says"
                + " \"get-a\"", failure.getMessage());
        assertEquals(List.of("CLOSE_CONNECTION"), server.types());
    }

    @Test
    public void test_a_document_id_mismatch_bad_json_and_bad_utf8_are_refused_before_anything_is_sent()
            throws IOException {
        assertRefused("{\"_id\":\"o-2\"}", "data/orders/o-1.json: \"_id\" is \"o-2\" but the file name says \"o-1\"");
        assertRefused("[1]", "data/orders/o-1.json: must hold a JSON object");
        assertRefused("{nope", "data/orders/o-1.json: is not valid JSON");
        Files.write(mirror.resolve("data/orders/o-1.json"), new byte[]{'{', (byte) 0xC3, '}'});
        final var failure = assertThrows(ClientException.class, () -> push(false));
        assertTrue(failure.getMessage().contains("data/orders/o-1.json: is not valid UTF-8"), failure.getMessage());
        assertTrue(sent("LIST_PROJECTS").isEmpty());
    }

    @Test
    public void test_a_definition_with_fields_the_extension_does_not_know_is_refused_before_anything_is_sent()
            throws IOException {
        write("collections/orders/triggers/audit.json",
                "{\"procedureName\":\"a\",\"events\":[\"CREATED\"],\"collectionName\":\"x\",\"colour\":1}");
        final var failure = assertThrows(ClientException.class, () -> push(false));
        assertEquals("nothing was pushed: collections/orders/triggers/audit.json: unknown field(s) \"collectionName\","
                + " \"colour\"", failure.getMessage());
        assertEquals(List.of("CLOSE_CONNECTION"), server.types());
    }

    private void assertRefused(String content, String expected) throws IOException {
        write("data/orders/o-1.json", content);
        final var failure = assertThrows(ClientException.class, () -> push(false));
        assertEquals(ClientException.FAILED, failure.exitCode());
        assertTrue(failure.getMessage().contains(expected), failure.getMessage());
    }

    @Test
    public void test_the_push_stops_at_the_first_refused_write_and_names_its_path() throws IOException {
        write("procedures/a.js", "export default 1;");
        write("procedures/b.js", "import { x } from \"procedures/ghost\";\nexport default x;");
        write("schedules/nightly.json", "{\"procedureName\":\"a\",\"cron\":\"0 0 * * *\"}");
        server.respond("SAVE_PROCEDURE",
                request -> "b".equals(Connection.stringOf(request, "name"))
                        ? "{\"type\":\"SAVE_PROCEDURE\",\"status\":\"ERROR\",\"message\":\"Cannot find module"
                                + " 'procedures/ghost'\",\"errorCode\":\"400-18\"}"
                        : FakeLineServer.ok("SAVE_PROCEDURE"));

        assertEquals(ClientException.FAILED, push(false));

        assertTrue(err().contains("push stopped at procedures/b.js: 400-18 Cannot find module 'procedures/ghost'"),
                err());
        assertTrue(err().contains("pushed 1 of 3 items to shop"), err());
        assertTrue(sent("SAVE_SCHEDULE").isEmpty());
    }

    @Test
    public void test_a_refused_file_write_stops_the_push() throws IOException {
        write("files/a.txt", "a");
        write("data/orders/o-1.json", "{}");
        server.reply("MOVE_FILE", FakeLineServer.error("MOVE_FILE", "FORBIDDEN", "403-1"));

        assertEquals(ClientException.FAILED, push(false));

        assertTrue(err().contains("push stopped at files/a.txt: MOVE_FILE failed"), err());
        assertTrue(sent("SAVE").isEmpty());
        assertTrue(server.types().contains("DELETE_FILE"), server.types().toString());
    }

    @Test
    public void test_a_file_name_the_grammar_refuses_sends_nothing() throws IOException {
        write("files/con", "a");
        final var failure = assertThrows(ClientException.class, () -> push(false));
        assertTrue(failure.getMessage().contains("cannot be a project file"), failure.getMessage());
        assertEquals(List.of("CLOSE_CONNECTION"), server.types());
    }

    @Test
    public void test_a_folder_without_layout_items_and_a_missing_folder_are_usage_errors() throws IOException {
        write("tests/a.test.js", "");
        write("notes.txt", "");
        final var empty = assertThrows(ClientException.class, () -> push(false));
        assertEquals(ClientException.USAGE, empty.exitCode());
        assertTrue(empty.getMessage().contains("found nothing to push"), empty.getMessage());

        final var stderr = new ByteArrayOutputStream();
        final var code = ClientMain.run(
                new String[]{"--push", mirror.resolve("missing").toString(), "--project", "shop", "--port",
                        String.valueOf(server.port()), "--password", "pw"},
                Map.of(), new ByteArrayInputStream(new byte[0]),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        assertEquals(ClientException.USAGE, code);
        assertTrue(stderr.toString(StandardCharsets.UTF_8).contains("is not one"));
    }
}
