package org.ccg.mpp.simplejs.builtins.path;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class PathModule {
    private static final String PATH = "path";
    private static final String[] PARSED_KEYS = {"root", "dir", "base", "ext", "name"};

    private PathModule() {
    }

    public static JsObject create(InterpreterOps ops, Intrinsics intrinsics) {
        final var path = new JsObject();
        function(path, "join", 0, args -> string(PosixPaths.join(strings(args, intrinsics))));
        function(path, "resolve", 0, args -> string(PosixPaths.resolve(strings(args, intrinsics))));
        function(path, "normalize", 1, args -> string(PosixPaths.normalize(first(args, intrinsics))));
        function(path, "isAbsolute", 1, args -> JsBoolean.of(PosixPaths.isAbsolute(first(args, intrinsics))));
        function(path, "dirname", 1, args -> string(PosixPaths.dirname(first(args, intrinsics))));
        function(path, "basename", 2,
                args -> string(PosixPaths.basename(first(args, intrinsics), suffix(args, intrinsics))));
        function(path, "extname", 1, args -> string(PosixPaths.extname(first(args, intrinsics))));
        function(path, "relative", 2,
                args -> string(PosixPaths.relative(NodeErrors.requireString(intrinsics, arg(args, 0), "from"),
                        NodeErrors.requireString(intrinsics, arg(args, 1), "to"))));
        function(path, "parse", 1, args -> parsed(PosixPaths.parse(first(args, intrinsics))));
        function(path, "format", 1, args -> string(format(arg(args, 0), ops, intrinsics)));
        function(path, "toNamespacedPath", 1, args -> arg(args, 0));
        path.set("sep", new JsString(PosixPaths.SEP));
        path.set("delimiter", new JsString(PosixPaths.DELIMITER));
        path.set("posix", path);
        return path;
    }

    private static void function(JsObject target, String name, int length, Function<List<JsValue>, JsValue> body) {
        final var function = new JsNativeFunction(name, (_, args) -> body.apply(args));
        function.setLength(length);
        target.set(name, function);
    }

    private static JsValue arg(List<JsValue> args, int index) {
        return index < args.size() ? args.get(index) : JsUndefined.getInstance();
    }

    private static String first(List<JsValue> args, Intrinsics intrinsics) {
        return NodeErrors.requireString(intrinsics, arg(args, 0), PATH);
    }

    private static String suffix(List<JsValue> args, Intrinsics intrinsics) {
        final var suffix = arg(args, 1);
        return suffix instanceof JsUndefined ? null : NodeErrors.requireString(intrinsics, suffix, "suffix");
    }

    private static List<String> strings(List<JsValue> args, Intrinsics intrinsics) {
        final var paths = new ArrayList<String>(args.size());
        for (final var arg : args) {
            paths.add(NodeErrors.requireString(intrinsics, arg, PATH));
        }
        return paths;
    }

    private static JsString string(String value) {
        return new JsString(value);
    }

    private static JsObject parsed(PosixPaths.Parsed parsed) {
        final var object = new JsObject();
        object.set(PARSED_KEYS[0], string(parsed.root()));
        object.set(PARSED_KEYS[1], string(parsed.dir()));
        object.set(PARSED_KEYS[2], string(parsed.base()));
        object.set(PARSED_KEYS[3], string(parsed.ext()));
        object.set(PARSED_KEYS[4], string(parsed.name()));
        return object;
    }

    private static String format(JsValue pathObject, InterpreterOps ops, Intrinsics intrinsics) {
        if (!"object".equals(JsCoercion.typeOf(pathObject)) || pathObject instanceof JsNull
                || pathObject instanceof JsArray) {
            throw NodeErrors.invalidArgType(intrinsics, "pathObject", "of type object", pathObject);
        }
        final var parts = new String[PARSED_KEYS.length];
        for (var i = 0; i < PARSED_KEYS.length; i++) {
            final var value = ops.getMember(pathObject, new JsString(PARSED_KEYS[i]));
            parts[i] = JsCoercion.toBoolean(value) ? JsCoercion.toStr(value, ops) : "";
        }
        return PosixPaths.format(parts[0], parts[1], parts[2], parts[4], parts[3]);
    }
}
