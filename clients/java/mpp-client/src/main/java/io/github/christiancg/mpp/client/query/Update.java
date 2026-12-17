package io.github.christiancg.mpp.client.query;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class Update {
    private static final Update EMPTY = new Update(List.of(), List.of());

    private final List<FieldAssignment> assignments;
    private final List<String> removals;

    private Update(List<FieldAssignment> assignments, List<String> removals) {
        this.assignments = assignments;
        this.removals = removals;
    }

    public static Update create() {
        return EMPTY;
    }

    public Update set(String field, Object value) {
        return with(value instanceof MidOperation operation
                ? new ComputedAssignment(field, operation)
                : new ValueAssignment(field, value));
    }

    public Update set(String field, MidOperation operation) {
        return set(field, (Object) operation);
    }

    public Update copy(String field, String fromField) {
        return with(new CopyAssignment(field, fromField));
    }

    public Update increment(String field, Number by) {
        return set(field, MidOps.sum(field, Objects.requireNonNull(by, "by")));
    }

    public Update unset(String... fields) {
        return new Update(assignments, joined(removals, List.of(fields)));
    }

    public List<FieldAssignment> assignments() {
        return assignments;
    }

    public List<String> removals() {
        return removals;
    }

    public boolean isEmpty() {
        return assignments.isEmpty() && removals.isEmpty();
    }

    private Update with(FieldAssignment assignment) {
        return new Update(joined(assignments, List.of(assignment)), removals);
    }

    private static <E> List<E> joined(List<E> first, List<E> second) {
        final var all = new ArrayList<>(first);
        all.addAll(second);
        return List.copyOf(all);
    }
}
