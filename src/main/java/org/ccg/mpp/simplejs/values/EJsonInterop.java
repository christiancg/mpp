package org.ccg.mpp.simplejs.values;

import static org.ccg.mpp.simplejs.values.JsLimits.MAX_SAFE_INTEGER_BIG;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.ejson.custom_types.CustomTypeFactory;
import org.ccg.mpp.ejson.custom_types.JsonDateTime;
import org.ccg.mpp.ejson.custom_types.JsonGeo;
import org.ccg.mpp.ejson.custom_types.JsonTime;
import org.ccg.mpp.ejson.custom_types.JsonVector;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonBytes;
import org.ccg.mpp.ejson.elements.JsonCustom;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ejson.exceptions.BadImplementationCustomTypeException;
import org.ccg.mpp.ejson.exceptions.NonRegisteredCustomTypeException;
import org.ccg.mpp.ejson.internal.KeyTable;
import org.ccg.mpp.ejson.internal.NumberFormatter;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.JsonBuiltins;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;

public final class EJsonInterop {
    private static final long BYTES_PER_ELEMENT = 32L;
    private static final long BYTES_PER_CHAR = 2L;
    private static final long BYTES_PER_NUMBER = 8L;
    private static final long BYTES_PER_LITERAL = 4L;
    private static final int MAX_CONVERSION_DEPTH = 256;

    private EJsonInterop() {
    }

    public static JsonBaseElement toEjson(JsValue value) {
        return convert(value, new Conversion(false, new IdentityHashMap<>(), null, null), "");
    }

    public static JsonBaseElement toHostEjson(JsValue value) {
        return toHostEjson(value, null);
    }

    public static JsonBaseElement toHostEjson(JsValue value, InterpreterOps ops) {
        final var converted = convert(value, new Conversion(true, new IdentityHashMap<>(), ops, null), "");
        InterpreterOps.release(ops, nodeCount(converted) * InterpreterOps.BYTES_PER_ELEMENT);
        return converted;
    }

    public static JsonBaseElement toHostEjsonKeepingBytes(JsValue value, InterpreterOps ops) {
        final var converted = convert(value,
                new Conversion(true, new IdentityHashMap<>(), ops, null, new Depth(), true), "");
        InterpreterOps.release(ops, nodeCount(converted) * InterpreterOps.BYTES_PER_ELEMENT);
        return converted;
    }

    public static JsonBaseElement toHostPayloadKeepingBytes(JsValue value, InterpreterOps ops) {
        return payload(value, ops, true);
    }

    public static JsonBaseElement toHostPayload(JsValue value, InterpreterOps ops) {
        return payload(value, ops, false);
    }

    private static JsonBaseElement payload(JsValue value, InterpreterOps ops, boolean keepsBytes) {
        final var tally = new CharTally();
        final var converted = convert(value,
                new Conversion(true, new IdentityHashMap<>(), ops, tally, new Depth(), keepsBytes), "");
        InterpreterOps.release(ops, nodeCount(converted) * InterpreterOps.BYTES_PER_ELEMENT
                + tally.chars * InterpreterOps.STRING_BYTES_PER_CHAR);
        return converted;
    }

    public static long nodeCount(JsonBaseElement element) {
        return switch (element) {
            case null -> 0L;
            case JsonArray array -> 1L + array.asList().stream().mapToLong(EJsonInterop::nodeCount).sum();
            case JsonObject object ->
                1L + object.entrySet().stream().mapToLong(entry -> nodeCount(entry.getValue())).sum();
            default -> 1L;
        };
    }

    private record Conversion(boolean hostMode, Map<JsValue, Boolean> visited, InterpreterOps ops, CharTally tally,
            Depth depth, boolean keepsBytes) {
        Conversion(boolean hostMode, Map<JsValue, Boolean> visited, InterpreterOps ops, CharTally tally) {
            this(hostMode, visited, ops, tally, new Depth(), false);
        }

        void chargeChars(String text) {
            if (tally() != null) {
                InterpreterOps.chargeChars(ops, text.length());
                tally.chars += text.length();
            }
        }
    }

    private static final class CharTally {
        private long chars;
    }

    private static final class Depth {
        private int level;
    }

    private static JsonBaseElement convert(JsValue value, Conversion mode, String path) {
        InterpreterOps.chargeElements(mode.ops(), 1);
        if (++mode.depth().level > MAX_CONVERSION_DEPTH) {
            throw new RangeErrorException("Maximum nesting depth exceeded");
        }
        try {
            return convertValue(value, mode, path);
        } finally {
            mode.depth().level--;
        }
    }

