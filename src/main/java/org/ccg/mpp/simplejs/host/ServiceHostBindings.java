package org.ccg.mpp.simplejs.host;

import java.time.ZoneId;
import java.util.Locale;
import java.util.function.Consumer;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonObject;

public record ServiceHostBindings(String projectName, EnforcingProjectAccess project, Consumer<String> sink,
        ResourceLimits limits, SecretRedaction redaction, CancellationToken cancellation, NetworkAccess network,
        SocketAccess sockets, ServiceEndpoints services) implements HostBindings {
    private static final Configuration configuration = Configuration.getInstance();

    public static ServiceHostBindings of(String projectName, String definer, ServiceLimits limits,
            Consumer<String> sink, SecretRedaction redaction, CancellationToken cancellation,
            ServiceEndpoints services) {
        final var netLimits = NetLimits.forService(configuration);
        return new ServiceHostBindings(projectName,
                new EnforcingProjectAccess(definer, null, projectName).withoutTransactions(), sink,
                limits.applyTo(ProjectHostBindings.limitsFromConfiguration()), redaction, cancellation,
                ProjectHostBindings.sharedNetwork(), netLimits.enabled() ? new JdkSocketAccess(netLimits) : null,
                services);
    }

    public static ServiceLimits limitsFromConfiguration() {
        return new ServiceLimits(configuration.longValue(ConfigKey.SERVICE_TURN_INSTRUCTION_BUDGET),
                configuration.longValue(ConfigKey.SERVICE_TURN_TIMEOUT_MS),
                configuration.sizeValue(ConfigKey.SERVICE_TURN_MAX_MEMORY_BYTES));
    }

    @Override
    public JsonObject args() {
        return new JsonObject();
    }

    @Override
    public Consumer<String> console() {
        return line -> sink.accept(redaction.apply(line));
    }

    @Override
    public NetLimits netLimits() {
        return sockets == null ? NetLimits.forService(configuration) : sockets.limits();
    }

    @Override
    public FileAccess files() {
        return project.files();
    }

    @Override
    public ModuleResolver moduleResolver() {
        return configuration.isScriptProcedureImportEnabled()
                ? new ProjectModuleResolver(projectName, project.mayReadProcedureSource())
                : null;
    }

    @Override
    public ResourceAccess resources() {
        return new EnforcingResourceAccess(projectName, services);
    }

    @Override
    public ZoneId timeZone() {
        return ZoneId.of(configuration.getScriptTimeZone());
    }

    @Override
    public Locale locale() {
        return Locale.forLanguageTag(configuration.getScriptLocale());
    }

    @Override
    public boolean keepsBytes() {
        return true;
    }

    @Override
    public boolean serves() {
        return true;
    }
}
