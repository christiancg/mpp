package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.Dump;
import org.ccg.mpp.client.DumpScope;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.ccg.mpp.unit.client.support.FakeSource;
import org.junit.jupiter.api.Test;

public class DumpIndexesTest {
    private final EJson eJson = IocContainer.get(EJson.class);

    private List<JsonObject> dumpedIndexes(FakeSource source) throws IOException {
        final var stdout = new ByteArrayOutputStream();
        try (var server = new FakeLineServer()) {
            source.serveOn(server);
            final var options = ClientOptions.parse(new String[]{"--dump", "--projects", "shop"}, Map.of());
            try (var connection = server.connect()) {
                assertEquals(0, new Dump(connection, options, stdout,
                        new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8)).run());
            }
        }
        return stdout.toString(StandardCharsets.UTF_8).lines().map(line -> eJson.fromJson(line, JsonObject.class))
                .filter(request -> "CREATE_INDEX".equals(Connection.stringOf(request, "type"))).toList();
    }

    @Test
    public void aUniqueIndexIsDumpedInItsOwnRequest() throws IOException {
        final var source = new FakeSource().project("shop", "orders").documents("shop", "orders", 2, 10).index("shop",
                "orders", "customer", "tenantId,email");
        source.uniqueIndex("shop", "orders", "tenantId,email");

        final var createIndexes = dumpedIndexes(source);

        assertEquals(2, createIndexes.size());
        assertEquals(List.of("customer"), DumpScope.stringsOf(createIndexes.getFirst(), "fieldNames"));
        assertEquals("tenantId,email", Connection.stringOf(createIndexes.getLast(), "fieldName"));
        assertTrue(createIndexes.getLast().get("unique").asJsonBoolean().getValue());
    }

    @Test
    public void aTextIndexIsDumpedInItsOwnRequestBesideTheFieldIndex() throws IOException {
        final var source = new FakeSource().project("shop", "orders").documents("shop", "orders", 2, 10).index("shop",
                "orders", "title");
        source.textIndex("shop", "orders", "title");

        final var createIndexes = dumpedIndexes(source);

        assertEquals(2, createIndexes.size());
        assertEquals(List.of("title"), DumpScope.stringsOf(createIndexes.getFirst(), "fieldNames"));
        assertEquals("title", Connection.stringOf(createIndexes.getLast(), "fieldName"));
        assertTrue(createIndexes.getLast().get("text").asJsonBoolean().getValue());
    }
}
