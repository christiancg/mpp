package org.ccg.mpp.unit.ops.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.index.IndexedValue;
import org.junit.jupiter.api.Test;

public class CompoundIndexKeyTest {
    private final EJson eJson = new EJson();

    private JsonObject document(String json) {
        return eJson.fromJson(json, JsonObject.class);
    }

    private JsonBaseElement key(String indexName, String json) {
        return IndexedValue.keyReader(indexName).apply(document(json));
    }

    private void assertSameKey(String left, String right) {
        assertEquals(key("a,b", left), key("a,b", right));
        final var unique = IndexedValue.uniqueKeyReader("a,b");
        assertEquals(unique.apply(document(left)), unique.apply(document(right)));
    }

    @Test
    public void stringsFoldAndNumbersNormalize() {
        assertSameKey("{\"a\":\"Abc\",\"b\":0}", "{\"a\":\"aBC\",\"b\":-0.0}");
        assertSameKey("{\"a\":1,\"b\":2}", "{\"a\":1.0,\"b\":2.00}");
    }

    @Test
    public void equalCustomValuesShareAKey() {
        assertSameKey("{\"a\":\"#datetime(2026-01-01T00:00:00)\",\"b\":1}",
                "{\"a\":\"#datetime(2026-01-01T00:00:00)\",\"b\":1}");
        assertSameKey("{\"a\":\"#datetime(2026-01-01T00:00:00)\",\"b\":1}",
                "{\"a\":\"#datetime(2026-01-01T00:00)\",\"b\":1}");
    }

    @Test
    public void everyCustomTypeHasAKey() {
        assertSameKey("{\"a\":\"#time(10:00:00)\",\"b\":1}", "{\"a\":\"#time(10:00)\",\"b\":1}");
        assertSameKey("{\"a\":\"#geo(45,-122)\",\"b\":1}", "{\"a\":\"#geo(45.0,-122.0)\",\"b\":1}");
        assertSameKey("{\"a\":\"#vector(1,2)\",\"b\":1}", "{\"a\":\"#vector(1.0,2.0)\",\"b\":1}");
        assertNotEquals(key("a,b", "{\"a\":\"#geo(45,-122)\",\"b\":1}"),
                key("a,b", "{\"a\":\"#geo(45,-121)\",\"b\":1}"));
    }

    @Test
    public void partsDoNotRunTogether() {
        assertNotEquals(key("a,b", "{\"a\":\"a,b\",\"b\":\"c\"}"), key("a,b", "{\"a\":\"a\",\"b\":\"b,c\"}"));
        assertNotEquals(key("a,b", "{\"a\":\"x\",\"b\":\"y\"}"), key("a,b", "{\"a\":\"y\",\"b\":\"x\"}"));
        assertNotEquals(key("a,b", "{\"a\":1,\"b\":1}"), key("a,b", "{\"a\":\"1\",\"b\":1}"));
    }

    @Test
    public void aNullOrMissingPartLeavesTheDocumentOut() {
        assertTrue(key("a,b", "{\"a\":1}").isJsonNull());
        assertTrue(key("a,b", "{\"a\":1,\"b\":null}").isJsonNull());
        assertNull(IndexedValue.uniqueKeyReader("a,b").apply(document("{\"a\":1}")));
    }

    @Test
    public void nestedPathsAreRead() {
        assertEquals(key("a,b", "{\"a\":\"x\",\"b\":7}"), key("o.a,o.b", "{\"o\":{\"a\":\"x\",\"b\":7}}"));
    }
}
