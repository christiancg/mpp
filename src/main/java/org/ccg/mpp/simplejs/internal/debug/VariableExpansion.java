package org.ccg.mpp.simplejs.internal.debug;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;
import org.ccg.mpp.simplejs.debug.DebugLimits;
import org.ccg.mpp.simplejs.debug.VariableView;
import org.ccg.mpp.simplejs.internal.Environment;
import org.ccg.mpp.simplejs.internal.EnvironmentInspection;
import org.ccg.mpp.simplejs.values.JsArguments;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsMap;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsProxy;
import org.ccg.mpp.simplejs.values.JsSet;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsValue;
import org.ccg.mpp.simplejs.values.PropertyTable;

final class VariableExpansion {
    static final String INDEXED = "indexed";
    static final String NAMED = "named";

    record ScopeHandle(Environment environment, JsValue thisValue) {
    }

    record MapEntryHandle(JsValue key, JsValue value) {
    }

    private record Child(String name, JsValue value, String accessor, MapEntryHandle entry) {
        static Child of(String name, JsValue value) {
            return new Child(name, value, null, null);
        }

        static Child accessor(String name, String label) {
            return new Child(name, null, label, null);
        }

        static Child entry(String name, MapEntryHandle entry) {
            return new Child(name, null, null, entry);
        }
    }

    private final ToIntFunction<Object> registry;

    VariableExpansion(ToIntFunction<Object> registry) {
        this.registry = registry;
    }

    VariableView view(String name, JsValue value) {
        final var reference = ValuePreview.expandable(value) ? registry.applyAsInt(value) : 0;
        return new VariableView(name, ValuePreview.text(value), ValuePreview.type(value), reference, 0,
                indexedCount(value));
    }

    List<VariableView> children(Object target, String filter, int start, int count) {
        final var listed = new ArrayList<Child>();
        if (!INDEXED.equals(filter)) {
            named(target, listed);
        }
        if (!NAMED.equals(filter)) {
            indexed(target, listed, INDEXED.equals(filter) ? start : 0,
                    INDEXED.equals(filter) ? count : DebugLimits.MAX_VARIABLES_PER_PAGE);
        }
        final var from = INDEXED.equals(filter) ? 0 : Math.max(0, start);
        final var limit = Math.min(count <= 0 ? DebugLimits.MAX_VARIABLES_PER_PAGE : count,
                DebugLimits.MAX_VARIABLES_PER_PAGE);
        final var views = new ArrayList<VariableView>();
        for (var i = from; i < listed.size() && views.size() < limit; i++) {
            views.add(render(listed.get(i)));
        }
        return views;
    }

    private VariableView render(Child child) {
        if (child.accessor() != null) {
            return new VariableView(child.name(), child.accessor(), "accessor", 0, 0, 0);
        }
        final var entry = child.entry();
        if (entry != null) {
            return new VariableView(child.name(),
                    ValuePreview.text(entry.key()) + " => " + ValuePreview.text(entry.value()), "entry",
                    registry.applyAsInt(entry), 2, 0);
        }
        if (child.value() == null) {
            return new VariableView(child.name(), ValuePreview.text(null), ValuePreview.type(null), 0, 0, 0);
        }
        return view(child.name(), child.value());
    }

    private static int indexedCount(JsValue value) {
        return switch (value) {
            case JsArray array -> (int) Math.min(Integer.MAX_VALUE, array.length());
            case JsArguments arguments -> arguments.length();
            case JsTypedArray typed -> typed.length();
            case JsMap map -> map.size();
            case JsSet set -> set.size();
            case null, default -> 0;
        };
    }

