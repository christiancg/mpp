package org.ccg.mpp.simplejs.internal.interpreter;

import java.util.Arrays;
import org.ccg.mpp.simplejs.internal.Environment;

final class DebugTrail {
    private static final int INITIAL_DEPTH = 8;

    private Environment[] environments = new Environment[INITIAL_DEPTH];
    private int[] lines = new int[INITIAL_DEPTH];

    private void ensure(int depth) {
        if (depth >= environments.length) {
            final var size = Math.max(depth + 1, environments.length * 2);
            environments = Arrays.copyOf(environments, size);
            lines = Arrays.copyOf(lines, size);
        }
    }

    boolean note(int depth, Environment environment, int line) {
        ensure(depth);
        environments[depth] = environment;
        final var changed = lines[depth] != line;
        lines[depth] = line;
        return changed;
    }

    void enter(int depth, Environment environment) {
        ensure(depth);
        environments[depth] = environment;
        lines[depth] = 0;
    }

    Environment environmentAt(int depth) {
        return depth >= 0 && depth < environments.length ? environments[depth] : null;
    }
}
