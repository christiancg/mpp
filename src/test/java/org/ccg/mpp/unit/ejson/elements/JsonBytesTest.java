package org.ccg.mpp.unit.ejson.elements;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonBytes;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.junit.jupiter.api.Test;

public class JsonBytesTest {
    @Test
    public void test_the_string_value_is_base64_and_the_writer_emits_it() {
        final var bytes = new JsonBytes(new byte[]{1, 2, 3, (byte) 0xff});
        assertTrue(bytes.isJsonString());
        assertEquals("AQID/w==", bytes.getValue());
        assertArrayEquals(new byte[]{1, 2, 3, (byte) 0xff}, bytes.bytes());
        final var holder = new JsonObject();
        holder.add("body", bytes);
        assertEquals("{\"body\":\"AQID/w==\"}", IocContainer.get(EJson.class).toJson(holder));
        assertEquals(new JsonBytes(new byte[]{1, 2, 3, (byte) 0xff}), bytes);
    }
}
