package io.github.christiancg.mpp.client.debug;

import java.util.Objects;
import java.util.Optional;

public record Breakpoint(int line, Optional<String> condition, Optional<String> hitCondition,
        Optional<String> logMessage) {
    public Breakpoint {
        if (line < 1) {
            throw new IllegalArgumentException("a breakpoint line starts at 1, got " + line);
        }
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(hitCondition, "hitCondition");
        Objects.requireNonNull(logMessage, "logMessage");
    }

    public static Breakpoint at(int line) {
        return new Breakpoint(line, Optional.empty(), Optional.empty(), Optional.empty());
    }

    public Breakpoint withCondition(String expression) {
        return new Breakpoint(line, Optional.of(expression), hitCondition, logMessage);
    }

    public Breakpoint withHitCondition(String expression) {
        return new Breakpoint(line, condition, Optional.of(expression), logMessage);
    }

    public Breakpoint withLogMessage(String template) {
        return new Breakpoint(line, condition, hitCondition, Optional.of(template));
    }
}
