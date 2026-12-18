package io.github.christiancg.mpp.client.query;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Objects;
import java.util.Optional;

public final class FieldCondition {
    private final String field;

    FieldCondition(String field) {
        this.field = Objects.requireNonNull(field, "field");
    }

    public Filter eq(Object value) {
        return of(FieldOperator.EQUALS, value);
    }

    public Filter ne(Object value) {
        return of(FieldOperator.NOT_EQUALS, value);
    }

    public Filter gt(Object value) {
        return of(FieldOperator.GREATER_THAN, value);
    }

    public Filter gte(Object value) {
        return of(FieldOperator.GREATER_THAN_EQUALS, value);
    }

    public Filter lt(Object value) {
        return of(FieldOperator.SMALLER_THAN, value);
    }

    public Filter lte(Object value) {
        return of(FieldOperator.SMALLER_THAN_EQUALS, value);
    }

    public Filter in(Object... values) {
        return in(Arrays.asList(values));
    }

    public Filter in(Collection<?> values) {
        return of(FieldOperator.IN, listOf(values));
    }

    public Filter notIn(Object... values) {
        return notIn(Arrays.asList(values));
    }

    public Filter notIn(Collection<?> values) {
        return of(FieldOperator.NOT_IN, listOf(values));
    }

    public Filter contains(Object value) {
        return of(FieldOperator.CONTAINS, value);
    }

    public Filter regex(String pattern) {
        return new RegexFilter(field, pattern, Optional.empty());
    }

    public Filter regex(String pattern, String flags) {
        return new RegexFilter(field, pattern, Optional.of(flags));
    }

    public Filter text(String query) {
        return new TextFilter(field, query, Optional.empty(), false);
    }

    public Filter text(String query, TextMatch match, boolean prefix) {
        return new TextFilter(field, query, Optional.of(match), prefix);
    }

    private Filter of(FieldOperator operator, Object value) {
        return new FieldFilter(operator, field, value);
    }

    @SuppressWarnings("Java9CollectionFactory")
    private static Object listOf(Collection<?> values) {
        return Collections.unmodifiableList(new ArrayList<>(values));
    }
}
