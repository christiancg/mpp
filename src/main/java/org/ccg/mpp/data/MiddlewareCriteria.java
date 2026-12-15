package org.ccg.mpp.data;

import static org.ccg.mpp.data.JsonFieldReader.stringOrNull;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public record MiddlewareCriteria(List<String> methods, String pathPrefix, List<String> entrypoints,
        Set<MiddlewareTarget> targets, List<String> unknownTargets) {
    public static final MiddlewareCriteria ANY = new MiddlewareCriteria(List.of(), null, List.of(), Set.of());
    private static final String METHODS_FIELD = "methods";
    private static final String PATH_PREFIX_FIELD = "pathPrefix";
    private static final String ENTRYPOINTS_FIELD = "entrypoints";
    private static final String TARGETS_FIELD = "targets";
    private static final String ROOT = "/";

    public MiddlewareCriteria {
        methods = methods == null ? List.of() : List.copyOf(methods);
        entrypoints = entrypoints == null ? List.of() : List.copyOf(entrypoints);
        targets = targets == null ? Set.of() : Set.copyOf(targets);
        unknownTargets = unknownTargets == null ? List.of() : List.copyOf(unknownTargets);
    }

    public MiddlewareCriteria(List<String> methods, String pathPrefix, List<String> entrypoints,
            Set<MiddlewareTarget> targets) {
        this(methods, pathPrefix, entrypoints, targets, List.of());
    }

    public MiddlewareCriteria(List<String> methods, String pathPrefix, List<String> entrypoints) {
        this(methods, pathPrefix, entrypoints, Set.of());
    }

    public boolean holdsFor(RequestTarget target, Set<MiddlewareTarget> whenTargetsUnset) {
        final var kinds = targets.isEmpty() ? whenTargetsUnset : targets;
        return kinds.contains(target.kind()) && (methods.isEmpty() || methods.contains(target.method()))
                && (entrypoints.isEmpty()
                        || target.kind() == MiddlewareTarget.ENTRYPOINT && entrypoints.contains(target.name()))
                && prefixCovers(target.segments());
    }

    public boolean isUnconstrained() {
        return methods.isEmpty() && pathPrefix == null && entrypoints.isEmpty() && targets.isEmpty()
                && unknownTargets.isEmpty();
    }

    private boolean prefixCovers(List<String> segments) {
        if (pathPrefix() == null || ROOT.equals(pathPrefix())) {
            return true;
        }
        final var prefixSegments = RouteSegments.of(pathPrefix);
        return prefixSegments.size() <= segments.size()
                && segments.subList(0, prefixSegments.size()).equals(prefixSegments);
    }

    public static MiddlewareCriteria fromJsonObject(JsonObject object) {
        if (object == null) {
            return ANY;
        }
        final var targetNames = stringsOf(object, TARGETS_FIELD);
        return new MiddlewareCriteria(stringsOf(object, METHODS_FIELD), stringOrNull(object, PATH_PREFIX_FIELD),
                stringsOf(object, ENTRYPOINTS_FIELD), targetsOf(targetNames), unknownOf(targetNames));
    }

    public void writeTo(JsonObject json) {
        if (!methods.isEmpty()) {
            json.add(METHODS_FIELD, arrayOf(methods));
        }
        if (pathPrefix() != null) {
            json.add(PATH_PREFIX_FIELD, new JsonString(pathPrefix()));
        }
        if (!entrypoints.isEmpty()) {
            json.add(ENTRYPOINTS_FIELD, arrayOf(entrypoints));
        }
        if (!targets.isEmpty() || !unknownTargets.isEmpty()) {
            final var names = new ArrayList<String>();
            if (!targets.isEmpty()) {
                EnumSet.copyOf(targets).forEach(kind -> names.add(kind.name()));
            }
            names.addAll(unknownTargets);
            json.add(TARGETS_FIELD, arrayOf(names));
        }
    }

    private static Set<MiddlewareTarget> targetsOf(List<String> names) {
        final var kinds = EnumSet.noneOf(MiddlewareTarget.class);
        for (final var kind : MiddlewareTarget.values()) {
            if (names.contains(kind.name())) {
                kinds.add(kind);
            }
        }
        return kinds;
    }

    private static List<String> unknownOf(List<String> names) {
        return names.stream().filter(name -> !isTarget(name)).distinct().toList();
    }

    private static boolean isTarget(String name) {
        for (final var kind : MiddlewareTarget.values()) {
            if (kind.name().equals(name)) {
                return true;
            }
        }
        return false;
    }

    public JsonObject toJsonObject() {
        final var json = new JsonObject();
        writeTo(json);
        return json;
    }

    private static List<String> stringsOf(JsonObject object, String field) {
        final var value = object.get(field);
        if (value == null || !value.isJsonArray()) {
            return List.of();
        }
        final var result = new ArrayList<String>();
        for (final var element : value.asJsonArray()) {
            result.add(element.asJsonString().getValue());
        }
        return result;
    }

    private static JsonArray arrayOf(List<String> values) {
        final var array = new JsonArray();
        values.forEach(array::add);
        return array;
    }
}
