package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class BlobClass {
    private BlobClass() {
    }

    static NativeClass<BlobState> blob(WebApis web) {
        final var blob = new NativeClass<>("Blob", 0, BlobState.class, web.getIntrinsics().proto(Proto.OBJECT),
                web.getOps(), args -> new BlobState(parts(web, arg(args, 0)), type(web, arg(args, 1)), null, 0));
        return blob.getter("size", state -> new JsNumber(state.bytes().length))
                .getter("type", state -> new JsString(state.type()))
                .method("slice", 0, (state, _, args) -> blob.instance(slice(web, state, args)))
                .method("text", 0,
                        (state, _, _) -> resolved(web, new JsString(new String(state.bytes(), StandardCharsets.UTF_8))))
                .method("arrayBuffer", 0, (state, _, _) -> resolved(web, web.arrayBuffer(state.bytes())))
                .method("bytes", 0, (state, _, _) -> resolved(web, web.uint8(state.bytes().clone())))
                .method("stream", 0, (state, _, _) -> web.byteStream(state.bytes().clone(), true));
    }

    static NativeClass<BlobState> file(WebApis web, JsObject blobPrototype) {
        return new NativeClass<>("File", 2, BlobState.class, blobPrototype, web.getOps(), args -> {
            if (args.size() < 2) {
                throw new TypeErrorException("File expects the file bits and a file name");
            }
            final var options = arg(args, 2);
            final var modified = options instanceof JsObject object
                    && !(web.getOps().getMember(object, new JsString("lastModified")) instanceof JsUndefined)
                            ? (long) JsCoercion.toNumber(web.getOps().getMember(object, new JsString("lastModified")),
                                    web.getOps())
                            : System.currentTimeMillis();
            return new BlobState(parts(web, arg(args, 0)), type(web, options),
                    JsCoercion.toStr(arg(args, 1), web.getOps()), modified);
        }).getter("name", state -> new JsString(state.name() == null ? "" : state.name())).getter("lastModified",
                state -> new JsNumber(state.lastModified()));
    }

    private static byte[] parts(WebApis web, JsValue parts) {
        if (parts instanceof JsUndefined) {
            return new byte[0];
        }
        if (!JsCoercion.isObject(parts)) {
            throw new TypeErrorException("Blob parts must be an iterable of strings, buffers or blobs");
        }
        final var out = new ByteArrayOutputStream();
        for (final var part : web.getIterables().drain(parts)) {
            final var blob = NativeClass.stateOf(part, BlobState.class);
            final var source = blob == null ? WebApis.bufferSource(part) : blob.bytes();
            out.writeBytes(source == null ? TextCodecs.utf8(JsCoercion.toStr(part, web.getOps())) : source);
        }
        web.getOps().charge(out.size());
        return out.toByteArray();
    }

    private static String type(WebApis web, JsValue options) {
        if (!(options instanceof JsObject object)) {
            return "";
        }
        final var value = web.getOps().getMember(object, new JsString("type"));
        return value instanceof JsUndefined ? "" : normalizedType(JsCoercion.toStr(value, web.getOps()));
    }

    static String normalizedType(String type) {
        return type.chars().allMatch(c -> c >= 0x20 && c <= 0x7E) ? type.toLowerCase(Locale.ROOT) : "";
    }

    private static BlobState slice(WebApis web, BlobState state, List<JsValue> args) {
        final var size = state.bytes().length;
        final var start = relative(web, arg(args, 0), 0, size);
        final var end = relative(web, arg(args, 1), size, size);
        final var contentType = arg(args, 2) instanceof JsUndefined
                ? ""
                : normalizedType(JsCoercion.toStr(arg(args, 2), web.getOps()));
        final var bytes = Arrays.copyOfRange(state.bytes(), start, Math.max(start, end));
        web.getOps().charge(bytes.length);
        return new BlobState(bytes, contentType, null, 0);
    }

    private static int relative(WebApis web, JsValue value, int fallback, int size) {
        if (value instanceof JsUndefined) {
            return fallback;
        }
        final var number = JsCoercion.toNumber(value, web.getOps());
        final var integer = Double.isNaN(number) ? 0 : (long) number;
        return (int) (integer < 0 ? Math.max(size + integer, 0) : Math.min(integer, size));
    }

    private static JsValue resolved(WebApis web, JsValue value) {
        final var promise = new JsPromise(web.getEventLoop());
        promise.resolve(value);
        return promise;
    }
}