    private static JsonBaseElement convertValue(JsValue value, Conversion mode, String path) {
        return switch (value) {
            case JsNumber n -> numberToEjson(n, mode, path);
            case JsBigInt bigInt -> bigIntToEjson(bigInt, mode, path);
            case JsString s -> stringToEjson(s.getValue(), mode, path);
            case JsBoolean b -> JsonBoolean.of(b.getValue());
            case JsNull ignored -> JsonNull.INSTANCE;
            case JsArray array -> arrayToEjson(array, mode, path);
            case JsObject wrapper when wrapper.getPrimitive() != null -> convert(wrapper.getPrimitive(), mode, path);
            case JsObject object -> objectToEjson(object, mode, path);
            case JsRegExp ignored -> new JsonObject();
            case JsDate date -> date.toISOString() == null ? JsonNull.INSTANCE : new JsonString(date.toISOString());
            case JsTemporalDuration duration -> new JsonString(duration.toString());
            case JsTemporalPlainTime time -> new JsonString(time.toString());
            case JsTemporalPlainDate date -> new JsonString(date.toString());
            case JsTemporalInstant instant -> new JsonString(instant.toString());
            case JsTemporalPlainYearMonth yearMonth -> new JsonString(yearMonth.toString());
            case JsTemporalPlainMonthDay monthDay -> new JsonString(monthDay.toString());
            case JsTemporalPlainDateTime dt -> new JsonString(dt.toString());
            case JsTemporalZonedDateTime zdt -> new JsonString(zdt.toString());
            case JsGeo geo -> geo.toJsonGeo();
            case JsVector vector -> vector.toJsonVector();
            case JsDbDateTime dateTime -> dateTime.toJsonDateTime();
            case JsDbTime time -> time.toJsonTime();
            case JsMap ignored -> new JsonObject();
            case JsSet ignored -> new JsonObject();
            case JsTypedArray typed -> typedArrayToEjson(typed, mode, path);
            case JsArrayBuffer ignored -> new JsonObject();
            case JsDataView ignored -> new JsonObject();
            case JsProxy proxy -> proxyToEjson(proxy, mode, path);
            default -> null;
        };
    }

    private static JsonBaseElement numberToEjson(JsNumber value, Conversion mode, String path) {
        final var asDouble = value.getValue();
        if (mode.hostMode() && !Double.isFinite(asDouble)) {
            throw new TypeErrorException("Cannot serialize" + at(path) + ": " + NumberFormatter.toJsString(asDouble)
                    + " is not a JSON number");
        }
        if (mode.hostMode() && asDouble == 0.0) {
            return new JsonNumber(0.0);
        }
        return new JsonNumber(asDouble);
    }

    private static JsonBaseElement stringToEjson(String value, Conversion mode, String path) {
        mode.chargeChars(value);
        final var asString = new JsonString(value);
        if (!mode.hostMode() || !JsonCustom.isJsonCustom(asString)) {
            return asString;
        }
        return readableCustom(asString, path);
    }

    private static JsonBaseElement readableCustom(JsonString customShaped, String path) {
        try {
            final var custom = CustomTypeFactory.getCustomTypeInstance(customShaped);
            if (custom instanceof JsonGeo geo && !geo.isFinitePoint()) {
                throw new TypeErrorException(
                        "Cannot serialize" + at(path) + ": a geo point needs finite latitude and longitude");
            }
            return custom;
        } catch (NonRegisteredCustomTypeException | BadImplementationCustomTypeException refused) {
            throw new TypeErrorException("Cannot serialize" + at(path) + ": " + refused.getMessage());
        }
    }

    private static void refuseUnreadableKey(String key, Conversion mode, String path) {
        final var asString = new JsonString(key);
        if (mode.hostMode() && JsonCustom.isJsonCustom(asString)) {
            readableCustom(asString, path);
        }
    }

    private static JsonBaseElement bigIntToEjson(JsBigInt value, Conversion mode, String path) {
        if (!mode.hostMode()) {
            throw new TypeErrorException("Do not know how to serialize a BigInt");
        }
        if (value.getValue().abs().compareTo(MAX_SAFE_INTEGER_BIG) > 0) {
            throw new TypeErrorException(
                    "Cannot serialize BigInt" + at(path) + ": value exceeds the exact integer range");
        }
        return new JsonNumber(value.getValue().doubleValue());
    }

    private static String at(String path) {
        return path.isEmpty() ? "" : " at '" + path + "'";
    }

    private static String memberPath(String path, String key) {
        return path.isEmpty() ? key : path + "." + key;
    }

    private static String indexPath(String path, int index) {
        return path + "[" + index + "]";
    }

