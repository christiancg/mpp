package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.ccg.mpp.simplejs.builtins.ArrayBuiltins;
import org.ccg.mpp.simplejs.builtins.BigIntBuiltins;
import org.ccg.mpp.simplejs.builtins.DateBuiltins;
import org.ccg.mpp.simplejs.builtins.DbDateTimeBuiltins;
import org.ccg.mpp.simplejs.builtins.DbTimeBuiltins;
import org.ccg.mpp.simplejs.builtins.FunctionProtoBuiltins;
import org.ccg.mpp.simplejs.builtins.GeoBuiltins;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.MapBuiltins;
import org.ccg.mpp.simplejs.builtins.NumberBuiltins;
import org.ccg.mpp.simplejs.builtins.ObjectProtoBuiltins;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.builtins.RegexBuiltins;
import org.ccg.mpp.simplejs.builtins.SetBuiltins;
import org.ccg.mpp.simplejs.builtins.StringBuiltins;
import org.ccg.mpp.simplejs.builtins.SymbolBuiltins;
import org.ccg.mpp.simplejs.builtins.TypedArrayBuiltins;
import org.ccg.mpp.simplejs.builtins.VectorBuiltins;
import org.ccg.mpp.simplejs.builtins.typedarray.ArrayBufferBuiltins;
import org.ccg.mpp.simplejs.builtins.typedarray.DataViewBuiltins;
import org.ccg.mpp.simplejs.builtins.typedarray.TypedArrayIteration;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.RegexTranslator;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsBigInt;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsDate;
import org.ccg.mpp.simplejs.values.JsDbDateTime;
import org.ccg.mpp.simplejs.values.JsDbTime;
import org.ccg.mpp.simplejs.values.JsFunction;
import org.ccg.mpp.simplejs.values.JsGeo;
import org.ccg.mpp.simplejs.values.JsMap;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsSet;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;
import org.ccg.mpp.simplejs.values.JsVector;
import org.ccg.mpp.utils.GeoPoint;
import org.junit.jupiter.api.Test;

public class IntrinsicsPrototypeTest {

    private static boolean bool(String source) {
        return ((JsBoolean) Interpreter.run(source)).getValue();
    }

    private static double num(String source) {
        return ((JsNumber) Interpreter.run(source)).getValue();
    }

    private static Intrinsics intrinsics() {
        return new Intrinsics((fn, thisArg, args) -> ((JsNativeFunction) fn).invoke(thisArg, args), null,
                new org.ccg.mpp.simplejs.internal.EventLoop(), (_, _, _) -> JsUndefined.getInstance());
    }

    @Test
    public void test_proto_for_every_value_type() {
        final var realm = intrinsics();
        final var buffer = new JsArrayBuffer(8);
        final Map<JsValue, JsObject> expected = Map.ofEntries(Map.entry(new JsArray(), realm.proto(Proto.ARRAY)),
                Map.entry(new JsString("a"), realm.proto(Proto.STRING)),
                Map.entry(new JsNumber(1), realm.proto(Proto.NUMBER)),
                Map.entry(JsBoolean.of(true), realm.proto(Proto.BOOLEAN)),
                Map.entry(new JsBigInt(BigInteger.ONE), realm.proto(Proto.BIGINT)),
                Map.entry(new JsSymbol("s"), realm.proto(Proto.SYMBOL)),
                Map.entry(RegexTranslator.compile("a", ""), realm.proto(Proto.REGEXP)),
                Map.entry(new JsMap(false), realm.proto(Proto.MAP)),
                Map.entry(new JsSet(false), realm.proto(Proto.SET)), Map.entry(new JsDate(0), realm.proto(Proto.DATE)),
                Map.entry(buffer, realm.proto(Proto.ARRAY_BUFFER)),
                Map.entry(new JsDataView(buffer, 0, 8), realm.proto(Proto.DATA_VIEW)),
                Map.entry(new JsNativeFunction("f", (_, _) -> JsUndefined.getInstance()), realm.proto(Proto.FUNCTION)),
                Map.entry(new JsGeo(new GeoPoint(1, 2)), realm.proto(Proto.GEO)),
                Map.entry(new JsVector(new double[]{1, 2}), realm.proto(Proto.VECTOR)),
                Map.entry(new JsDbDateTime(LocalDateTime.of(2020, 1, 2, 3, 4, 5)), realm.proto(Proto.DB_DATE_TIME)),
                Map.entry(new JsDbTime(LocalTime.of(3, 4, 5)), realm.proto(Proto.DB_TIME)),
                Map.entry(new JsObject(), realm.proto(Proto.OBJECT)),
                Map.entry(JsUndefined.getInstance(), realm.proto(Proto.OBJECT)));
        for (final var entry : expected.entrySet()) {
            assertSame(entry.getValue(), realm.protoFor(entry.getKey()),
                    () -> entry.getKey().getClass().getSimpleName());
        }
        for (final var kind : JsTypedArray.Kind.values()) {
            assertSame(realm.typedArrayProto(kind), realm.protoFor(new JsTypedArray(kind, buffer, 0, 0)));
        }
    }

