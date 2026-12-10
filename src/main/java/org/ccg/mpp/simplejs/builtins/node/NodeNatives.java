package org.ccg.mpp.simplejs.builtins.node;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.builtins.zlib.ZlibStreams;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.RunResources;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;
import org.ccg.mpp.simplejs.values.JsArguments;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsAsyncGenerator;
import org.ccg.mpp.simplejs.values.JsBigInt;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsClass;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsDate;
import org.ccg.mpp.simplejs.values.JsDbDateTime;
import org.ccg.mpp.simplejs.values.JsDbTime;
import org.ccg.mpp.simplejs.values.JsGenerator;
import org.ccg.mpp.simplejs.values.JsGeo;
import org.ccg.mpp.simplejs.values.JsMap;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsProxy;
import org.ccg.mpp.simplejs.values.JsRegExp;
import org.ccg.mpp.simplejs.values.JsSet;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;
import org.ccg.mpp.simplejs.values.JsVector;

public final class NodeNatives {
    private NodeNatives() {
    }

    public static JsObject forModule(String name, InterpreterOps ops, Intrinsics intrinsics, HostBindings host,
            RunResources runResources) {
        final var natives = forModule(name, ops, intrinsics);
        if ("test".equals(name)) {
            NodeTestNatives.install(natives, host, runResources);
        }
        return natives;
    }

    public static JsObject forModule(String name, InterpreterOps ops, Intrinsics intrinsics) {
        final var natives = new JsObject();
        natives.setProto(intrinsics.proto(Proto.OBJECT));
        if ("assert".equals(name)) {
            installKinds(natives);
        } else if ("util".equals(name)) {
            installKinds(natives);
            function(natives, "proxyTarget",
                    args -> arg(args, 0) instanceof JsProxy proxy ? proxy.getTarget() : JsUndefined.getInstance());
            function(natives, "proxyHandler",
                    args -> arg(args, 0) instanceof JsProxy proxy ? proxy.getHandler() : JsUndefined.getInstance());
            function(natives, "promiseState", args -> promiseState(arg(args, 0)));
        } else if ("streams".equals(name) || "stream".equals(name)) {
            ZlibStreams.install(natives, ops, intrinsics);
        } else if ("crypto".equals(name)) {
            natives.defineValue("Buffer", intrinsics.proto(Proto.BUFFER).get("constructor"));
            NodeCryptoNatives.install(natives, ops, intrinsics);
        }
        return natives;
    }

    private static void installKinds(JsObject natives) {
        function(natives, "kindOf", args -> new JsString(kindOf(arg(args, 0))));
        function(natives, "primitiveOf",
                args -> arg(args, 0) instanceof JsObject object && object.getPrimitive() != null
                        ? object.getPrimitive()
                        : JsUndefined.getInstance());
    }

    static void function(JsObject target, String name, Function<List<JsValue>, JsValue> body) {
        target.defineValue(name, new JsNativeFunction(name, (_, args) -> body.apply(args)));
    }

    static String kindOf(JsValue value) {
        return switch (value) {
            case JsProxy _ -> "proxy";
            case JsArray _ -> "array";
            case JsTypedArray _ -> "typedarray";
            case JsArrayBuffer _ -> "arraybuffer";
            case JsDataView _ -> "dataview";
            case JsMap map -> map.isWeak() ? "weakmap" : "map";
            case JsSet set -> set.isWeak() ? "weakset" : "set";
            case JsDate _ -> "date";
            case JsRegExp _ -> "regexp";
            case JsPromise _ -> "promise";
            case JsGenerator _, JsAsyncGenerator _ -> "generator";
            case JsArguments _ -> "arguments";
            case JsGeo _ -> "value:Geo";
            case JsVector _ -> "value:Vector";
            case JsDbDateTime _ -> "value:DbDateTime";
            case JsDbTime _ -> "value:DbTime";
            case JsClass _ -> "function";
            case JsObject object -> objectKind(object);
            default -> InterpreterUtils.isCallable(value) ? "function" : "object";
        };
    }

    private static String objectKind(JsObject object) {
        if (object.isErrorData()) {
            return "error";
        }
        final var primitive = object.getPrimitive();
        if (primitive != null) {
            return switch (primitive) {
                case JsNumber _ -> "boxed:Number";
                case JsString _ -> "boxed:String";
                case JsBoolean _ -> "boxed:Boolean";
                case JsBigInt _ -> "boxed:BigInt";
                case JsSymbol _ -> "boxed:Symbol";
                default -> "object";
            };
        }
        if ( object.isProtoExplicitlyNull() && object.getSymbol(JsSymbol.TO_STRING_TAG) instanceof JsString tag
                && "Module".equals(tag.getValue())) {
            return "module";
        }
        return "object";
    }

    private static JsValue promiseState(JsValue value) {
        if (!(value instanceof JsPromise promise)) {
            return JsUndefined.getInstance();
        }
        final var items = new ArrayList<JsValue>();
        items.add(new JsString(switch (promise.getState()) {
            case PENDING -> "pending";
            case FULFILLED -> "fulfilled";
            default -> "rejected";
        }));
        items.add(promise.getResult());
        return new JsArray(items);
    }
}
