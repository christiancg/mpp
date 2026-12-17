package org.ccg.mpp.ops;

import java.util.Collections;
import java.util.Set;
import java.util.function.Predicate;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.req.agg.step.map.AddFieldMapOperator;
import org.ccg.mpp.ops.req.agg.step.map.MapOperator;
import org.ccg.mpp.ops.req.agg.step.map.RemoveFieldMapOperator;
import org.ccg.mpp.utils.FieldPathMemo;
import org.ccg.mpp.utils.JsonUtils;

public final class MapOperatorHelper {
    private MapOperatorHelper() {
    }

    public static JsonObject processOperator(MapOperator operator, JsonObject toMap) {
        return processOperator(operator, toMap, null);
    }

    public static JsonObject processOperator(MapOperator operator, JsonObject toMap, PipelineContext context) {
        final var writtenRoots = JsonUtils.writeTreeOf(Collections.singletonList(operator.getFieldName())).roots();
        return processOperator(operator, toMap, conditionOf(operator, context, writtenRoots),
                new MidOperatorScope(context, new MapResultBudget(context), writtenRoots, new FieldPathMemo()));
    }

    static Predicate<JsonObject> conditionOf(MapOperator operator, PipelineContext context, Set<String> writtenRoots) {
        final var condition = operator.getCondition();
        return condition == null ? null : OperatorPredicate.of(condition, context, writtenRoots);
    }

    static JsonObject processOperator(MapOperator operator, JsonObject toMap, Predicate<JsonObject> condition,
            MidOperatorScope scope) {
        if (condition != null && !condition.test(toMap)) {
            return toMap;
        }
        return switch (operator.getType()) {
            case ADD_FIELD -> addField((AddFieldMapOperator) operator, toMap, scope);
            case REMOVE_FIELD -> removeField((RemoveFieldMapOperator) operator, toMap, scope.paths());
        };
    }

    private static JsonObject addField(AddFieldMapOperator operator, JsonObject toMap, MidOperatorScope scope) {
        final var value = MidOperatorValues.valueOf(operator.getOperator(), toMap, scope, NumericOperands.SKIPPING);
        if (value != null) {
            scope.paths().of(operator.getFieldName()).set(toMap, value);
        }
        return toMap;
    }

    private static JsonObject removeField(RemoveFieldMapOperator operator, JsonObject toMap, FieldPathMemo paths) {
        paths.of(operator.getFieldName()).remove(toMap);
        return toMap;
    }
}
