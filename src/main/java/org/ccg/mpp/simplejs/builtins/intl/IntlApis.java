package org.ccg.mpp.simplejs.builtins.intl;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class IntlApis {
    private final InterpreterOps ops;
    private final Intrinsics intrinsics;
    private final JsSymbol fallback = new JsSymbol("IntlLegacyConstructedSymbol");

    public IntlApis(InterpreterOps ops, Intrinsics intrinsics) {
        this.ops = ops;
        this.intrinsics = intrinsics;
    }

    public JsObject namespace() {
        final var intl = new JsObject();
        intl.setSymbol(JsSymbol.TO_STRING_TAG, new JsString("Intl"));
        intl.setSymbolFlags(JsSymbol.TO_STRING_TAG, JsObject.PropertyFlags.TAG);
        define(intl, "getCanonicalLocales",
                function("getCanonicalLocales", args -> strings(LocaleMatcher.canonicalizeList(arg(args, 0), ops))));
        define(intl, "supportedValuesOf",
                function("supportedValuesOf", args -> strings(supportedValues(JsCoercion.toStr(arg(args, 0), ops)))));
        define(intl, "Collator", collator().constructor());
        define(intl, "DateTimeFormat", dateTimeFormat().constructor());
        define(intl, "ListFormat", listFormat().constructor());
        define(intl, "NumberFormat", numberFormat().constructor());
        define(intl, "PluralRules", pluralRules().constructor());
        define(intl, "RelativeTimeFormat", relativeTimeFormat().constructor());
        return intl;
    }

    private static void define(JsObject target, String name, JsValue value) {
        target.defineValue(name, value);
        target.setFlags(name, JsObject.PropertyFlags.HIDDEN);
    }

    private static JsNativeFunction function(String name, Function<List<JsValue>, JsValue> body) {
        return IntlClass.bound(name, 1, (_, args) -> body.apply(args));
    }

    private JsObject objectProto() {
        return intrinsics.proto(Proto.OBJECT);
    }

    private <S> IntlClass<S> withSupportedLocales(IntlClass<S> type) {
        return type.supportedLocalesOf((_, args) -> {
            final var requested = LocaleMatcher.canonicalizeList(arg(args, 0), ops);
            IntlOptions.coerce(arg(args, 1), ops).string("localeMatcher", LocaleMatcher.MATCHERS, "best fit");
            return strings(LocaleMatcher.supported(requested));
        });
    }

    private IntlClass<CollatorState> collator() {
        return withSupportedLocales(new IntlClass<>("Collator", 0, false, CollatorState.class, objectProto(), ops,
                args -> CollatorState.create(arg(args, 0), arg(args, 1), ops)).getter("compare", (state, _) -> {
                    if (state.getBoundCompare() == null) {
                        state.setBoundCompare(IntlClass.bound("", 2, (_, args) -> new JsNumber(state
                                .compare(JsCoercion.toStr(arg(args, 0), ops), JsCoercion.toStr(arg(args, 1), ops)))));
                    }
                    return state.getBoundCompare();
                }).method("resolvedOptions", 0, (state, _) -> plain(state.resolvedOptions())));
    }

    private IntlClass<NumberFormatState> numberFormat() {
        return withSupportedLocales(new IntlClass<>("NumberFormat", 0, false, NumberFormatState.class, objectProto(),
                ops, args -> NumberFormatState.create(arg(args, 0), arg(args, 1), ops)).legacyFallback(fallback)
                .getter("format", (state, _) -> {
                    if (state.getBoundFormat() == null) {
                        state.setBoundFormat(IntlClass.bound("", 1,
                                (_, args) -> new JsString(state.format(IntlNumber.of(arg(args, 0), ops)))));
                    }
                    return state.getBoundFormat();
                })
                .method("formatToParts", 1,
                        (state, args) -> parts(state.formatToParts(IntlNumber.of(arg(args, 0), ops))))
                .method("formatRange", 2, (state, args) -> new JsString(Part.join(numberRange(state, args))))
                .method("formatRangeToParts", 2, (state, args) -> parts(numberRange(state, args)))
                .method("resolvedOptions", 0, (state, _) -> plain(state.resolvedOptions())));
    }

    private List<Part> numberRange(NumberFormatState state, List<JsValue> args) {
        if (arg(args, 0) instanceof JsUndefined || arg(args, 1) instanceof JsUndefined) {
            throw new TypeErrorException("start and end must both be defined");
        }
        final var start = IntlNumber.of(arg(args, 0), ops);
        final var end = IntlNumber.of(arg(args, 1), ops);
        return state.formatRange(start, end);
    }

    private IntlClass<DateTimeFormatState> dateTimeFormat() {
        return withSupportedLocales(new IntlClass<>("DateTimeFormat", 0, false, DateTimeFormatState.class,
                objectProto(), ops, args -> DateTimeFormatState.create(arg(args, 0), arg(args, 1), "any", "date", ops))
                .legacyFallback(fallback).getter("format", (state, _) -> {
                    if (state.getBoundFormat() == null) {
                        state.setBoundFormat(IntlClass.bound("", 1,
                                (_, args) -> new JsString(Part.join(state.renderer().partsFor(arg(args, 0), ops)))));
                    }
                    return state.getBoundFormat();
                }).method("formatToParts", 1, (state, args) -> parts(state.renderer().partsFor(arg(args, 0), ops)))
                .method("formatRange", 2,
                        (state, args) -> new JsString(
                                Part.join(state.renderer().range(arg(args, 0), arg(args, 1), ops))))
                .method("formatRangeToParts", 2,
                        (state, args) -> parts(state.renderer().range(arg(args, 0), arg(args, 1), ops)))
                .method("resolvedOptions", 0, (state, _) -> plain(state.resolvedOptions())));
    }

    private IntlClass<PluralRulesState> pluralRules() {
        return withSupportedLocales(new IntlClass<>("PluralRules", 0, true, PluralRulesState.class, objectProto(), ops,
                args -> PluralRulesState.create(arg(args, 0), arg(args, 1), ops))
                .method("select", 1,
                        (state, args) -> new JsString(state.select(JsCoercion.toNumber(arg(args, 0), ops))))
                .method("selectRange", 2, (state, args) -> {
                    if (arg(args, 0) instanceof JsUndefined || arg(args, 1) instanceof JsUndefined) {
                        throw new TypeErrorException("start and end must both be defined");
                    }
                    return new JsString(state.selectRange(JsCoercion.toNumber(arg(args, 0), ops),
                            JsCoercion.toNumber(arg(args, 1), ops)));
                }).method("resolvedOptions", 0, (state, _) -> plain(state.resolvedOptions())));
    }

    private IntlClass<RelativeTimeFormatState> relativeTimeFormat() {
        return withSupportedLocales(new IntlClass<>("RelativeTimeFormat", 0, true, RelativeTimeFormatState.class,
                objectProto(), ops, args -> RelativeTimeFormatState.create(arg(args, 0), arg(args, 1), ops))
                .method("format", 2, (state, args) -> {
                    final var text = new StringBuilder();
                    relativeParts(state, args).forEach(part -> text.append(part.part().value()));
                    return new JsString(text.toString());
                }).method("formatToParts", 2, (state, args) -> {
                    final var items = new ArrayList<JsValue>();
                    for (final var unitPart : relativeParts(state, args)) {
                        final var object = part(unitPart.part());
                        if (unitPart.unit() != null) {
                            object.defineValue("unit", new JsString(unitPart.unit()));
                        }
                        items.add(object);
                    }
                    return new JsArray(items);
                }).method("resolvedOptions", 0, (state, _) -> plain(state.resolvedOptions())));
    }

    private List<RelativeTimeFormatState.UnitPart> relativeParts(RelativeTimeFormatState state, List<JsValue> args) {
        final var value = JsCoercion.toNumber(arg(args, 0), ops);
        return state.parts(value, JsCoercion.toStr(arg(args, 1), ops));
    }

    private IntlClass<ListFormatState> listFormat() {
        return withSupportedLocales(new IntlClass<>("ListFormat", 0, true, ListFormatState.class, objectProto(), ops,
                args -> ListFormatState.create(arg(args, 0), arg(args, 1), ops))
                .method("format", 1,
                        (state, args) -> new JsString(Part.join(charged(state.parts(stringList(arg(args, 0)))))))
                .method("formatToParts", 1, (state, args) -> parts(charged(state.parts(stringList(arg(args, 0))))))
                .method("resolvedOptions", 0, (state, _) -> plain(state.resolvedOptions())));
    }

    private List<String> stringList(JsValue iterable) {
        final var items = new ArrayList<String>();
        if (iterable instanceof JsUndefined) {
            return items;
        }
        final var method = ops.getMember(iterable, JsSymbol.ITERATOR);
        if (!InterpreterUtils.isCallable(method)) {
            throw new TypeErrorException(JsCoercion.describe(iterable) + " is not iterable");
        }
        final var iterator = ops.call(method, iterable, List.of());
        if (!JsCoercion.isObject(iterator)) {
            throw new TypeErrorException("Result of the Symbol.iterator method is not an object");
        }
        final var next = ops.getMember(iterator, new JsString("next"));
        while (true) {
            final var result = ops.call(next, iterator, List.of());
            if (!JsCoercion.isObject(result)) {
                throw new TypeErrorException("Iterator result is not an object");
            }
            if (JsCoercion.toBoolean(ops.getMember(result, new JsString("done")))) {
                return items;
            }
            final var item = ops.getMember(result, new JsString("value"));
            if (!(item instanceof JsString text)) {
                final var close = ops.getMember(iterator, new JsString("return"));
                if (InterpreterUtils.isCallable(close)) {
                    ops.call(close, iterator, List.of());
                }
                throw new TypeErrorException(
                        "Iterable yielded " + JsCoercion.describe(item) + " which is not a string");
            }
            items.add(text.getValue());
            InterpreterOps.pace(ops, items.size());
        }
    }

    private static List<String> supportedValues(String key) {
        return switch (key) {
            case "calendar" -> List.of("gregory", "iso8601");
            case "collation" -> List.of();
            case "currency" ->
                Currency.getAvailableCurrencies().stream().map(Currency::getCurrencyCode).sorted().toList();
            case "numberingSystem" -> IntlData.numberingSystems().stream().sorted().toList();
            case "timeZone" -> DateTimeFormatState.canonicalZones();
            case "unit" -> NumberFormatState.SANCTIONED_UNITS.stream().sorted().toList();
            default -> throw new RangeErrorException("Invalid key : " + key);
        };
    }

    private List<Part> charged(List<Part> parts) {
        var chars = 0L;
        for (final var part : parts) {
            chars += part.value().length();
        }
        InterpreterOps.chargeChars(ops, chars);
        return parts;
    }

    private JsArray strings(List<String> values) {
        final var items = new ArrayList<JsValue>(values.size());
        values.forEach(value -> items.add(new JsString(value)));
        InterpreterOps.chargeElements(ops, items.size());
        return new JsArray(items);
    }

    private JsObject plain(Map<String, JsValue> properties) {
        final var object = new JsObject();
        object.setProto(objectProto());
        properties.forEach(object::defineValue);
        return object;
    }

    private JsObject part(Part part) {
        final var object = new JsObject();
        object.setProto(objectProto());
        object.defineValue("type", new JsString(part.type()));
        object.defineValue("value", new JsString(part.value()));
        if (part.source() != null) {
            object.defineValue("source", new JsString(part.source()));
        }
        return object;
    }

    private JsArray parts(List<Part> parts) {
        final var items = new ArrayList<JsValue>(parts.size());
        parts.forEach(part -> items.add(part(part)));
        InterpreterOps.chargeElements(ops, items.size());
        return new JsArray(items);
    }
}
