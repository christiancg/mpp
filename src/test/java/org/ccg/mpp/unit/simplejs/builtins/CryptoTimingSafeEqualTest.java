package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.junit.jupiter.api.Test;

public class CryptoTimingSafeEqualTest {

    @Test
    public void test_equal_and_different_inputs_of_every_binary_kind() {
        assertEquals("true,false,true,true", JsCoercion.toStr(Interpreter.run("""
                const sig = crypto.hmac("sha256", "secret", "payload", "buffer");
                const same = crypto.hmac("sha256", "secret", "payload", "buffer");
                const other = crypto.hmac("sha256", "secret", "payload!", "buffer");
                [crypto.timingSafeEqual(sig, same), crypto.timingSafeEqual(sig, other),
                    crypto.timingSafeEqual(new Uint8Array([1, 2]).buffer, new DataView(new Uint8Array([1, 2]).buffer)),
                    crypto.timingSafeEqual(new Uint16Array([1]), new Uint8Array([1, 0]))].join()"""), null));
    }

    @Test
    public void test_inputs_must_be_binary_and_the_same_length() {
        assertEquals("crypto.timingSafeEqual: input buffers must have the same byte length",
                assertThrows(RangeErrorException.class,
                        () -> Interpreter.run("crypto.timingSafeEqual(new Uint8Array(2), new Uint8Array(3))"))
                        .getMessage());
        assertEquals("crypto.timingSafeEqual expects two Buffers, TypedArrays, DataViews or ArrayBuffers",
                assertThrows(TypeErrorException.class, () -> Interpreter.run("crypto.timingSafeEqual('a', 'a')"))
                        .getMessage());
    }
}