    private static JsonBaseElement typedArrayToEjson(JsTypedArray typed, Conversion mode, String path) {
        if (mode.keepsBytes() && typed.kind() == JsTypedArray.Kind.UINT8) {
            return new JsonBytes(BufferBuiltins.bytes(typed).copy());
        }
        final var result = new JsonArray();
        for (var i = 0; i < typed.length(); i++) {
            final var converted = convert(typed.getElement(i), mode, indexPath(path, i));
            result.add(converted == null ? JsonNull.INSTANCE : converted);
        }
        return result;
    }

    private static JsonBaseElement arrayToEjson(JsArray array, Conversion mode, String path) {
        refuseUnstorableLength(array.length(), mode, path);
        guardCycle(array, mode.visited());
        final var result = new JsonArray();
        final var length = (int) array.length();
        for (var i = 0; i < length; i++) {
            final var converted = convert(elementOf(array, i, mode.ops()), mode, indexPath(path, i));
            result.add(converted == null ? JsonNull.INSTANCE : converted);
        }
        mode.visited().remove(array);
        return result;
    }

    private static JsValue elementOf(JsArray array, int index, InterpreterOps ops) {
        if (ops != null && array.hasIndexAccessor(index)) {
            return ops.getMember(array, new JsString(Integer.toString(index)));
        }
        return array.get(index);
    }

    private static void refuseUnstorableLength(long length, Conversion mode, String path) {
        if (mode.hostMode() && length > JsArray.MAX_DENSE_LENGTH) {
            throw new TypeErrorException("Cannot store an array of length " + length + at(path) + ": it exceeds "
                    + JsArray.MAX_DENSE_LENGTH + " elements");
        }
    }

    private static JsonBaseElement proxyToEjson(JsProxy proxy, Conversion mode, String path) {
        final var ops = mode.ops();
        if (ops == null || isCallable(proxy.getTarget())) {
            return convert(proxy.getTarget(), mode, path);
        }
        return JsonBuiltins.isArray(proxy)
                ? proxyArrayToEjson(proxy, mode, path, ops)
                : proxyObjectToEjson(proxy, mode, path, ops);
    }

    private static JsonBaseElement proxyArrayToEjson(JsProxy proxy, Conversion mode, String path, InterpreterOps ops) {
        final var length = (long) JsCoercion.toNumber(ops.getMember(proxy, new JsString("length")), ops);
        refuseUnstorableLength(length, mode, path);
        guardCycle(proxy, mode.visited());
        final var result = new JsonArray();
        for (var i = 0; i < (int) length; i++) {
            final var element = ops.getMember(proxy, new JsString(Integer.toString(i)));
            final var converted = convert(element, mode, indexPath(path, i));
            result.add(converted == null ? JsonNull.INSTANCE : converted);
        }
        mode.visited().remove(proxy);
        return result;
    }

    private static JsonBaseElement proxyObjectToEjson(JsProxy proxy, Conversion mode, String path, InterpreterOps ops) {
        guardCycle(proxy, mode.visited());
        final var result = new JsonObject();
        for (final var key : ops.ownKeys(proxy)) {
            if (!(key instanceof JsString name)) {
                continue;
            }
            refuseUnreadableKey(name.getValue(), mode, memberPath(path, name.getValue()));
            mode.chargeChars(name.getValue());
            final var converted = convert(ops.getMember(proxy, name), mode, memberPath(path, name.getValue()));
            if (converted != null) {
                result.add(KeyTable.canonical(name.getValue()), converted);
            }
        }
        mode.visited().remove(proxy);
        return result;
    }

    private static boolean isCallable(JsValue value) {
        return value instanceof JsFunction || value instanceof JsNativeFunction || value instanceof JsClass;
    }

    private static JsonBaseElement objectToEjson(JsObject object, Conversion mode, String path) {
        guardCycle(object, mode.visited());
        final var result = new JsonObject();
        for (final var key : object.keys()) {
            if (!object.isEnumerable(key)) {
                continue;
            }
            refuseUnreadableKey(key, mode, memberPath(path, key));
            mode.chargeChars(key);
            final var converted = convert(ownValue(object, key, mode.ops()), mode, memberPath(path, key));
            if (converted != null) {
                result.add(KeyTable.canonical(key), converted);
            }
        }
        mode.visited().remove(object);
        return result;
    }

    private static JsValue ownValue(JsObject object, String key, InterpreterOps ops) {
        if (ops != null && object.hasAccessor(key)) {
            return ops.getMember(object, new JsString(key));
        }
        return object.get(key);
    }

    private static void guardCycle(JsValue value, Map<JsValue, Boolean> visited) {
        if (visited.put(value, Boolean.TRUE) != null) {
            throw new TypeErrorException("Converting circular structure to JSON");
        }
    }

