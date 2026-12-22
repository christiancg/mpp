package org.ccg.mpp.ops.resource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ex.MetadataReadException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotas;
import org.ccg.mpp.ops.req.validations.NameValidations;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;
import org.ccg.mpp.simplejs.host.ResourceAccessException;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.ccg.mpp.simplejs.host.ServiceEndpoint;
import org.ccg.mpp.simplejs.host.ServiceEndpoints;
import org.ccg.mpp.simplejs.host.ServiceHostBindings;

public final class ServiceInstances implements ServiceLifecycle, ServiceEndpoints {
    private static final Logger logger = Logger.logFor(ServiceInstances.class);
    private static final ResourceCache resources = IocContainer.get(ResourceCache.class);
    private static final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);
    private static final ProjectServiceCpu serviceCpu = IocContainer.get(ProjectServiceCpu.class);
    private static final long SWEEP_INTERVAL_MS = 1_000L;
    private static final long SWEEPER_STOP_SECONDS = 5L;
    private static final long ABORT_GRACE_MS = 1_000L;

    private final Configuration configuration = Configuration.getInstance();
    private final Map<Key, ServiceInstance> instances = new ConcurrentHashMap<>();
    private final ReentrantLock admission = new ReentrantLock();
    private final AtomicReference<ScheduledExecutorService> sweeper = new AtomicReference<>();
    private volatile boolean stopping;

    private record Key(String projectName, String name) {
    }

    private record Started(ServiceInstance instance, String refusalName, String refusal) {
        static Started running(ServiceInstance instance) {
            return new Started(instance, null, null);
        }

        static Started refusedWith(String refusalName, String refusal) {
            return new Started(null, refusalName, refusal);
        }
    }

    private record Endpoint(ServiceInstances owner, String projectName, String name,
            List<String> exports) implements ServiceEndpoint {
        @Override
        public CompletableFuture<JsonBaseElement> call(String function, JsonArray arguments, long deadlineNanos) {
            return owner.call(projectName, name, function, arguments, deadlineNanos);
        }
    }

    @Override
    public ServiceEndpoint open(String projectName, String name) {
        if (!configuration.booleanValue(ConfigKey.SERVICES_ENABLED)) {
            return null;
        }
        final var definition = served(projectName, name);
        return definition == null ? null : new Endpoint(this, projectName, name, exportsOf(definition));
    }

    public CompletableFuture<JsonBaseElement> call(String projectName, String name, String function,
            JsonArray arguments, long callerDeadlineNanos) {
        if (!configuration.booleanValue(ConfigKey.SERVICES_ENABLED)) {
            return refused("Error", "resources: services are disabled on this node");
        }
        final ResourceDefinition definition;
        try {
            definition = served(projectName, name);
        } catch (ResourceAccessException unreadable) {
            return refused("Error", unreadable.getMessage());
        }
        if (definition == null) {
            return refused("Error", "resources: no resource '" + name + "'");
        }
        if (!exportsOf(definition).contains(function)) {
            return refused("TypeError", "resources: service '" + name + "' has no function '" + function + "'");
        }
        final var started = instanceFor(projectName, definition);
        if (started.instance() == null) {
            return refused(started.refusalName(), started.refusal());
        }
        return started.instance().call(function, arguments, callerDeadlineNanos);
    }

    @Override
    public void retire(String projectName, String name) {
        final var instance = instances.remove(new Key(projectName, name));
        if (instance != null) {
            instance.stop();
        }
    }

    @Override
    public void retireProject(String projectName) {
        for (final var key : List.copyOf(instances.keySet())) {
            if (key.projectName().equals(projectName)) {
                retire(key.projectName(), key.name());
            }
        }
        serviceCpu.forgetProject(projectName);
    }

    @Override
    public JsonObject instanceOf(String projectName, String name) {
        final var instance = instances.get(new Key(projectName, name));
        return instance == null ? new StoppedServices().instanceOf(projectName, name) : instance.describe();
    }

    public int running() {
        return instances.size();
    }

    public void stopAll(long budgetMillis) {
        final var deadline = System.currentTimeMillis() + budgetMillis;
        stopping = true;
        try {
            awaitAdmissions(deadline);
            final var ending = new ArrayList<ServiceInstance>();
            for (final var key : List.copyOf(instances.keySet())) {
                final var instance = instances.remove(key);
                if (instance != null) {
                    instance.stop();
                    ending.add(instance);
                }
            }
            final var unfinished = new ArrayList<ServiceInstance>();
            for (final var instance : ending) {
                if (!instance.awaitEnded(Math.max(0, deadline - System.currentTimeMillis()))) {
                    unfinished.add(instance);
                }
            }
            abort(unfinished);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void resume() {
        stopping = false;
    }

    private void awaitAdmissions(long deadline) throws InterruptedException {
        if (admission.tryLock(Math.max(0, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS)) {
            admission.unlock();
        } else {
            logger.warning("A service start was still being admitted at the end of the shutdown budget");
        }
    }

    private static void abort(List<ServiceInstance> unfinished) throws InterruptedException {
        final var deadline = System.currentTimeMillis() + ABORT_GRACE_MS;
        for (final var instance : unfinished) {
            instance.abort();
        }
        for (final var instance : unfinished) {
            final var ended = instance.awaitEnded(Math.max(0, deadline - System.currentTimeMillis()));
            logger.warning("Service '" + instance.name() + "' did not stop within the shutdown budget and was "
                    + (ended ? "cancelled" : "cancelled, but its thread is still running"));
        }
    }

    public void sweepIdle() {
        final var now = System.currentTimeMillis();
        for (final var entry : List.copyOf(instances.entrySet())) {
            final var instance = entry.getValue();
            if (instance.hasExpired(now)) {
                instances.remove(entry.getKey(), instance);
            } else if (instance.isIdle(now) && instances.remove(entry.getKey(), instance)) {
                logger.info("Service '" + instance.name() + "' in " + entry.getKey().projectName()
                        + " was idle and is stopped");
                instance.stop();
            }
        }
    }

    public void startIdleSweep() {
        if (sweeper.get() != null) {
            return;
        }
        final var scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            final var thread = new Thread(runnable, "service-idle-sweeper");
            thread.setDaemon(true);
            return thread;
        });
        if (!sweeper.compareAndSet(null, scheduler)) {
            scheduler.shutdownNow();
            return;
        }
        scheduler.scheduleAtFixedRate(this::sweepQuietly, SWEEP_INTERVAL_MS, SWEEP_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    public void stopIdleSweep() {
        final var running = sweeper.getAndSet(null);
        if (running == null) {
            return;
        }
        running.shutdownNow();
        try {
            if (!running.awaitTermination(SWEEPER_STOP_SECONDS, TimeUnit.SECONDS)) {
                logger.warning("The service idle sweeper did not terminate within the timeout; abandoning it");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void sweepQuietly() {
        try {
            sweepIdle();
        } catch (Throwable failure) {
            logger.warning("The service idle sweep failed: " + failure.getMessage());
        }
    }

    private Started instanceFor(String projectName, ResourceDefinition definition) {
        final var key = new Key(projectName, definition.getName());
        final var current = instances.get(key);
        if (current != null && serves(current, definition)) {
            return Started.running(current);
        }
        admission.lock();
        try {
            final var existing = instances.get(key);
            if (existing != null) {
                if (serves(existing, definition)) {
                    return Started.running(existing);
                }
                instances.remove(key, existing);
                existing.stop();
            }
            if (stopping) {
                return Started.refusedWith("Error", ServiceInstance.stoppedMessage(definition.getName()));
            }
            final var nodeCap = configuration.intValue(ConfigKey.MAX_SERVICES_PER_NODE);
            if (instances.size() >= nodeCap) {
                return Started.refusedWith(ScriptErrorNames.SERVICE_CAPACITY,
                        "resources: this node already runs " + nodeCap + " services (maxServicesPerNode)");
            }
            final var settings = settingsFor(definition);
            final var projectRefusal = projectRefusal(projectName, settings.limits().turnMemoryBytes());
            if (projectRefusal != null) {
                return Started.refusedWith(ScriptErrorNames.PROJECT_SERVICE_CAPACITY, projectRefusal);
            }
            final var created = new ServiceInstance(projectName, definition, settings, this);
            instances.put(key, created);
            created.start();
            return Started.running(created);
        } finally {
            admission.unlock();
        }
    }

    private String projectRefusal(String projectName, long reservation) {
        final var running = runningIn(projectName);
        final var serviceCap = quotas.reached(projectName, ProjectQuota.SERVICES, running.size());
        if (serviceCap.isPresent()) {
            return "resources: project '" + projectName + "' already runs " + serviceCap.getAsLong()
                    + " services on this node (its services quota)";
        }
        final var reserved = running.stream().mapToLong(ServiceInstance::reservedMemoryBytes).sum();
        final var memoryCap = quotas.limitOf(projectName, ProjectQuota.SERVICE_MEMORY_BYTES);
        if (reserved + reservation > memoryCap) {
            quotas.countRefusal(ProjectQuota.SERVICE_MEMORY_BYTES);
            return "resources: project '" + projectName + "' services would reserve " + (reserved + reservation)
                    + " bytes on this node, more than its serviceMemoryBytes quota (" + memoryCap + ")";
        }
        return null;
    }

    private List<ServiceInstance> runningIn(String projectName) {
        return instances.entrySet().stream().filter(entry -> entry.getKey().projectName().equals(projectName))
                .map(Map.Entry::getValue).toList();
    }

    public record ProjectUsage(int instances, long reservedMemoryBytes) {
        ProjectUsage plus(ServiceInstance instance) {
            return new ProjectUsage(instances + 1, reservedMemoryBytes + instance.reservedMemoryBytes());
        }
    }

    public Map<String, ProjectUsage> usageByProject() {
        final var usage = new TreeMap<String, ProjectUsage>();
        for (final var entry : instances.entrySet()) {
            usage.merge(entry.getKey().projectName(), new ProjectUsage(0, 0L).plus(entry.getValue()),
                    (sum, one) -> new ProjectUsage(sum.instances() + one.instances(),
                            sum.reservedMemoryBytes() + one.reservedMemoryBytes()));
        }
        return usage;
    }

    public ProjectUsage usageOf(String projectName) {
        return usageByProject().getOrDefault(projectName, new ProjectUsage(0, 0L));
    }

    private static boolean serves(ServiceInstance instance, ResourceDefinition definition) {
        return instance.version() >= definition.getVersion() && !instance.hasExpired(System.currentTimeMillis());
    }

    private ServiceSettings settingsFor(ResourceDefinition definition) {
        final var options = definition.bodyValue(ServiceKind.OPTIONS_FIELD);
        final var set = options != null && options.isJsonObject() ? options.asJsonObject() : new JsonObject();
        return new ServiceSettings(ServiceHostBindings.limitsFromConfiguration(),
                configuration.longValue(ConfigKey.SERVICE_START_TIMEOUT_MS),
                configuration.longValue(ConfigKey.SERVICE_STOP_TIMEOUT_MS),
                option(set, ServiceOptions.CALL_TIMEOUT_MS, configuration.longValue(ConfigKey.SERVICE_CALL_TIMEOUT_MS)),
                (int) option(set, ServiceOptions.MAX_PENDING_CALLS,
                        configuration.intValue(ConfigKey.SERVICE_MAX_PENDING_CALLS)),
                option(set, ServiceOptions.IDLE_TIMEOUT_MS, configuration.longValue(ConfigKey.SERVICE_IDLE_TIMEOUT_MS)),
                configuration.longValue(ConfigKey.SERVICE_RESTART_BACKOFF_MS));
    }

    private static long option(JsonObject options, String name, long fallback) {
        final var value = options.get(name);
        return value != null && value.isJsonNumber() ? value.asJsonNumber().getValue().longValue() : fallback;
    }

    private static ResourceDefinition served(String projectName, String name) {
        if (!NameValidations.isValidProcedureName(name)) {
            return null;
        }
        final ResourceDefinition definition;
        try {
            definition = resources.get(projectName, name);
        } catch (MetadataReadException unreadable) {
            logger.warning("The service '" + name + "' of project '" + projectName + "' cannot be read: "
                    + unreadable.getMessage());
            throw new ResourceAccessException("resources: resource '" + name + "' cannot be read");
        }
        return definition != null && definition.isEnabled() && name.equals(definition.getName())
                && ResourceDefinition.SERVICE.equals(definition.getKind()) ? definition : null;
    }

    private static List<String> exportsOf(ResourceDefinition definition) {
        final var names = new ArrayList<String>();
        final var exports = definition.bodyValue(ServiceKind.EXPORTS_FIELD);
        if (exports != null && exports.isJsonArray()) {
            for (final var element : exports.asJsonArray()) {
                if (element.isJsonString()
                        && !ServiceKind.LIFECYCLE_EXPORTS.contains(element.asJsonString().getValue())) {
                    names.add(element.asJsonString().getValue());
                }
            }
        }
        return List.copyOf(names);
    }

    private static CompletableFuture<JsonBaseElement> refused(String errorName, String message) {
        return CompletableFuture.failedFuture(new ScriptCallableException(errorName, message));
    }
}
