package org.ccg.mpp.ops;

import java.util.List;
import java.util.Set;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.custom_types.JsonGeo;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.req.FieldAssignment;
import org.ccg.mpp.utils.FieldPath;
import org.ccg.mpp.utils.FieldPathMemo;
import org.ccg.mpp.utils.JsonUtils;

final class FieldChange implements DocumentChange {
    private final List<FieldAssignment> set;
    private final List<FieldPath> unset;
    private final FieldPathMemo paths = new FieldPathMemo();

    FieldChange(List<FieldAssignment> set, List<String> unset) {
        this.set = set;
        this.unset = unset.stream().map(FieldPath::of).toList();
    }

    @Override
    public JsonObject apply(JsonObject stored, PipelineContext context) {
        final var scope = new MidOperatorScope(context, new MapResultBudget(context), Set.of(), paths);
        final var changed = stored.deepCopy();
        for (final var field : unset) {
            field.remove(changed);
        }
        for (final var assignment : set) {
            try {
                assign(assignment, stored, changed, scope);
            } catch (UpdateRefusedException refused) {
                throw refused.forField(idOf(stored), assignment.fieldName());
            }
        }
        refuseUnstorable(changed);
        return changed;
    }

    private void assign(FieldAssignment assignment, JsonObject stored, JsonObject changed, MidOperatorScope scope) {
        final var value = valueOf(assignment, stored, scope);
        if (value == null) {
            return;
        }
        final var target = paths.of(assignment.fieldName());
        refuseUnderNonObject(target, stored);
        target.set(changed, value);
    }

    private JsonBaseElement valueOf(FieldAssignment assignment, JsonObject stored, MidOperatorScope scope) {
        return switch (assignment) {
            case FieldAssignment.Literal literal -> literal.value().deepCopy();
            case FieldAssignment.FromField copy -> copied(copy.source(), stored);
            case FieldAssignment.Computed computed ->
                MidOperatorValues.valueOf(computed.operator(), stored, scope, NumericOperands.STRICT);
            case FieldAssignment.Ambiguous ambiguous ->
                throw new IllegalStateException("Unvalidated assignment to " + ambiguous.fieldName());
        };
    }

    private JsonBaseElement copied(String source, JsonObject stored) {
        final var value = paths.of(source).resolve(stored);
        if (value == null) {
            throw new UpdateRefusedException("the document has no field " + source);
        }
        return value.deepCopy();
    }

    private static void refuseUnderNonObject(FieldPath target, JsonObject stored) {
        final var segments = target.segments();
        var parent = stored;
        for (var i = 0; i < segments.size() - 1; i++) {
            final var child = parent.get(segments.get(i));
            if (child == null || child.isJsonNull()) {
                return;
            }
            if (!child.isJsonObject()) {
                throw new UpdateRefusedException(String.join(".", segments.subList(0, i + 1)) + " is not an object");
            }
            parent = child.asJsonObject();
        }
    }

    private static void refuseUnstorable(JsonObject changed) {
        if (JsonUtils.nestingExceeds(changed, Globals.MAX_REQUEST_NESTING_DEPTH)) {
            throw new UpdateRefusedException(
                    "the result nests deeper than " + Globals.MAX_REQUEST_NESTING_DEPTH + " levels")
                    .forDocument(idOf(changed));
        }
        if (JsonGeo.containsNonFinitePoint(changed)) {
            throw new UpdateRefusedException("the result holds a #geo value that is not finite")
                    .forDocument(idOf(changed));
        }
    }

    private static String idOf(JsonObject document) {
        return document.get(Globals.PK_FIELD).asJsonString().getValue();
    }
}
