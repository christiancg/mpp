package org.ccg.mpp.ops;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import org.ccg.mpp.analyze.AnalyzeContext;
import org.ccg.mpp.analyze.AnalyzeResult;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.ccg.mpp.ops.req.agg.BaseAggregationStep;
import org.ccg.mpp.ops.req.agg.BaseOperator;
import org.ccg.mpp.ops.req.agg.operators.ConjunctionOperator;
import org.ccg.mpp.ops.req.agg.operators.CustomOperator;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.operators.ScriptOperator;
import org.ccg.mpp.ops.req.agg.step.DistinctAggregationStep;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.ccg.mpp.ops.req.agg.step.GroupByAggregationStep;
import org.ccg.mpp.ops.req.agg.step.JoinAggregationStep;
import org.ccg.mpp.ops.req.agg.step.ReduceAggregationStep;
import org.ccg.mpp.ops.req.agg.step.SortAggregationStep;

// The timing fields are left at zero here; MessageProcessor fills them in around the processing call.
public final class AnalyzeHelper {
    private static final Cache cache = IocContainer.get(Cache.class);

    private AnalyzeHelper() {
    }

    public static AnalyzeResult build(AggregateRequest request, AnalyzeContext context) {
        final var result = new AnalyzeResult();
        final var indexesUsed = new ArrayList<>(context.getIndexesUsed());
        indexesUsed.sort(String::compareTo);
        final var indexUsed = !indexesUsed.isEmpty();
        result.setIndexUsed(indexUsed);
        result.setIndexesUsed(indexesUsed);
        result.setDocumentsScanned(context.getDocumentsScanned());
        result.setLocksAcquired(new ArrayList<>(context.getLocksAcquired()));
        result.setScriptInvocations(context.getScriptInvocations());
        result.setScriptMillis(context.getScriptMillis());
        result.setSuggestions(buildSuggestions(request, indexUsed));
        return result;
    }

    private static List<String> buildSuggestions(AggregateRequest request, boolean indexUsed) {
        final var suggestions = new ArrayList<String>();
        final var steps = request.getAggregationSteps();
        if (steps == null) {
            return suggestions;
        }
        if (!indexUsed) {
            suggestions.add(noIndexSuggestion(request, steps));
        }
        for (var i = 0; i < steps.size(); i++) {
            if (steps.get(i) instanceof FilterAggregationStep filterStep
                    && containsScriptOperator(filterStep.getOperator())) {
                suggestions.add("FILTER step at step " + (i + 1)
                        + " uses a SCRIPT operator, which can never use an index; place it after an"
                        + " index-backed FILTER so the script only sees the narrowed set.");
            }
            if (steps.get(i) instanceof ReduceAggregationStep) {
                suggestions.add("REDUCE at step " + (i + 1)
                        + " consumes the whole upstream stream; place an index-backed FILTER before it,"
                        + " and note that a LIMIT after it applies to the single result document,"
                        + " not to its input.");
            }
            if (i > 0 && steps.get(i) instanceof FilterAggregationStep filterStep) {
                final var fields = new LinkedHashSet<String>();
                collectFilterFields(filterStep.getOperator(), fields);
                final var fieldLabel = fields.isEmpty() ? "" : " on field '" + String.join(", ", fields) + "'";
                suggestions.add("FILTER step" + fieldLabel + " at step " + (i + 1)
                        + " is not the first step; move it to the top of the pipeline so it can use an index"
                        + " and reduce documents scanned.");
            }
        }
        return suggestions;
    }

    private static String noIndexSuggestion(AggregateRequest request, List<BaseAggregationStep> steps) {
        final var missing = new LinkedHashSet<String>();
        final var existing = new LinkedHashSet<String>();
        for (final var step : steps) {
            final var collection = step instanceof JoinAggregationStep join
                    ? join.getJoinCollection()
                    : request.getCollectionName();
            for (final var field : candidateFields(step)) {
                (cache.isIndexMissing(request.getProjectName(), collection, field) ? missing : existing).add(field);
            }
        }
        final var unused = existing.isEmpty()
                ? ""
                : " It didn't use the existing index on: " + String.join(", ", existing) + ".";
        final var advice = missing.isEmpty()
                ? ""
                : " Consider creating an index on: " + String.join(", ", missing) + ".";
        return "No index was used for this query." + unused + advice;
    }

    private static boolean containsScriptOperator(BaseOperator operator) {
        if (operator instanceof ScriptOperator) {
            return true;
        }
        if (!(operator instanceof ConjunctionOperator conjunction) || conjunction.getOperators() == null) {
            return false;
        }
        for (var child : conjunction.getOperators()) {
            if (containsScriptOperator(child)) {
                return true;
            }
        }
        return false;
    }

    private static Collection<String> candidateFields(BaseAggregationStep step) {
        final var fields = new LinkedHashSet<String>();
        switch (step) {
            case FilterAggregationStep f -> collectFilterFields(f.getOperator(), fields);
            case SortAggregationStep s -> addIfPresent(fields, s.getFieldName());
            case GroupByAggregationStep g -> addIfPresent(fields, g.getFieldName());
            case JoinAggregationStep j -> addIfPresent(fields, j.getRemoteField());
            case DistinctAggregationStep d -> addIfPresent(fields, d.getFieldName());
            default -> {
            }
        }
        return fields;
    }

    private static void collectFilterFields(BaseOperator operator, Collection<String> fields) {
        if (operator instanceof FieldOperator fieldOperator) {
            addIfPresent(fields, fieldOperator.getField());
        } else if (operator instanceof CustomOperator customOperator) {
            addIfPresent(fields, customOperator.getField());
        } else if (operator instanceof ConjunctionOperator conjunctionOperator
                && conjunctionOperator.getOperators() != null) {
            for (var child : conjunctionOperator.getOperators()) {
                collectFilterFields(child, fields);
            }
        }
    }

    private static void addIfPresent(Collection<String> fields, String field) {
        if (field != null && !field.isBlank()) {
            fields.add(field);
        }
    }
}