    // The real Function constructor does not exist yet when Intrinsics builds the function-kind constructors,
    // so their own [[Prototype]] starts unset and is wired later by linkFunctionKindConstructors.
    @Test
    public void test_link_function_kind_constructors_wires_own_prototype() {
        final var realm = intrinsics();
        final var asyncFn = new JsFunction("f", List.of(), null, false, false, true, false, null);
        final var generatorFn = new JsFunction("g", List.of(), null, false, false, false, true, null);
        final var asyncGeneratorFn = new JsFunction("ag", List.of(), null, false, false, true, true, null);
        final var asyncCtor = (JsNativeFunction) realm.protoFor(asyncFn).get("constructor");
        final var generatorCtor = (JsNativeFunction) realm.protoFor(generatorFn).get("constructor");
        final var asyncGeneratorCtor = (JsNativeFunction) realm.protoFor(asyncGeneratorFn).get("constructor");
        assertNull(asyncCtor.getOwnProto());
        assertNull(generatorCtor.getOwnProto());
        assertNull(asyncGeneratorCtor.getOwnProto());

        final var functionCtor = new JsNativeFunction("Function", (_, _) -> JsUndefined.getInstance());
        realm.linkFunctionKindConstructors(functionCtor);

        assertSame(functionCtor, asyncCtor.getOwnProto());
        assertSame(functionCtor, generatorCtor.getOwnProto());
        assertSame(functionCtor, asyncGeneratorCtor.getOwnProto());
    }

    @Test
    public void test_names_match_prototype_keys() {
        final var realm = intrinsics();
        assertKeys(realm.proto(Proto.ARRAY), ArrayBuiltins.NAMES);
        assertKeys(realm.proto(Proto.STRING),
                Stream.concat(StringBuiltins.NAMES.stream(), Stream.of("toString", "valueOf")).toList());
        assertKeys(realm.proto(Proto.NUMBER), NumberBuiltins.NAMES);
        assertKeys(realm.proto(Proto.BIGINT), BigIntBuiltins.NAMES);
        assertKeys(realm.proto(Proto.SYMBOL), SymbolBuiltins.NAMES, SymbolBuiltins.PROTO_ACCESSORS);
        assertKeys(realm.proto(Proto.REGEXP), RegexBuiltins.NAMES, RegexBuiltins.PROTO_ACCESSORS);
        assertKeys(realm.proto(Proto.DATE), DateBuiltins.NAMES);
        assertKeys(realm.proto(Proto.OBJECT), ObjectProtoBuiltins.NAMES, List.of("__proto__"));
        assertKeys(realm.proto(Proto.FUNCTION), FunctionProtoBuiltins.NAMES, List.of("caller", "arguments"));
        assertKeys(realm.proto(Proto.PROMISE), org.ccg.mpp.simplejs.builtins.PromiseBuiltins.PROTO_NAMES);
        assertKeys(realm.proto(Proto.ITERATOR), org.ccg.mpp.simplejs.builtins.GeneratorBuiltins.PROTO_NAMES);
        assertKeys(realm.proto(Proto.ASYNC_ITERATOR), org.ccg.mpp.simplejs.builtins.GeneratorBuiltins.PROTO_NAMES);
        assertKeys(realm.proto(Proto.ARRAY_BUFFER), TypedArrayBuiltins.BUFFER_NAMES,
                ArrayBufferBuiltins.bufferAccessorNames());
        assertKeys(realm.proto(Proto.DATA_VIEW), TypedArrayBuiltins.VIEW_NAMES, DataViewBuiltins.viewAccessorNames());
        assertKeys(realm.proto(Proto.MAP), MapBuiltins.NAMES, List.of("size"));
        assertKeys(realm.proto(Proto.SET), SetBuiltins.NAMES, List.of("size"));
        assertKeys(realm.proto(Proto.GEO), GeoBuiltins.NAMES, GeoBuiltins.FIELD_ACCESSORS);
        assertKeys(realm.proto(Proto.VECTOR), VectorBuiltins.NAMES, VectorBuiltins.FIELD_ACCESSORS);
        assertKeys(realm.proto(Proto.DB_DATE_TIME), DbDateTimeBuiltins.NAMES, DbDateTimeBuiltins.FIELD_ACCESSORS);
        assertKeys(realm.proto(Proto.DB_TIME), DbTimeBuiltins.NAMES, DbTimeBuiltins.FIELD_ACCESSORS);
    }

