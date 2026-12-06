package org.ccg.mpp.simplejs.internal;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.simplejs.values.JsValue;

public final class EnvironmentInspection {
    public record NamedBinding(String name, JsValue value, boolean initialized) {
    }

    private EnvironmentInspection() {
    }

    public static Environment parentOf(Environment environment) {
        return environment.parent();
    }

    public static boolean isFunctionScope(Environment environment) {
        return environment.isFunctionScope();
    }

    public static boolean isRoot(Environment environment) {
        return environment.parent() == null;
    }

    public static JsValue thisOf(Environment environment) {
        return environment.ownThis();
    }

    public static List<NamedBinding> bindingsOf(Environment environment) {
        final var listed = new ArrayList<NamedBinding>();
        final var root = environment.parent() == null;
        final var lexicals = environment.globalLexicals();
        if (root && lexicals != null) {
            lexicals.forEach((name, binding) -> listed.add(describe(name, binding)));
        }
        final var bindings = environment.ownBindings();
        if (bindings != null) {
            bindings.forEach((name, binding) -> {
                if (!binding.isLazy() && (!root || binding.isEnumerable())) {
                    listed.add(describe(name, binding));
                }
            });
        }
        return listed;
    }

    private static NamedBinding describe(String name, BindingTable.Binding binding) {
        return binding.isInitialized()
                ? new NamedBinding(name, binding.value(), true)
                : new NamedBinding(name, null, false);
    }
}
