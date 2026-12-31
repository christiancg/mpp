package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.Dump;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.ccg.mpp.unit.client.support.FakeSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class DumpResourcesTest {
    private static final String FLAGS = "{\"name\":\"featureFlags\",\"kind\":\"CONFIG\",\"description\":\"flags\","
            + "\"enabled\":true,\"version\":2,\"createdAt\":1,\"updatedAt\":2,\"updatedBy\":\"bob\","
            + "\"disabledReason\":null,\"value\":{\"beta\":true,\"where\":\"#geo(1.5,2.5)\"}}";
    private static final String STRIPE = "{\"name\":\"stripeKey\",\"kind\":\"SECRET\",\"description\":null,"
            + "\"enabled\":true,\"version\":1,\"createdAt\":1,\"updatedAt\":1,\"updatedBy\":\"bob\","
            + "\"disabledReason\":null,\"hasValue\":true}";
    private static final String POOL = "{\"name\":\"pgPool\",\"kind\":\"SERVICE\",\"description\":\"Postgres pool\","
            + "\"enabled\":true,\"version\":4,\"createdAt\":1,\"updatedAt\":4,\"updatedBy\":\"bob\","
            + "\"disabledReason\":null,\"options\":{\"callTimeoutMs\":5000},\"exports\":[\"query\"],"
            + "\"definer\":\"bob\",\"source\":\"export async function query(sql) { return sql; }\","
            + "\"instance\":{\"state\":\"RUNNING\",\"startedAt\":3,\"pendingCalls\":0,\"lastError\":null}}";
    private static final String REVOKED = "{\"name\":\"cache\",\"kind\":\"SERVICE\",\"description\":null,"
            + "\"enabled\":false,\"version\":2,\"createdAt\":1,\"updatedAt\":2,\"updatedBy\":\"eve\","
            + "\"disabledReason\":\"definer 'eve' no longer exists\",\"options\":{},\"exports\":[],"
            + "\"definer\":\"eve\",\"source\":\"export function get() {}\",\"instance\":null}";
    private static final String HELPER = "{\"name\":\"helper\",\"source\":\"export default 1;\",\"enabled\":true}";
    private static final String NIGHTLY = "{\"name\":\"nightly\",\"procedureName\":\"helper\","
            + "\"cron\":\"0 3 * * *\",\"enabled\":true}";
    private final EJson eJson = IocContainer.get(EJson.class);
    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
    private FakeLineServer server;
    private FakeSource source;

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeLineServer();
        source = new FakeSource().project("shop", "orders").documents("shop", "orders", 2, 10).procedure("shop", HELPER)
                .schedule("shop", NIGHTLY).resource("shop", FLAGS).resource("shop", STRIPE).resource("shop", POOL)
                .resource("shop", REVOKED);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    private int dump(String... args) throws IOException {
        source.serveOn(server);
        return runDump(args);
    }

    private int runDump(String... args) throws IOException {
        final var all = new ArrayList<>(List.of("--dump"));
        all.addAll(List.of(args));
        final var options = ClientOptions.parse(all.toArray(String[]::new), Map.of());
        try (var connection = server.connect()) {
            return new Dump(connection, options, stdout, new PrintStream(stderr, true, StandardCharsets.UTF_8)).run();
        }
    }

    private List<JsonObject> emitted() {
        final var requests = new ArrayList<JsonObject>();
        for (final var line : stdout.toString(StandardCharsets.UTF_8).lines().toList()) {
            requests.add(eJson.fromJson(line, JsonObject.class));
        }
        return requests;
    }

    private List<String> types() {
        return emitted().stream().map(request -> Connection.stringOf(request, "type")).toList();
    }

    private List<String> savedResources() {
        return emitted().stream().filter(request -> "SAVE_RESOURCE".equals(Connection.stringOf(request, "type")))
                .map(eJson::toJson).toList();
    }

    private String errors() {
        return stderr.toString(StandardCharsets.UTF_8);
    }

    @Test
    public void test_configs_and_services_restore_after_procedures_and_before_schedules() throws IOException {
        assertEquals(ClientException.OK, dump());

        final var types = types();
        assertTrue(types.lastIndexOf("SAVE_PROCEDURE") < types.indexOf("SAVE_RESOURCE"), types.toString());
        assertTrue(types.lastIndexOf("SAVE_RESOURCE") < types.indexOf("SAVE_SCHEDULE"), types.toString());
        assertEquals(List.of(
                "{\"type\":\"SAVE_RESOURCE\",\"project\":\"shop\",\"name\":\"featureFlags\","
                        + "\"kind\":\"CONFIG\",\"description\":\"flags\",\"enabled\":true,"
                        + "\"value\":{\"beta\":true,\"where\":\"#geo(1.5,2.5)\"}}",
                "{\"type\":\"SAVE_RESOURCE\",\"project\":\"shop\",\"name\":\"pgPool\",\"kind\":\"SERVICE\","
                        + "\"description\":\"Postgres pool\",\"enabled\":true,"
                        + "\"source\":\"export async function query(sql) { return sql; }\","
                        + "\"options\":{\"callTimeoutMs\":5000}}",
                "{\"type\":\"SAVE_RESOURCE\",\"project\":\"shop\",\"name\":\"cache\",\"kind\":\"SERVICE\","
                        + "\"enabled\":false,\"source\":\"export function get() {}\"}"),
                savedResources());
    }

    @Test
    public void test_a_secret_is_never_dumped_and_each_one_is_named_on_stderr() throws IOException {
        source.resource("shop", STRIPE.replace("stripeKey", "pgPassword"));

        dump();

        assertTrue(savedResources().stream().noneMatch(line -> line.contains("secret")), savedResources().toString());
        assertFalse(stdout.toString(StandardCharsets.UTF_8).contains("stripeKey"));
        assertTrue(errors().contains(
                "note: the secret shop.stripeKey was not dumped: save its value again after the" + " restore\n"),
                errors());
        assertTrue(errors().contains("note: the secret shop.pgPassword was not dumped"), errors());
        final var listing = server.requests().stream()
                .filter(request -> "LIST_RESOURCES".equals(Connection.stringOf(request, "type"))).findFirst()
                .orElseThrow();
        assertTrue(listing.get("includeValues").asJsonBoolean().getValue());
    }

    @Test
    public void test_a_collection_dump_leaves_resources_out() throws IOException {
        dump("--collections", "shop.orders");

        assertTrue(savedResources().isEmpty(), savedResources().toString());
        assertFalse(server.types().contains("LIST_RESOURCES"), server.types().toString());
    }

    @Test
    public void test_resources_the_user_cannot_read_whole_are_skipped_with_a_note() throws IOException {
        source.serveOn(server);
        server.reply("LIST_RESOURCES", FakeLineServer.error("LIST_RESOURCES", "FORBIDDEN", "403-6"));

        assertEquals(ClientException.OK, runDump());
        assertTrue(savedResources().isEmpty());
        assertTrue(types().contains("SAVE_SCHEDULE"), types().toString());
        assertTrue(errors().contains("note: resources of shop were not dumped"), errors());
    }

    @Test
    public void test_a_server_with_schedules_turned_off_is_dumped_without_them() throws IOException {
        source.serveOn(server);
        server.reply("LIST_SCHEDULES",
                FakeLineServer.error("LIST_SCHEDULES", "FORBIDDEN", ErrorCode.SCHEDULES_DISABLED.getCode()));

        assertEquals(ClientException.OK, runDump());
        assertTrue(errors().contains("note: schedules of shop were not dumped"), errors());
    }
}
