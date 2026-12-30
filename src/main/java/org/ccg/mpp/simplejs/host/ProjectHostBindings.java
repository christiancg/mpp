package org.ccg.mpp.simplejs.host;

import java.time.ZoneId;
import java.util.Locale;
import java.util.function.Consumer;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.resource.ServiceInstances;
import org.ccg.mpp.simplejs.debug.DebugTarget;
import org.ccg.mpp.utils.ProxyAddress;

public record ProjectHostBindings(JsonObject args, ProjectAccess project, Consumer<String> console,
        ResourceLimits limits, ZoneId timeZone, Locale locale, CancellationToken cancellation, NetworkAccess network,
        SocketAccess sockets, FileAccess files, boolean keepsBytes, DebugTarget debugTarget,
        boolean runsTests) implements HostBindings {
    private static final Configuration configuration = Configuration.getInstance();
    private static final JdkNetworkAccess SHARED_NETWORK = JdkNetworkAccess
            .through(ProxyAddress.parse(configuration.stringValue(ConfigKey.SCRIPT_FETCH_PROXY)));
    private static final ServiceEndpoints services = IocContainer.get(ServiceInstances.class);

    public static ProjectHostBindings of(JsonObject args, ProjectAccess project, Consumer<String> console,
            ResourceLimits limits, CancellationToken cancellation) {
        return of(args, project, null, console, limits, cancellation);
    }

    public static ProjectHostBindings of(JsonObject args, ProjectAccess project, FileAccess files,
            Consumer<String> console, ResourceLimits limits, CancellationToken cancellation) {
        return new ProjectHostBindings(args, project, console, limits, ZoneId.of(configuration.getScriptTimeZone()),
                Locale.forLanguageTag(configuration.getScriptLocale()), cancellation,
                configuration.isScriptFetchEnabled() ? SHARED_NETWORK : null, socketsFromConfiguration(), files, false,
                null, false);
    }

    private static SocketAccess socketsFromConfiguration() {
        final var netLimits = NetLimits.fromConfiguration(configuration);
        return netLimits.enabled() ? new JdkSocketAccess(netLimits) : null;
    }

    public ProjectHostBindings keepingBytes() {
        return new ProjectHostBindings(args, project, console, limits, timeZone, locale, cancellation, network, sockets,
                files, true, debugTarget, runsTests);
    }

    public ProjectHostBindings debugging(DebugTarget target) {
        return new ProjectHostBindings(args, project, console, limits, timeZone, locale, cancellation, network, sockets,
                files, keepsBytes, target, runsTests);
    }

    public ProjectHostBindings withTests() {
        return new ProjectHostBindings(args, project, console, limits, timeZone, locale, cancellation, network, sockets,
                files, keepsBytes, debugTarget, true);
    }

    @Override
    public NetLimits netLimits() {
        return sockets == null ? NetLimits.fromConfiguration(configuration) : sockets.limits();
    }

    @Override
    public ModuleResolver moduleResolver() {
        if (!configuration.isScriptProcedureImportEnabled() || project() == null || project.scopedProject() == null) {
            return null;
        }
        return new ProjectModuleResolver(project.scopedProject(), project.mayReadProcedureSource());
    }

    @Override
    public ResourceAccess resources() {
        final var scopedProject = project == null ? null : project.scopedProject();
        return scopedProject == null ? null : new EnforcingResourceAccess(scopedProject, services);
    }

    static NetworkAccess sharedNetwork() {
        return configuration.isScriptFetchEnabled() ? SHARED_NETWORK : null;
    }

    public static ResourceLimits limitsFromConfiguration() {
        return new ResourceLimits(configuration.getScriptInstructionBudget(), configuration.getScriptTimeoutMs(),
                configuration.getScriptMaxDepth(), true, configuration.isScriptFetchEnabled(),
                configuration.getScriptFetchAllowlist(), configuration.getScriptFetchMaxResponseBytes(),
                configuration.getScriptFetchTimeoutMs(), false, configuration.isScriptTextImportEnabled(),
                ResourceLimits.DEFAULT_MAX_MODULE_DEPTH, configuration.getScriptMaxLogLines(),
                configuration.getScriptMaxLogLineChars(), configuration.getScriptMaxMemoryBytes(),
                configuration.getScriptMaxResultBytes(), configuration.getScriptCursorBatchSize(),
                configuration.getScriptCursorMaxBatchSize(), configuration.getMaxConcurrentFetchesPerRun(),
                configuration.intValue(ConfigKey.SCRIPT_MAX_ARRAY_LENGTH));
    }
}
