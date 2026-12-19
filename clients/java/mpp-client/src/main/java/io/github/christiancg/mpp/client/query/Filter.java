package io.github.christiancg.mpp.client.query;

public sealed interface Filter permits FieldFilter, RegexFilter, TextFilter, ConjunctionFilter, DistanceFilter,
        WithinFilter, NearestFilter, ScriptFilter {
}
