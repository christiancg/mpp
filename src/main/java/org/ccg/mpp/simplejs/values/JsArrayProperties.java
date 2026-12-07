package org.ccg.mpp.simplejs.values;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;

final class JsArrayProperties {
    private final JsArray jsArray;

    JsArrayProperties(JsArray jsArray) {
        this.jsArray = jsArray;
    }

    java.util.Set<String> namedPropertyKeys() {
        return jsArray.getTable().keys();
    }

    public List<JsValue> ownPropertyKeys() {
        final var keys = new ArrayList<JsValue>();
        for (var i = 0; i < jsArray.denseElements().size(); i++) {
            if (!jsArray.isHole(i)) {
                keys.add(new JsString(Integer.toString(i)));
            }
        }
        if (jsArray.getSparseValues() != null && !jsArray.getSparseValues().isEmpty()) {
            final var sparseKeys = new ArrayList<>(jsArray.getSparseValues().keySet());
            sparseKeys.sort(null);
            for (final var sparseKey : sparseKeys) {
                keys.add(new JsString(Integer.toString(sparseKey)));
            }
        }
        keys.add(new JsString("length"));
        for (final var key : jsArray.getTable().keys()) {
            keys.add(new JsString(key));
        }
        keys.addAll(jsArray.getTable().symbolKeys());
        return keys;
    }

    public PropertyDescriptor getOwnProperty(JsValue key) {
        if (key instanceof JsSymbol) {
            return jsArray.superGetOwnProperty(key);
        }
        final var name = OrdinaryProperties.keyName(key);
        if ("length".equals(name)) {
            return PropertyDescriptor.data(new JsNumber(jsArray.getLength()), jsArray.getLengthFlags());
        }
        final var index = InterpreterUtils.arrayIndex(name);
        if (index != null) {
            if (jsArray.hasIndexAccessor(index)) {
                return PropertyDescriptor.accessor(jsArray.getIndexAccessorGetter(index),
                        jsArray.getIndexAccessorSetter(index), jsArray.getIndexFlags(index));
            }
            return jsArray.isHole(index)
                    ? null
                    : PropertyDescriptor.data(jsArray.get(index), jsArray.getIndexFlags(index));
        }
        if (jsArray.hasPropAccessor(name)) {
            return PropertyDescriptor.accessor(jsArray.getPropAccessorGetter(name), jsArray.getPropAccessorSetter(name),
                    jsArray.getPropFlags(name));
        }
        return jsArray.getTable().has(name)
                ? PropertyDescriptor.data(jsArray.getTable().get(name), jsArray.getPropFlags(name))
                : null;
    }

    public boolean defineOwnProperty(JsValue key, PropertyDescriptor descriptor, InterpreterOps ops) {
        if (key instanceof JsSymbol) {
            return jsArray.superDefineOwnProperty(key, descriptor);
        }
        final var name = OrdinaryProperties.keyName(key);
        if ("length".equals(name)) {
            if (descriptor.isAccessorDescriptor()) {
                throw OrdinaryProperties.redefineError(name);
            }
            jsArray.getLengths().defineLengthFrom(name, descriptor, ops);
            return true;
        }
        final var wideIndex = InterpreterUtils.canonicalArrayIndexWide(name);
        if (wideIndex == null) {
            return jsArray.superDefineOwnProperty(key, descriptor);
        }
        if (wideIndex >= jsArray.getLength() && !jsArray.getLengthFlags().writable()) {
            throw new TypeErrorException("Cannot define property " + name + ", jsArray.length is not writable");
        }
        if (wideIndex <= Integer.MAX_VALUE) {
            jsArray.chargeDenseGrowth(ops, wideIndex + 1L);
            OrdinaryProperties.validateAndApply(indexSlot(wideIndex.intValue()), jsArray.getTable().isExtensible(),
                    name, descriptor);
        } else {
            jsArray.superDefineOwnProperty(key, descriptor);
        }
        if (wideIndex + 1 > jsArray.getLength()) {
            jsArray.storeLength(wideIndex + 1);
        }
        return true;
    }

    OrdinaryProperties.Slot indexSlot(int index) {
        return new OrdinaryProperties.Slot() {
            @Override
            public boolean exists() {
                return ownsIndex(index);
            }

            @Override
            public boolean hasAccessor() {
                return jsArray.hasIndexAccessor(index);
            }

            @Override
            public JsObject.PropertyFlags flags() {
                return jsArray.getIndexFlags(index);
            }

            @Override
            public void setFlags(JsObject.PropertyFlags flags) {
                jsArray.setIndexFlags(index, flags);
            }

            @Override
            public JsValue value() {
                return jsArray.get(index);
            }

            @Override
            public boolean hasValue() {
                return !jsArray.hasIndexAccessor(index) && !jsArray.isHole(index);
            }

            @Override
            public void defineValue(JsValue value) {
                jsArray.defineIndexValue(index, value);
            }

            @Override
            public void removeValue() {
                jsArray.defineIndexValue(index, JsUndefined.getInstance());
            }

            @Override
            public JsValue getter() {
                return jsArray.getIndexAccessorGetter(index);
            }

            @Override
            public JsValue setter() {
                return jsArray.getIndexAccessorSetter(index);
            }

            @Override
            public void defineAccessor(JsValue getter, JsValue setter) {
                jsArray.defineIndexAccessor(index, getter, setter);
            }

            @Override
            public void clearGetter() {
                if (jsArray.getIndexGetters() != null) {
                    jsArray.getIndexGetters().remove(index);
                }
            }

            @Override
            public void clearSetter() {
                if (jsArray.getIndexSetters() != null) {
                    jsArray.getIndexSetters().remove(index);
                }
            }

            @Override
            public void clearAccessor() {
                jsArray.clearIndexAccessor(index);
            }
        };
    }

    boolean ownsIndex(int index) {
        return (index < jsArray.getLength() && !jsArray.isHole(index)) || jsArray.hasIndexAccessor(index);
    }

    public boolean deleteOwnProperty(JsValue key) {
        if (key instanceof JsSymbol) {
            return jsArray.superDeleteOwnProperty(key);
        }
        final var name = OrdinaryProperties.keyName(key);
        if ("length".equals(name)) {
            return jsArray.getLengthFlags().configurable();
        }
        final var index = InterpreterUtils.arrayIndex(name);
        if (index != null) {
            if (jsArray.isHole(index)) {
                return true;
            }
            if (!jsArray.getIndexFlags(index).configurable()) {
                return false;
            }
            jsArray.clearIndexToHole(index);
            return true;
        }
        if (!jsArray.getTable().has(name) && !jsArray.getTable().hasAccessor(name)) {
            return true;
        }
        if (!jsArray.getPropFlags(name).configurable()) {
            return false;
        }
        return jsArray.deleteProperty(name);
    }
}