    private static void assertKeys(JsObject proto, List<String> names) {
        assertKeys(proto, names, List.of());
    }

    private static void assertKeys(JsObject proto, List<String> names, List<String> accessors) {
        for (final var name : names) {
            assertTrue(proto.has(name), () -> "prototype is missing " + name);
            assertFalse(proto.isEnumerable(name), () -> name + " must be non-enumerable");
            assertTrue(proto.getFlags(name).configurable(), () -> name + " must be configurable");
        }
        for (final var name : accessors) {
            assertNotNull(proto.getAccessorGetter(name), () -> "prototype is missing accessor " + name);
            assertFalse(proto.isEnumerable(name), () -> name + " must be non-enumerable");
            assertTrue(proto.getFlags(name).configurable(), () -> name + " must be configurable");
        }
        for (final var key : proto.keys()) {
            // String.prototype is itself a String wrapper, so it owns the exotic `length` of its
            assertTrue(
                    "constructor".equals(key) || "name".equals(key) || "message".equals(key) || "length".equals(key)
                            || names.contains(key) || accessors.contains(key),
                    () -> "prototype has an unlisted key " + key);
        }
    }

    @Test
    public void test_names_resolve_to_methods() {
        final var buffer = new JsArrayBuffer(8);
        for (final var name : ArrayBuiltins.NAMES) {
            assertNotNull(ArrayBuiltins.getMethod(new JsArray(), name, null, null), name);
        }
        for (final var name : StringBuiltins.NAMES) {
            assertNotNull(StringBuiltins.getMethod(new JsString("a"), name, null, null), name);
        }
        for (final var name : NumberBuiltins.NAMES) {
            assertNotNull(NumberBuiltins.getMethod(new JsNumber(1), name), name);
        }
        for (final var name : BigIntBuiltins.NAMES) {
            assertNotNull(BigIntBuiltins.getMethod(new JsBigInt(BigInteger.ONE), name), name);
        }
        for (final var name : SymbolBuiltins.NAMES) {
            assertNotNull(SymbolBuiltins.getMethod(new JsSymbol("s"), name), name);
        }
        for (final var name : RegexBuiltins.NAMES) {
            assertNotNull(RegexBuiltins.getMethod(RegexTranslator.compile("a", ""), name), name);
        }
        for (final var name : DateBuiltins.NAMES) {
            assertNotNull(DateBuiltins.getMethod(new JsDate(0), name, null), name);
        }
        for (final var name : ObjectProtoBuiltins.NAMES) {
            assertNotNull(ObjectProtoBuiltins.getMethod(new JsObject(), name, null, null), name);
        }
        for (final var name : FunctionProtoBuiltins.NAMES) {
            assertNotNull(FunctionProtoBuiltins.getMethod(new JsNativeFunction("f", (_, _) -> null), name, null, null),
                    name);
        }
        for (final var name : TypedArrayBuiltins.BUFFER_NAMES) {
            assertNotNull(ArrayBufferBuiltins.bufferMethod(buffer, name), name);
        }
        for (final var name : TypedArrayBuiltins.VIEW_NAMES) {
            assertNotNull(DataViewBuiltins.dataViewMethod(new JsDataView(buffer, 0, 8), name), name);
        }
        for (final var name : TypedArrayBuiltins.NAMES) {
            assertNotNull(TypedArrayIteration.getMethod(new JsTypedArray(JsTypedArray.Kind.INT8, buffer, 0, 0), name,
                    null, null), name);
        }
        for (final var name : MapBuiltins.NAMES) {
            assertNotNull(MapBuiltins.getMethod(new JsMap(false), name, null), name);
        }
        for (final var name : SetBuiltins.NAMES) {
            assertNotNull(SetBuiltins.getMethod(new JsSet(false), name, null, null), name);
        }
    }

