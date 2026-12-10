package org.ccg.mpp.simplejs.debug;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class BreakpointTable {
    public static final String SCRIPT_MODULE_PREFIX = "script:";
    private static final BreakpointTable EMPTY = new BreakpointTable(Map.of());

    private final Map<String, Map<Integer, BreakpointSpec>> byModule;

    private BreakpointTable(Map<String, Map<Integer, BreakpointSpec>> byModule) {
        this.byModule = byModule;
    }

    public static BreakpointTable empty() {
        return EMPTY;
    }

    public static String scriptModule(String sourceHash) {
        return SCRIPT_MODULE_PREFIX + sourceHash;
    }

    public static boolean isScriptModule(String module) {
        return module != null && module.startsWith(SCRIPT_MODULE_PREFIX);
    }

    public static BreakpointTable of(Map<String, List<BreakpointSpec>> specsByModule) {
        final var byModule = new HashMap<String, Map<Integer, BreakpointSpec>>();
        specsByModule.forEach((module, specs) -> {
            final var byLine = new HashMap<Integer, BreakpointSpec>();
            for (final var spec : specs) {
                byLine.putIfAbsent(spec.line(), spec);
            }
            if (!byLine.isEmpty()) {
                byModule.put(module, Map.copyOf(byLine));
            }
        });
        return new BreakpointTable(Map.copyOf(byModule));
    }

    public BreakpointSpec at(String module, int line) {
        final var byLine = byModule.get(module);
        return byLine == null ? null : byLine.get(line);
    }

    public boolean isEmpty() {
        return byModule.isEmpty();
    }
}
