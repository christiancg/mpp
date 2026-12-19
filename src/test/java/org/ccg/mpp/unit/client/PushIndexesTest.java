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
import org.ccg.mpp.client.DumpScope;
import org.ccg.mpp.client.Push;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class PushIndexesTest {
    private static final String INDEXES = "collections/orders/indexes.json";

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

    private String err() {
        return errors.toString(StandardCharsets.UTF_8);
    }

    private List<JsonObject> createIndexRequests() {
        return server.requests().stream().filter(request -> "CREATE_INDEX".equals(Connection.stringOf(request, "type")))
                .toList();
    }

    @Test
    public void test_indexes_file_sends_create_index_with_field_names() throws IOException {
        write(INDEXES, "[\"status\", \"customerId\", \"status\"]");

        assertEquals(ClientException.OK, push());

        assertEquals(List.of("LIST_PROJECTS", "CREATE_COLLECTION", "CREATE_INDEX", "CLOSE_CONNECTION"), server.types());
        final var request = createIndexRequests().getFirst();
        assertEquals("shop", Connection.stringOf(request, "projectName"));
        assertEquals("orders", Connection.stringOf(request, "collectionName"));
        assertEquals(List.of("customerId", "status"), DumpScope.stringsOf(request, "fieldNames"));
        assertTrue(err().contains("pushed " + INDEXES), err());
    }

    @Test
    public void test_each_unique_index_travels_in_its_own_request() throws IOException {
        write(INDEXES, "[{\"fieldName\":\"tenantId,email\",\"unique\":true},\"status\","
                + "{\"fieldName\":\"code\",\"unique\":true},{\"fieldName\":\"total\",\"unique\":false}]");

        assertEquals(ClientException.OK, push());

        final var requests = createIndexRequests();
        assertEquals(3, requests.size());
        assertEquals(List.of("status", "total"), DumpScope.stringsOf(requests.getFirst(), "fieldNames"));
        assertFalse(requests.getFirst().has("unique"));
        assertEquals(List.of("code", "tenantId,email"),
                requests.stream().skip(1).map(request -> Connection.stringOf(request, "fieldName")).toList());
        assertTrue(requests.stream().skip(1).allMatch(request -> request.get("unique").asJsonBoolean().getValue()));
        assertTrue(err().contains("pushed 1 items"), err());
    }

    @Test
    public void test_a_text_index_travels_in_its_own_request_beside_the_field_index() throws IOException {
        write(INDEXES, "[\"title\",{\"fieldName\":\"title\",\"text\":true},{\"fieldName\":\"body\",\"text\":false}]");

        assertEquals(ClientException.OK, push());

        final var requests = createIndexRequests();
        assertEquals(2, requests.size());
        assertEquals(List.of("body", "title"), DumpScope.stringsOf(requests.getFirst(), "fieldNames"));
        assertEquals("title", Connection.stringOf(requests.get(1), "fieldName"));
        assertTrue(requests.get(1).get("text").asJsonBoolean().getValue());
        assertFalse(requests.get(1).has("unique"));
    }

    @Test
    public void test_empty_indexes_file_sends_nothing() throws IOException {
        write(INDEXES, "[]");

        assertEquals(ClientException.OK, push());

        assertEquals(List.of("LIST_PROJECTS", "CREATE_COLLECTION", "CLOSE_CONNECTION"), server.types());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"{}", "[\"\"]", "[\" \"]", "[1]", "[\"a\", null]", "[[\"a\"]]", "\"status\"", "null",
            "[\"a\"", "[{}]", "[{\"fieldName\":1}]", "[{\"fieldName\":\"a\",\"unique\":1}]",
            "[{\"fieldName\":\"a\",\"uniqe\":true}]", "[{\"fieldName\":\"a\",\"text\":1}]",
            "[{\"fieldName\":\"a\",\"unique\":true,\"text\":true}]"})
    public void test_indexes_file_that_is_not_an_array_stops_before_sending(String content) throws IOException {
        write(INDEXES, content);

        final var failure = assertThrows(ClientException.class, this::push);

        assertEquals(ClientException.FAILED, failure.exitCode());
        assertTrue(failure.getMessage().startsWith("nothing was pushed: " + INDEXES + ": "), failure.getMessage());
        assertEquals(List.of("CLOSE_CONNECTION"), server.types());
    }

    @Test
    public void test_a_non_array_names_the_expected_shape() throws IOException {
        write(INDEXES, "{\"fields\":[\"status\"]}");

        final var failure = assertThrows(ClientException.class, this::push);

        assertEquals("nothing was pushed: " + INDEXES
                + ": must be a JSON array of field names or {\"fieldName\", \"unique\"}"
                + " or {\"fieldName\", \"text\"} objects", failure.getMessage());
    }

    @Test
    public void test_a_unique_text_index_says_the_two_cannot_combine() throws IOException {
        write(INDEXES, "[{\"fieldName\":\"a\",\"unique\":true,\"text\":true}]");

        final var failure = assertThrows(ClientException.class, this::push);

        assertEquals("nothing was pushed: " + INDEXES + ": a text index cannot be unique", failure.getMessage());
        assertEquals(List.of("CLOSE_CONNECTION"), server.types());
    }

    @Test
    public void test_indexes_pushed_after_schema_before_triggers() throws IOException {
        write("collections/orders/triggers/audit.json", "{\"procedureName\":\"a\",\"events\":[\"CREATED\"]}");
        write(INDEXES, "[\"status\"]");
        write("collections/orders/schema.json", "{\"type\":\"object\"}");
        write("collections/customers/indexes.json", "[\"email\"]");

        assertEquals(ClientException.OK, push());

        assertEquals(List.of("LIST_PROJECTS", "CREATE_COLLECTION", "CREATE_COLLECTION", "SAVE_SCHEMA", "CREATE_INDEX",
                "CREATE_INDEX", "SAVE_TRIGGER", "CLOSE_CONNECTION"), server.types());
        assertEquals(List.of("customers", "orders"),
                createIndexRequests().stream().map(request -> Connection.stringOf(request, "collectionName")).toList());
    }

    @Test
    public void test_push_never_drops_an_index() throws IOException {
        write(INDEXES, "[\"status\", \"customerId\"]");
        assertEquals(ClientException.OK, push());
        write(INDEXES, "[\"status\"]");
        assertEquals(ClientException.OK, push());
        write(INDEXES, "[]");
        assertEquals(ClientException.OK, push());

        assertEquals(List.of(List.of("customerId", "status"), List.of("status")),
                createIndexRequests().stream().map(request -> DumpScope.stringsOf(request, "fieldNames")).toList());
        assertFalse(server.types().contains("DROP_INDEX"), server.types().toString());
    }

    @Test
    public void test_a_refused_create_index_stops_the_push_and_names_the_file() throws IOException {
        write(INDEXES, "[\"status\"]");
        write("collections/orders/triggers/audit.json", "{\"procedureName\":\"a\",\"events\":[\"CREATED\"]}");
        server.reply("CREATE_INDEX", FakeLineServer.error("CREATE_INDEX", "BAD_REQUEST", "400-42"));

        assertEquals(ClientException.FAILED, push());

        assertTrue(err().contains("push stopped at " + INDEXES + ": 400-42"), err());
        assertFalse(server.types().contains("SAVE_TRIGGER"), server.types().toString());
    }
}
