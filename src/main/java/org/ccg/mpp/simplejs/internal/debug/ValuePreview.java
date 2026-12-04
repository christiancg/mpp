package org.ccg.mpp.simplejs.internal.debug;

import java.util.Locale;
import org.ccg.mpp.simplejs.debug.DebugLimits;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArguments;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsAsyncGenerator;
import org.ccg.mpp.simplejs.values.JsBigInt;
import org.ccg.mpp.simplejs.values.JsClass;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsFunction;
import org.ccg.mpp.simplejs.values.JsGenerator;
import org.ccg.mpp.simplejs.values.JsGlobalObject;
import org.ccg.mpp.simplejs.values.JsMap;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsProxy;
import org.ccg.mpp.simplejs.values.JsSet;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class ValuePreview {
    private static final String ELLIPSIS = "…";

    private ValuePreview() {
    }

    static String text(JsValue value) {
        return cut(switch (value) {
            case null -> "<uninitialized>";
            case JsString string -> quoted(string.getValue());
            case JsBigInt big -> big.getValue() + "n";
            case JsSymbol symbol -> "Symbol(" + (symbol.getDescription() == null ? "" : symbol.getDescription()) + ")";
            case JsArray array -> "Array(" + array.length() + ")";
            case JsArguments arguments -> "Arguments(" + arguments.length() + ")";
            case JsTypedArray typed -> typed.kind().ctorName() + "(" + typed.length() + ")";
            case JsMap map -> (map.isWeak() ? "WeakMap(" : "Map(") + map.size() + ")";
            case JsSet set -> (set.isWeak() ? "WeakSet(" : "Set(") + set.size() + ")";
            case JsPromise promise -> "Promise {<" + promise.getState().name().toLowerCase(Locale.ROOT) + ">}";
            case JsFunction function -> "ƒ " + nameOr(function.getName()) + "()";
            case JsNativeFunction function -> "ƒ " + nameOr(function.getName()) + "() [native]";
            case JsClass klass -> "class " + nameOr(klass.getName());
            case JsProxy ignored -> "Proxy";
            case JsGenerator ignored -> "Generator";
            case JsAsyncGenerator ignored -> "AsyncGenerator";
            case JsGlobalObject ignored -> "globalThis";
            case JsArrayBuffer ignored -> "ArrayBuffer";
            case JsDataView ignored -> "DataView";
            case JsObject object -> objectText(object);
            default -> JsCoercion.describe(value);
        });
    }

    static String type(JsValue value) {
        return switch (value) {
            case null -> "uninitialized";
            case JsUndefined ignored -> "undefined";
            case JsNull ignored -> "null";
            case JsArray ignored -> "Array";
            case JsMap map -> map.isWeak() ? "WeakMap" : "Map";
            case JsSet set -> set.isWeak() ? "WeakSet" : "Set";
            case JsPromise ignored -> "Promise";
            case JsProxy ignored -> "Proxy";
            case JsTypedArray typed -> typed.kind().ctorName();
            case JsObject object when object.isErrorData() -> "Error";
            case JsObject object when object.getKlass() != null -> nameOr(object.getKlass().getName());
            default -> JsCoercion.typeOf(value);
        };
    }

    static boolean expandable(JsValue value) {
        return switch (value) {
            case null -> false;
            case JsProxy ignored -> true;
            case JsMap ignored -> true;
            case JsSet ignored -> true;
            case JsPromise ignored -> true;
            case JsArray ignored -> true;
            case JsArguments ignored -> true;
            case JsTypedArray ignored -> true;
            default -> value.ownProperties() != null;
        };
    }

    private static String objectText(JsObject object) {
        if (object.isErrorData()) {
            final var error = ErrorDescription.ofValue(object);
            return error.message().isEmpty() ? error.name() : error.name() + ": " + error.message();
        }
        final var primitive = object.getPrimitive();
        if (primitive != null) {
            return type(object) + " {" + text(primitive) + "}";
        }
        final var klass = object.getKlass();
        return klass == null ? "Object" : nameOr(klass.getName());
    }

    private static String nameOr(String name) {
        return name == null || name.isEmpty() ? "(anonymous)" : name;
    }

    private static String quoted(String raw) {
        final var builder = new StringBuilder(Math.min(raw.length(), DebugLimits.PREVIEW_MAX_CHARS) + 2).append('"');
        for (var i = 0; i < raw.length() && builder.length() <= DebugLimits.PREVIEW_MAX_CHARS; i++) {
            final var c = raw.charAt(i);
            switch (c) {
                case '"' -> builder.append("\\\"");
                case '\\' -> builder.append("\\\\");
                case '\n' -> builder.append("\\n");
                case '\r' -> builder.append("\\r");
                case '\t' -> builder.append("\\t");
                default -> builder.append(c);
            }
        }
        return builder.append('"').toString();
    }

    private static String cut(String text) {
        return text.length() > DebugLimits.PREVIEW_MAX_CHARS
                ? text.substring(0, DebugLimits.PREVIEW_MAX_CHARS) + ELLIPSIS
                : text;
    }
}