    public static long estimatedBytes(JsonBaseElement element) {
        if (element == null) {
            return 0;
        }
        if (element instanceof JsonCustom<?> custom) {
            return stringBytes(custom.getValue());
        }
        return switch (element.getJsonType()) {
            case NUMBER -> BYTES_PER_NUMBER;
            case BOOLEAN, NULL -> BYTES_PER_LITERAL;
            case STRING -> stringBytes(element.asJsonString().getValue());
            case ARRAY -> arrayBytes(element.asJsonArray());
            case OBJECT -> objectBytes(element.asJsonObject());
            default -> BYTES_PER_ELEMENT;
        };
    }

    private static long stringBytes(String value) {
        return BYTES_PER_ELEMENT + (value == null ? 0 : value.length() * BYTES_PER_CHAR);
    }

    private static long arrayBytes(JsonArray array) {
        var total = BYTES_PER_ELEMENT;
        for (final var element : array) {
            total += estimatedBytes(element);
        }
        return total;
    }

    private static long objectBytes(JsonObject object) {
        var total = BYTES_PER_ELEMENT;
        for (final var entry : object.entrySet()) {
            total += entry.getKey().length() * BYTES_PER_CHAR + estimatedBytes(entry.getValue());
        }
        return total;
    }

    public static JsValue fromEjson(JsonBaseElement element) {
        return fromEjson(element, (JsObject) null);
    }

    public static JsValue fromEjson(JsonBaseElement element, Intrinsics intrinsics) {
        return fromEjson(element, intrinsics == null ? null : intrinsics.proto(Proto.BUFFER));
    }

    private static JsValue fromEjson(JsonBaseElement element, JsObject bytesProto) {
        return switch (element) {
            case null -> JsNull.getInstance();
            case JsonCustom<?> custom -> customFromEjson(custom);
            case JsonBytes bytes -> bytesFromEjson(bytes, bytesProto);
            default -> fromPlainEjson(element, bytesProto);
        };
    }

    private static JsValue fromPlainEjson(JsonBaseElement element, JsObject bytesProto) {
        return switch (element.getJsonType()) {
            case NUMBER -> new JsNumber(element.asJsonNumber().doubleValue());
            case STRING -> new JsString(element.asJsonString().getValue());
            case BOOLEAN -> JsBoolean.of(element.asJsonBoolean().getValue());
            case NULL -> JsNull.getInstance();
            case ARRAY -> arrayFromEjson(element.asJsonArray(), bytesProto);
            case OBJECT -> objectFromEjson(element.asJsonObject(), bytesProto);
            default -> JsUndefined.getInstance();
        };
    }

    private static JsValue bytesFromEjson(JsonBytes element, JsObject bytesProto) {
        final var bytes = element.bytes();
        final var typed = new JsTypedArray(JsTypedArray.Kind.UINT8, new JsArrayBuffer(bytes), 0, bytes.length);
        typed.setProto(bytesProto);
        return typed;
    }

    private static JsValue customFromEjson(JsonCustom<?> element) {
        return switch (element.getCustomTypeName()) {
            case JsonGeo.CUSTOM_TYPE_NAME -> new JsGeo((JsonGeo) element);
            case JsonVector.CUSTOM_TYPE_NAME -> new JsVector((JsonVector) element);
            case JsonDateTime.CUSTOM_TYPE_NAME -> new JsDbDateTime((JsonDateTime) element);
            case JsonTime.CUSTOM_TYPE_NAME -> new JsDbTime((JsonTime) element);
            default -> new JsString(element.getValue());
        };
    }

    private static JsValue arrayFromEjson(JsonArray array, JsObject bytesProto) {
        final var result = new JsArray();
        for (final var element : array) {
            result.push(fromEjson(element, bytesProto));
        }
        return result;
    }

    public static JsValue viewOrValue(JsonBaseElement element) {
        return element instanceof JsonObject object ? viewOf(object, Set.of()) : fromEjson(element);
    }

    public static JsObject viewOf(JsonObject object, Set<String> eagerRoots) {
        final var result = new JsObject();
        final var table = result.ownProperties();
        for (final var entry : object.entrySet()) {
            final var key = entry.getKey();
            if (eagerRoots.contains(key)) {
                table.defineValue(key, fromEjson(entry.getValue()));
            } else {
                table.defineDeferred(key, entry.getValue());
            }
        }
        return result;
    }

    private static JsValue objectFromEjson(JsonObject object, JsObject bytesProto) {
        final var result = new JsObject();
        for (final var entry : object.entrySet()) {
            result.set(entry.getKey(), fromEjson(entry.getValue(), bytesProto));
        }
        return result;
    }
}