    private void named(Object target, List<Child> listed) {
        switch (target) {
            case ScopeHandle scope -> {
                if (scope.thisValue() != null) {
                    listed.add(Child.of("this", scope.thisValue()));
                }
                for (final var binding : EnvironmentInspection.bindingsOf(scope.environment())) {
                    listed.add(Child.of(binding.name(), binding.initialized() ? binding.value() : null));
                }
            }
            case MapEntryHandle entry -> {
                listed.add(Child.of("key", entry.key()));
                listed.add(Child.of("value", entry.value()));
            }
            case JsProxy proxy -> {
                listed.add(Child.of("[[Target]]", proxy.getTarget()));
                listed.add(Child.of("[[Handler]]", proxy.getHandler()));
            }
            case JsPromise promise -> {
                listed.add(Child.of("[[PromiseState]]", new JsString(promise.getState().name())));
                if (promise.getResult() != null) {
                    listed.add(Child.of("[[PromiseResult]]", promise.getResult()));
                }
            }
            case JsArray array -> {
                listed.add(Child.of("length", new JsNumber(array.length())));
                ownProperties(array, listed, true);
            }
            case JsMap map -> {
                listed.add(Child.of("size", new JsNumber(map.size())));
                ownProperties(map, listed, false);
            }
            case JsSet set -> {
                listed.add(Child.of("size", new JsNumber(set.size())));
                ownProperties(set, listed, false);
            }
            case JsValue value -> ownProperties(value, listed, false);
            default -> {
            }
        }
    }

    private static void ownProperties(JsValue value, List<Child> listed, boolean skipIndexes) {
        final var table = value.ownProperties();
        if (table != null) {
            for (final var key : table.keys()) {
                if (!skipIndexes || !isIndex(key)) {
                    listed.add(property(table, key));
                }
            }
            for (final var symbol : table.symbolKeys()) {
                listed.add(Child.of("[" + ValuePreview.text(symbol) + "]", table.getSymbol(symbol)));
            }
        }
        final var proto = value.getProto();
        if (proto != null) {
            listed.add(Child.of("[[Prototype]]", proto));
        }
    }

    private static Child property(PropertyTable table, String key) {
        final var getter = table.getAccessorGetter(key);
        final var setter = table.getAccessorSetter(key);
        if (getter != null || setter != null) {
            final var label = getter != null && setter != null ? "get/set" : getter != null ? "get" : "set";
            return Child.accessor(key, label);
        }
        return Child.of(key, table.get(key));
    }

    private static boolean isIndex(String key) {
        if (key.isEmpty() || key.length() > 10) {
            return false;
        }
        for (var i = 0; i < key.length(); i++) {
            if (!Character.isDigit(key.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private void indexed(Object target, List<Child> listed, int start, int count) {
        final var size = target instanceof JsValue value ? indexedCount(value) : 0;
        final var end = (int) Math.min(size,
                (long) Math.max(0, start) + Math.clamp(count, 0, DebugLimits.MAX_VARIABLES_PER_PAGE));
        switch (target) {
            case JsArray array -> {
                for (var i = Math.max(0, start); i < end; i++) {
                    listed.add(arrayElement(array, i));
                }
            }
            case JsArguments arguments -> {
                for (var i = Math.max(0, start); i < end; i++) {
                    listed.add(Child.of(Integer.toString(i), arguments.get(i)));
                }
            }
            case JsTypedArray typed -> {
                for (var i = Math.max(0, start); i < end; i++) {
                    listed.add(Child.of(Integer.toString(i), typed.getElement(i)));
                }
            }
            case JsMap map -> {
                var i = 0;
                for (final var entry : map.entries()) {
                    if (i >= start && i < end) {
                        listed.add(Child.entry(Integer.toString(i), new MapEntryHandle(entry.key(), entry.value())));
                    }
                    i++;
                }
            }
            case JsSet set -> {
                var i = 0;
                for (final var element : set.values()) {
                    if (i >= start && i < end) {
                        listed.add(Child.of(Integer.toString(i), element));
                    }
                    i++;
                }
            }
            default -> {
            }
        }
    }

    private static Child arrayElement(JsArray array, int index) {
        final var name = Integer.toString(index);
        if (array.hasIndexAccessor(index)) {
            return Child.accessor(name, "get");
        }
        if (array.isHole(index)) {
            return Child.accessor(name, "<empty>");
        }
        return Child.of(name, array.get(index));
    }
}
