package org.ccg.mpp.simplejs.builtins.web;

import java.nio.charset.StandardCharsets;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class BodyInit {
    public record Extracted(byte[] bytes, String contentType) {
    }

    private BodyInit() {
    }

    public static Extracted extract(JsValue body, InterpreterOps ops) {
        if (body instanceof JsUndefined || body instanceof JsNull) {
            return null;
        }
        final var params = NativeClass.stateOf(body, SearchParams.class);
        if (params != null) {
            return new Extracted(params.serialize().getBytes(StandardCharsets.UTF_8),
                    "application/x-www-form-urlencoded;charset=UTF-8");
        }
        final var blob = NativeClass.stateOf(body, BlobState.class);
        if (blob != null) {
            return new Extracted(blob.bytes().clone(), blob.type().isEmpty() ? null : blob.type());
        }
        final var form = NativeClass.stateOf(body, FormDataState.class);
        if (form != null) {
            final var encoded = form.multipart();
            return new Extracted(encoded.body(), encoded.contentType());
        }
        if (body instanceof JsArrayBuffer buffer && buffer.isDetached()) {
            throw new TypeErrorException("The body's ArrayBuffer is detached");
        }
        final var binary = WebApis.bufferSource(body);
        if (binary != null) {
            return new Extracted(binary, null);
        }
        return new Extracted(TextCodecs.utf8(JsCoercion.toStr(body, ops)), "text/plain;charset=UTF-8");
    }
}
