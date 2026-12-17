package org.ccg.mpp.ops;

import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.req.agg.mid_operators.MidOperationType;
import org.ccg.mpp.utils.FieldPath;

enum NumericOperands {
    SKIPPING {
        @Override
        Double fieldValue(MidOperationType type, FieldPath field, JsonObject source) {
            final var value = field.resolve(source);
            return value != null && value.isJsonNumber() ? value.asJsonNumber().doubleValue() : null;
        }

        @Override
        JsonBaseElement withoutValues(MidOperationType type) {
            return JsonNull.INSTANCE;
        }

        @Override
        JsonBaseElement resultOf(MidOperationType type, double result) {
            return Double.isFinite(result) ? new JsonNumber(result) : JsonNull.INSTANCE;
        }
    },
    STRICT {
        @Override
        Double fieldValue(MidOperationType type, FieldPath field, JsonObject source) {
            final var value = field.resolve(source);
            if (value == null) {
                return ignoresMissingFields(type) ? null : 0d;
            }
            if (!value.isJsonNumber()) {
                throw new UpdateRefusedException(field.text() + " is not a number");
            }
            return value.asJsonNumber().doubleValue();
        }

        @Override
        JsonBaseElement withoutValues(MidOperationType type) {
            throw new UpdateRefusedException("no operand of " + type + " has a value");
        }

        @Override
        JsonBaseElement resultOf(MidOperationType type, double result) {
            if (!Double.isFinite(result)) {
                throw new UpdateRefusedException("the result of " + type + " is not a finite number");
            }
            return new JsonNumber(result);
        }
    };

    abstract Double fieldValue(MidOperationType type, FieldPath field, JsonObject source);

    abstract JsonBaseElement withoutValues(MidOperationType type);

    abstract JsonBaseElement resultOf(MidOperationType type, double result);

    private static boolean ignoresMissingFields(MidOperationType type) {
        return type == MidOperationType.MIN || type == MidOperationType.MAX || type == MidOperationType.AVG;
    }
}
