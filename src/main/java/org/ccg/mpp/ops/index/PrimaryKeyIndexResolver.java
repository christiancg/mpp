package org.ccg.mpp.ops.index;

import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.ccg.mpp.analyze.ReadObserver;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.filter.StringMatcher;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;

public final class PrimaryKeyIndexResolver {
    private static final Cache cache = IocContainer.get(Cache.class);

    private PrimaryKeyIndexResolver() {
    }

    public static Set<String> resolve(FieldOperator operator, String projectName, String collName,
            ReadObserver observer) throws IOException {
        final var operand = operator.getValue();
        final var resolved = switch (operator.getFieldOperatorType()) {
            case EQUALS -> idsAmong(Collections.singletonList(operand), projectName, collName);
            case NOT_EQUALS -> isNotPlainString(operand)
                    ? null
                    : complementOf(idsAmong(List.of(operand), projectName, collName), projectName, collName);
            case IN -> idsIn(operand, projectName, collName);
            case NOT_IN -> complementOf(idsIn(operand, projectName, collName), projectName, collName);
            case CONTAINS -> idsContaining(operand, projectName, collName);
            case REGEX, TEXT -> idsMatching(StringMatcher.of(operator)::test, projectName, collName);
            case GREATER_THAN, GREATER_THAN_EQUALS, SMALLER_THAN, SMALLER_THAN_EQUALS -> null;
        };
        if (resolved != null) {
            observer.indexUsed(Globals.PK_FIELD, Cache.getCollectionIdentifier(projectName, collName));
        }
        return resolved;
    }

    public static Set<String> existingIds(Collection<JsonBaseElement> candidates, String projectName, String collName,
            ReadObserver observer) throws IOException {
        observer.indexUsed(Globals.PK_FIELD, Cache.getCollectionIdentifier(projectName, collName));
        return idsAmong(candidates, projectName, collName);
    }

    private static Set<String> idsIn(JsonBaseElement operand, String projectName, String collName) throws IOException {
        return operand instanceof JsonArray operands ? idsAmong(operands.asList(), projectName, collName) : Set.of();
    }

    private static Set<String> idsAmong(Collection<JsonBaseElement> candidates, String projectName, String collName)
            throws IOException {
        final var pkIndex = cache.getPkIndexAndLoadIfNecessary(projectName, collName);
        final var matched = new HashSet<String>();
        for (final var candidate : candidates) {
            if (isNotPlainString(candidate)) {
                continue;
            }
            final var id = candidate.asJsonString().getValue();
            if (Collections.binarySearch(pkIndex, id) >= 0) {
                matched.add(id);
            }
        }
        return matched;
    }

    private static Set<String> idsContaining(JsonBaseElement operand, String projectName, String collName)
            throws IOException {
        if (isNotPlainString(operand)) {
            return Set.of();
        }
        final var needle = operand.asJsonString().getValue();
        return idsMatching(id -> id.contains(needle), projectName, collName);
    }

    private static Set<String> idsMatching(Predicate<String> test, String projectName, String collName)
            throws IOException {
        final var matched = new HashSet<String>();
        for (final var entry : cache.getPkIndexAndLoadIfNecessary(projectName, collName)) {
            if (test.test(entry.getValue())) {
                matched.add(entry.getValue());
            }
        }
        return matched;
    }

    private static Set<String> complementOf(Set<String> matched, String projectName, String collName)
            throws IOException {
        final List<PkIndexEntry> pkIndex = cache.getPkIndexAndLoadIfNecessary(projectName, collName);
        final var complement = new HashSet<String>();
        for (final var entry : pkIndex) {
            if (!matched.contains(entry.getValue())) {
                complement.add(entry.getValue());
            }
        }
        return complement;
    }

    private static boolean isNotPlainString(JsonBaseElement element) {
        return !(element instanceof JsonString) || element.isJsonCustom();
    }
}
