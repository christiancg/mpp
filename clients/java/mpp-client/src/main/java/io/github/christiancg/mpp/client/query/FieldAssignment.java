package io.github.christiancg.mpp.client.query;

public sealed interface FieldAssignment permits ValueAssignment, CopyAssignment, ComputedAssignment {
    String field();
}
