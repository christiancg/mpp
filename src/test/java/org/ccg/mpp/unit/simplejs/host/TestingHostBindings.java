package org.ccg.mpp.unit.simplejs.host;

import java.util.List;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ModuleResolver;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;

public record TestingHostBindings(JsonObject args, Consumer<String> console, ResourceLimits limits, boolean runsTests,
        NetLimits netLimits, ModuleResolver moduleResolver) implements HostBindings {
    public static final long WALL_CLOCK_MILLIS = 10_000;

    public static TestingHostBindings testing() {
        return new TestingHostBindings(new JsonObject(), null, defaultLimits(1000, 4096), true, null, null);
    }

    public static ResourceLimits defaultLimits(int maxLogLines, int maxLogLineChars) {
        return new ResourceLimits(-1, WALL_CLOCK_MILLIS, -1, true, false, List.of(), -1, -1, false, false,
                ResourceLimits.DEFAULT_MAX_MODULE_DEPTH, maxLogLines, maxLogLineChars);
    }

    public TestingHostBindings withRunsTests(boolean value) {
        return new TestingHostBindings(args, console, limits, value, netLimits, moduleResolver);
    }

    public TestingHostBindings withLimits(ResourceLimits value) {
        return new TestingHostBindings(args, console, value, runsTests, netLimits, moduleResolver);
    }

    public TestingHostBindings withNetLimits(NetLimits value) {
        return new TestingHostBindings(args, console, limits, runsTests, value, moduleResolver);
    }

    public TestingHostBindings withModules(ModuleResolver value) {
        return new TestingHostBindings(args, console, limits, runsTests, netLimits, value);
    }

    public TestingHostBindings withNamePatterns(String... patterns) {
        final var copy = new JsonObject();
        final var list = new JsonArray();
        for (final var pattern : patterns) {
            list.add(new JsonString(pattern));
        }
        copy.add("testNamePatterns", list);
        return new TestingHostBindings(copy, console, limits, runsTests, netLimits, moduleResolver);
    }

    @Override
    public ProjectAccess project() {
        return null;
    }

    public ScriptResult run(String script) {
        return new SimpleJs().run(script, this);
    }
}