    @Test
    public void test_prototype_chain_roots_at_object_proto() {
        final var realm = intrinsics();
        final List<JsObject> protos = List.of(realm.proto(Proto.ARRAY), realm.proto(Proto.STRING),
                realm.proto(Proto.NUMBER), realm.proto(Proto.BOOLEAN), realm.proto(Proto.BIGINT),
                realm.proto(Proto.SYMBOL), realm.proto(Proto.REGEXP), realm.proto(Proto.MAP), realm.proto(Proto.SET),
                realm.proto(Proto.DATE), realm.proto(Proto.PROMISE), realm.proto(Proto.ITERATOR),
                realm.proto(Proto.ASYNC_ITERATOR), realm.proto(Proto.ARRAY_BUFFER), realm.proto(Proto.DATA_VIEW),
                realm.proto(Proto.FUNCTION), realm.errorProto("TypeError"));
        for (final var proto : protos) {
            var current = (JsValue) proto;
            var depth = 0;
            while (current.getProto() != null && depth < 10) {
                current = current.getProto();
                depth++;
            }
            assertSame(realm.proto(Proto.OBJECT), current);
        }
        assertNull(realm.proto(Proto.OBJECT).getProto());
    }

    @Test
    public void test_error_prototypes() {
        final var realm = intrinsics();
        assertSame(realm.errorProto("Error"), realm.errorProto("TypeError").getProto());
        assertSame(realm.errorProto("Error"), realm.errorProto("NoSuchError"));
        final var error = realm.makeError("RangeError", "bad");
        assertSame(realm.errorProto("RangeError"), error.getProto());
        assertEquals("bad", ((JsString) error.get("message")).getValue());
        assertTrue(error.isErrorData());
    }

    @Test
    public void namespaceMembersAreNonEnumerable() {
        assertEquals(0, num("Object.keys(Math).length"));
        assertEquals(0, num("Object.keys(JSON).length"));
        assertEquals(0, num("Object.keys(Reflect).length"));
        assertEquals(0, num("Object.keys(console).length"));
        assertEquals(0, num("Object.keys(Iterator.prototype).length"));
        assertTrue(bool("Object.getOwnPropertyNames(Math).indexOf('PI') >= 0"));
        assertTrue(bool("Object.getOwnPropertyDescriptor(Math, 'PI').writable === false"));
        assertTrue(bool("Object.getOwnPropertyDescriptor(Math, 'floor').configurable === true"));
    }

    @Test
    public void toObjectBoxesPrimitivesOntoTheirPrototype() {
        final var realm = intrinsics();
        final var object = new JsObject();
        assertSame(object, realm.toObject(object));
        final Map<JsValue, JsObject> expected = Map.of(new JsString("ab"), realm.proto(Proto.STRING), new JsNumber(1),
                realm.proto(Proto.NUMBER), JsBoolean.TRUE, realm.proto(Proto.BOOLEAN), new JsBigInt(BigInteger.ONE),
                realm.proto(Proto.BIGINT), new JsSymbol("s"), realm.proto(Proto.SYMBOL));
        for (final var entry : expected.entrySet()) {
            final var wrapper = (JsObject) realm.toObject(entry.getKey());
            assertSame(entry.getKey(), wrapper.getPrimitive());
            assertSame(entry.getValue(), wrapper.getProto());
        }
        assertThrows(TypeErrorException.class, () -> realm.toObject(JsUndefined.getInstance()));
        assertNotSame(realm.toObject(new JsNumber(1)), realm.toObject(new JsNumber(1)));
    }

    @Test
    public void syncGeneratorResultObjectsLinkObjectPrototype() {
        assertTrue(bool("""
                function* g() { yield 1; }
                var it = g();
                Object.getPrototypeOf(it.next()) === Object.prototype
                """));
        assertTrue(bool("""
                function* g() { yield 1; }
                var it = g();
                Object.getPrototypeOf(it.return(2)) === Object.prototype
                """));
    }

    @Test
    public void generatorPrototypeOwnsItsConstructorBackLink() {
        assertTrue(bool("""
                function* g() {}
                var generatorPrototype = Object.getPrototypeOf(g.prototype);
                generatorPrototype.constructor === Object.getPrototypeOf(g)
                """));
        assertTrue(bool("""
                async function* g() {}
                var asyncGeneratorPrototype = Object.getPrototypeOf(g.prototype);
                asyncGeneratorPrototype.constructor === Object.getPrototypeOf(g)
                """));
        assertTrue(bool("""
                function* g() {}
                var d = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(g.prototype), 'constructor');
                d.writable === false && d.enumerable === false && d.configurable === true
                """));
    }
}
