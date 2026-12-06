package org.ccg.mpp.simplejs.values;

import java.util.ArrayList;
import java.util.Collections;
import org.ccg.mpp.ejson.internal.NumberFormatter;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;

final class JsArrayLength {
    private final JsArray jsArray;

    JsArrayLength(JsArray jsArray) {
        this.jsArray = jsArray;
    }

    long length() {
        return jsArray.getLength();
    }

    boolean setLength(long newLength) {
        if (jsArray.hasFrozenFlag() || (jsArray.hasSealedFlag() && newLength != jsArray.getLength())) {
            return false;
        }
        if (!jsArray.getTable().isExtensible() && newLength > jsArray.getLength()) {
            return false;
        }
        if (!jsArray.getLengthFlags().writable()) {
            return false;
        }
        return truncateTo(newLength);
    }

    boolean truncateTo(long newLength) {
        if (newLength < jsArray.getLength()) {
            if (!removeWideTailDown(newLength)) {
                return false;
            }
            if (!removeSparseTailDown(newLength)) {
                return false;
            }
            if (!removeDenseTailDown(newLength)) {
                return false;
            }
        }
        jsArray.storeLength(newLength);
        if (jsArray.getLength() <= JsArray.MAX_DENSE_LENGTH) {
            padTo((int) jsArray.getLength());
        }
        return true;
    }

    boolean removeWideTailDown(long newLength) {
        final var wideKeys = new ArrayList<Long>();
        for (final var key : jsArray.getTable().keys()) {
            final var wide = InterpreterUtils.canonicalArrayIndexWide(key);
            if (wide != null && wide > Integer.MAX_VALUE) {
                wideKeys.add(wide);
            }
        }
        if (wideKeys.isEmpty()) {
            return true;
        }
        wideKeys.sort(Collections.reverseOrder());
        for (final var wideKey : wideKeys) {
            if (wideKey < newLength) {
                continue;
            }
            final var name = Long.toString(wideKey);
            if (!jsArray.getPropFlags(name).configurable()) {
                jsArray.storeLength(wideKey + 1L);
                return false;
            }
            jsArray.deleteProperty(name);
        }
        return true;
    }

    boolean removeSparseTailDown(long newLength) {
        if (jsArray.getSparseValues() == null || jsArray.getSparseValues().isEmpty()) {
            return true;
        }
        final var keys = new ArrayList<>(jsArray.getSparseValues().keySet());
        keys.sort(Collections.reverseOrder());
        for (final var key : keys) {
            if (key < newLength) {
                continue;
            }
            if (!jsArray.getIndexFlags(key).configurable()) {
                jsArray.storeLength(key + 1L);
                return false;
            }
            jsArray.getSparseValues().remove(key);
            jsArray.clearIndexAccessor(key);
            if (jsArray.getIndexFlags() != null) {
                jsArray.getIndexFlags().remove(key);
            }
        }
        return true;
    }

    boolean removeDenseTailDown(long newLength) {
        while (jsArray.denseElements().size() > newLength) {
            final var last = jsArray.denseElements().size() - 1;
            if (jsArray.ownsIndex(last) && !jsArray.getIndexFlags(last).configurable()) {
                jsArray.storeLength(jsArray.denseElements().size());
                return false;
            }
            jsArray.clearIndexAccessor(last);
            if (jsArray.getIndexFlags() != null) {
                jsArray.getIndexFlags().remove(last);
            }
            jsArray.denseElements().removeLast();
        }
        return true;
    }

    void setLengthWritable(boolean writable) {
        jsArray.setLengthFlags(new JsObject.PropertyFlags(writable, jsArray.getLengthFlags().enumerable(), false));
    }

    boolean defineLength(long newLength) {
        return truncateTo(newLength);
    }

    void padToIndex(int index) {
        padTo(index + 1);
    }

    void padTo(int denseLength) {
        while (jsArray.denseElements().size() < denseLength) {
            jsArray.denseElements().add(JsArray.HOLE);
        }
    }

    void defineLengthFrom(String key, PropertyDescriptor descriptor, InterpreterOps ops) {
        final var newLength = descriptor.value() == null ? null : requireArrayLength(descriptor.value(), ops);
        if (!jsArray.getLengthFlags().configurable() && Boolean.TRUE.equals(descriptor.configurable())) {
            throw OrdinaryProperties.redefineError(key);
        }
        if (!jsArray.getLengthFlags().configurable() && descriptor.enumerable() != null
                && descriptor.enumerable() != jsArray.getLengthFlags().enumerable()) {
            throw OrdinaryProperties.redefineError(key);
        }
        final var writable = descriptor.writableOr(jsArray.getLengthFlags().writable());
        if (newLength == null) {
            if (!jsArray.getLengthFlags().writable() && writable) {
                throw OrdinaryProperties.redefineError(key);
            }
            setLengthWritable(writable);
            return;
        }
        if (!jsArray.getLengthFlags().writable()
                && (Boolean.TRUE.equals(descriptor.writable()) || newLength != jsArray.getLength())) {
            throw OrdinaryProperties.redefineError(key);
        }
        jsArray.chargeDenseGrowth(ops, newLength);
        final var truncated = defineLength(newLength);
        setLengthWritable(writable);
        if (!truncated) {
            throw new TypeErrorException("Cannot redefine property: length");
        }
    }

    static long requireArrayLength(JsValue value, InterpreterOps ops) {
        final var newLen = NumberFormatter.toUint32(JsCoercion.toNumber(value, ops));
        final var numberLen = JsCoercion.toNumber(value, ops);
        if (newLen != numberLen) {
            throw new RangeErrorException("Invalid array length");
        }
        return newLen;
    }
}
