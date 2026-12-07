package org.ccg.mpp.simplejs.builtins.zlib;

import java.util.List;
import java.util.function.BiFunction;
import org.ccg.mpp.simplejs.host.HostModule;
import org.ccg.mpp.simplejs.host.HostModuleContext;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public record ZlibModule(String specifier) implements HostModule {
    public static final String SPECIFIER = "zlib";
    public static final String NODE_SPECIFIER = "node:zlib";
    private static final JsObject.PropertyFlags HIDDEN = new JsObject.PropertyFlags(true, false, true);

    @Override
    public JsValue create(HostModuleContext context) {
        final var codec = new ZlibCodec(context.ops(), context.intrinsics());
        final var module = new JsObject();
        install(module, "gzipSync", codec, (c, args) -> c.compress(ZlibFormat.GZIP, args));
        install(module, "gunzipSync", codec, (c, args) -> c.decompress(ZlibFormat.GZIP, args));
        install(module, "deflateSync", codec, (c, args) -> c.compress(ZlibFormat.ZLIB, args));
        install(module, "inflateSync", codec, (c, args) -> c.decompress(ZlibFormat.ZLIB, args));
        install(module, "deflateRawSync", codec, (c, args) -> c.compress(ZlibFormat.RAW, args));
        install(module, "inflateRawSync", codec, (c, args) -> c.decompress(ZlibFormat.RAW, args));
        install(module, "unzipSync", codec, ZlibCodec::unzip);
        install(module, "crc32", codec, ZlibCodec::crc32);
        module.defineValue("constants", constants());
        module.setFlags("constants", HIDDEN);
        installStreams(module, context);
        return module;
    }

    private static void installStreams(JsObject module, HostModuleContext context) {
        final var stream = context.bundled("stream");
        if (stream instanceof JsUndefined) {
            return;
        }
        final var ops = context.ops();
        final var internals = ops.getMember(stream, new JsString("internals"));
        final var classes = (JsObject) ops.call(ops.getMember(internals, new JsString("zlibClasses")),
                JsUndefined.getInstance(), List.of());
        for (final var key : classes.keys()) {
            module.defineValue(key, classes.get(key));
            module.setFlags(key, HIDDEN);
        }
        final var callback = ops.getMember(internals, new JsString("zlibCallback"));
        for (final var name : List.of("gzip", "gunzip", "deflate", "inflate", "deflateRaw", "inflateRaw", "unzip")) {
            final var async = ops.call(callback, JsUndefined.getInstance(), List.of(module.get(name + "Sync")));
            module.defineValue(name, async);
            module.setFlags(name, HIDDEN);
        }
    }

    private static void install(JsObject module, String name, ZlibCodec codec,
            BiFunction<ZlibCodec, List<JsValue>, JsValue> body) {
        module.defineValue(name, new JsNativeFunction(name, (_, args) -> body.apply(codec, args)));
        module.setFlags(name, HIDDEN);
    }

    private static JsObject constants() {
        final var constants = new JsObject();
        constants.set("Z_NO_COMPRESSION", new JsNumber(0));
        constants.set("Z_BEST_SPEED", new JsNumber(1));
        constants.set("Z_BEST_COMPRESSION", new JsNumber(9));
        constants.set("Z_DEFAULT_COMPRESSION", new JsNumber(-1));
        return constants;
    }
}
