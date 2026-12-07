package org.ccg.mpp.simplejs.builtins.intl;

import java.util.List;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class IntlOptions {
    private final JsValue object;
    private final InterpreterOps ops;

    private IntlOptions(JsValue object, InterpreterOps ops) {
        this.object = object;
        this.ops = ops;
    }

    static IntlOptions coerce(JsValue options, InterpreterOps ops) {
        if (options == null || options instanceof JsUndefined) {
            return new IntlOptions(null, ops);
        }
        if (options instanceof JsNull) {
            throw new TypeErrorException("Cannot convert null to an options object");
        }
        return new IntlOptions(options, ops);
    }

    static IntlOptions object(JsValue options, InterpreterOps ops) {
        if (options == null || options instanceof JsUndefined) {
            return new IntlOptions(null, ops);
        }
        if (!JsCoercion.isObject(options)) {
            throw new TypeErrorException("Options must be an object");
        }
        return new IntlOptions(options, ops);
    }

    JsValue raw(String property) {
        return object == null ? JsUndefined.getInstance() : ops.getMember(object, new JsString(property));
    }

    String string(String property, List<String> allowed, String fallback) {
        final var value = raw(property);
        if (value instanceof JsUndefined) {
            return fallback;
        }
        final var text = JsCoercion.toStr(value, ops);
        if (allowed != null && !allowed.contains(text)) {
            throw new RangeErrorException("Value " + text + " out of range for Intl options property " + property);
        }
        return text;
    }

    Boolean bool(String property) {
        final var value = raw(property);
        return value instanceof JsUndefined ? null : JsCoercion.toBoolean(value);
    }

    Integer number(String property, int maximum, Integer fallback) {
        return defaultNumber(raw(property), property, 1, maximum, fallback);
    }

    Integer defaultNumber(JsValue value, String property, int minimum, int maximum, Integer fallback) {
        if (value instanceof JsUndefined) {
            return fallback;
        }
        final var number = JsCoercion.toNumber(value, ops);
        if (Double.isNaN(number) || number < minimum || number > maximum) {
            throw new RangeErrorException(property + " value is out of range.");
        }
        return (int) Math.floor(number);
    }

    String useGrouping(List<String> allowed, String truthy, String falsy, String fallback) {
        final var property = "useGrouping";
        final var value = raw(property);
        if (value instanceof JsUndefined) {
            return fallback;
        }
        if (value instanceof JsBoolean bool && bool.getValue()) {
            return truthy;
        }
        if (!JsCoercion.toBoolean(value)) {
            return falsy;
        }
        final var text = JsCoercion.toStr(value, ops);
        if ("true".equals(text) || "false".equals(text)) {
            return fallback;
        }
        if (!allowed.contains(text)) {
            throw new RangeErrorException("Value " + text + " out of range for Intl options property " + property);
        }
        return text;
    }
}
