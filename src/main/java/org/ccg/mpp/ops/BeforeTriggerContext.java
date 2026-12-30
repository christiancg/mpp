package org.ccg.mpp.ops;

import static org.ccg.mpp.simplejs.host.ScriptErrorNames.TIMED_OUT_MESSAGE;
import static org.ccg.mpp.simplejs.host.ScriptErrorNames.TIMEOUT;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ejson.exceptions.SchemaBudgetExceededException;
import org.ccg.mpp.ejson.validate.SchemaBudget;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.debug.DebugTargets;
import org.ccg.mpp.ops.req.validations.DataRequestValidator;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.ScriptCallable;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;
import org.ccg.mpp.simplejs.host.BeforeTriggerHostBindings;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.utils.JsonUtils;

public final class BeforeTriggerContext implements AutoCloseable {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final SimpleJs simpleJs = IocContainer.get(SimpleJs.class);
    private static final CompiledProcedureCache compiledProcedures = IocContainer.get(CompiledProcedureCache.class);
    private static final ScriptRunRegistry runRegistry = IocContainer.get(ScriptRunRegistry.class);
    private static final Configuration configuration = Configuration.getInstance();

    private static final AtomicLong applied = new AtomicLong();
    private static final AtomicLong replaced = new AtomicLong();
    private static final AtomicLong rejected = new AtomicLong();
    private static final AtomicLong failed = new AtomicLong();

    private final String projectName;
    private final String collName;
    private final EventType event;
    private final String actingUser;
    private final List<TriggerDefinition> triggers;
    private final Map<String, ScriptCallable> callables = new HashMap<>();
    private final long deadline;
    private final List<String> logs;
    private final ScriptRun scriptRun;
    private final SchemaBudget schemaBudget;
    private List<String> lastStack;

    private BeforeTriggerContext(String projectName, String collName, EventType event, String actingUser,
            List<TriggerDefinition> triggers, boolean capturing, SchemaBudget schemaBudget) {
        this.projectName = projectName;
        this.schemaBudget = schemaBudget;
        this.collName = collName;
        this.event = event;
        this.actingUser = actingUser;
        this.triggers = triggers;
        this.logs = capturing ? new ArrayList<>() : null;
        this.scriptRun = triggers.isEmpty()
                ? null
                : runRegistry.register(ScriptRunKind.BEFORE_TRIGGER, projectName, collName, actingUser, null);
        this.deadline = System.currentTimeMillis() + configuration.getBeforeTriggerTimeoutMs();
    }

    public static boolean hasBeforeTriggersFor(String projectName, String collName, EventType event) {
        return !triggersFor(projectName, collName, event).isEmpty();
    }

    public static BeforeTriggerContext open(String projectName, String collName, EventType event, String actingUser) {
        return open(projectName, collName, event, actingUser, SchemaValidationHelper.newBudget());
    }

    public static BeforeTriggerContext open(String projectName, String collName, EventType event, String actingUser,
            SchemaBudget schemaBudget) {
        return new BeforeTriggerContext(projectName, collName, event, actingUser,
                triggersFor(projectName, collName, event), false, schemaBudget);
    }

    public static BeforeTriggerContext openForTest(String projectName, String collName, EventType event,
            String actingUser, TriggerDefinition trigger) {
        return new BeforeTriggerContext(projectName, collName, event, actingUser, List.of(trigger), true,
                SchemaValidationHelper.newBudget());
    }

    public List<String> logs() {
        return logs == null ? List.of() : List.copyOf(logs);
    }

    public List<String> lastStack() {
        return lastStack;
    }

    private static List<TriggerDefinition> triggersFor(String projectName, String collName, EventType event) {
        if (!configuration.isTriggersEnabled() || Globals.SCRIPT_RUNS_COLLECTION_NAME.equals(collName)) {
            return List.of();
        }
        final var matching = new ArrayList<TriggerDefinition>();
        for (final var trigger : cache.getTriggersFor(projectName, collName)) {
            if (trigger.isBefore() && trigger.isEnabled() && trigger.getEvents().contains(event)) {
                matching.add(trigger);
            }
        }
        matching.sort(Comparator.comparing(TriggerDefinition::getName));
        return matching;
    }

    public boolean isEmpty() {
        return triggers.isEmpty();
    }

    public BeforeTriggerOutcome apply(JsonObject document, String id, OperationType type) {
        var current = document;
        for (final var trigger : triggers) {
            final var outcome = runOne(trigger, current, id, type);
            if (outcome.isRejected()) {
                return outcome;
            }
            current = outcome.document();
        }
        applied.incrementAndGet();
        return BeforeTriggerOutcome.accepted(current);
    }

    @SuppressWarnings("resource")
    private BeforeTriggerOutcome runOne(TriggerDefinition trigger, JsonObject document, String id, OperationType type) {
        final var procedure = cache.getProcedure(projectName, trigger.getProcedureName());
        if (procedure == null || !procedure.isEnabled()) {
            failed.incrementAndGet();
            return reject(type, trigger, "its procedure '" + trigger.getProcedureName() + "' no longer exists");
        }
        final ScriptCallable callable;
        try {
            callable = callableFor(trigger, procedure.getVersion(), procedure.getSource());
        } catch (ScriptCallableException e) {
            lastStack = e.getErrorStack();
            return failure(type, trigger, e);
        }
        final JsonBaseElement returned;
        try {
            returned = callable.applyWithContext(document, contextFor(trigger, id));
        } catch (ScriptCallableException e) {
            lastStack = e.getErrorStack();
            return failure(type, trigger, e);
        }
        return interpret(trigger, document, returned, type);
    }

    private BeforeTriggerOutcome interpret(TriggerDefinition trigger, JsonObject document, JsonBaseElement returned,
            OperationType type) {
        if (returned == null || returned.isJsonNull() || (returned instanceof JsonBoolean bool && bool.getValue())) {
            return BeforeTriggerOutcome.accepted(document);
        }
        if (!returned.isJsonObject()) {
            rejected.incrementAndGet();
            return reject(type, trigger, "it returned " + describe(returned) + " rather than a document or nothing");
        }
        if (event == EventType.DELETED) {
            rejected.incrementAndGet();
            return reject(type, trigger, "it returned a document on a DELETED event, which replaces nothing");
        }
        final var replacement = returned.asJsonObject();
        final var idError = checkId(document, replacement);
        if (idError != null) {
            rejected.incrementAndGet();
            return reject(type, trigger, idError);
        }
        if (JsonUtils.nestingExceeds(replacement, Globals.MAX_REQUEST_NESTING_DEPTH)) {
            rejected.incrementAndGet();
            return reject(type, trigger,
                    "the document it returned is too deep: " + DataRequestValidator.NESTING_MESSAGE);
        }
        final String schemaErrors;
        try {
            schemaErrors = SchemaValidationHelper.schemaErrors(projectName, collName, replacement, schemaBudget);
        } catch (SchemaBudgetExceededException e) {
            rejected.incrementAndGet();
            return reject(type, trigger, "the document it returned exceeds the schema validation budget");
        }
        if (schemaErrors != null) {
            rejected.incrementAndGet();
            return reject(type, trigger,
                    "the document it returned does not match the collection schema: " + schemaErrors);
        }
        replaced.incrementAndGet();
        return BeforeTriggerOutcome.accepted(replacement);
    }

    private static String checkId(JsonObject document, JsonObject replacement) {
        final var original = document.get(Globals.PK_FIELD);
        final var returned = replacement.get(Globals.PK_FIELD);
        if (original == null && returned == null) {
            return null;
        }
        if (original == null || !original.equals(returned)) {
            return "the document it returned changed _id, which a before trigger may not do";
        }
        return null;
    }

    private ScriptCallable callableFor(TriggerDefinition trigger, long version, String source) {
        final var key = trigger.getProcedureName() + Globals.COLL_IDENTIFIER_SEPARATOR + version;
        final var existing = callables.get(key);
        if (existing != null) {
            return existing;
        }
        final var remaining = deadline + scriptRun.debugPort().pausedMillis() - System.currentTimeMillis();
        if (remaining <= 0) {
            throw new ScriptCallableException(TIMEOUT, TIMED_OUT_MESSAGE);
        }
        final var compiled = compiledProcedures.get(projectName, trigger.getProcedureName(), version, source);
        final var bindings = (logs == null
                ? BeforeTriggerHostBindings.live(projectName, limits(remaining), this::isCancelled)
                : BeforeTriggerHostBindings.capturing(projectName, limits(remaining), logs::add, this::isCancelled))
                .debugging(DebugTargets.forProcedure(scriptRun, trigger.getProcedureName(), source));
        final var opened = simpleJs.openCallable(compiled, bindings);
        callables.put(key, opened);
        return opened;
    }

    private static ResourceLimits limits(long remainingMillis) {
        final var base = BeforeTriggerHostBindings.limitsFromConfiguration();
        return new ResourceLimits(base.instructionBudget(), remainingMillis, base.maxDepth(),
                base.reportUnhandledRejections(), base.fetchEnabled(), base.fetchHostAllowlist(),
                base.maxResponseBytes(), base.fetchTimeoutMillis(), base.strictScriptGoal(), base.textImportEnabled(),
                base.maxModuleDepth(), base.maxLogLines(), base.maxLogLineChars(), base.memoryBudgetBytes(),
                base.maxResultBytes(), base.cursorBatchSize(), base.cursorMaxBatchSize(), base.fetchMaxConcurrent(),
                base.maxArrayLength());
    }

    private JsonObject contextFor(TriggerDefinition trigger, String id) {
        final var context = new JsonObject();
        context.add("event", new JsonString(event.name()));
        context.add("project", new JsonString(projectName));
        context.add("collection", new JsonString(collName));
        context.add("triggerName", new JsonString(trigger.getName()));
        context.add("actingUser", new JsonString(actingUser == null ? "" : actingUser));
        context.add("firedAt", new JsonNumber(System.currentTimeMillis()));
        if (id != null) {
            context.add("id", new JsonString(id));
        }
        return context;
    }

    private static String describe(JsonBaseElement value) {
        if (value.isJsonArray()) {
            return "an array";
        }
        if (value instanceof JsonBoolean) {
            return "false";
        }
        return "the value " + value;
    }

    private BeforeTriggerOutcome reject(OperationType type, TriggerDefinition trigger, String reason) {
        recordRefusal(trigger, ScriptRunRecord.OUTCOME_REJECTED, null, reason);
        return BeforeTriggerOutcome.rejected(
                new OperationResponse(type, "Before trigger '" + trigger.getName() + "' rejected this write: " + reason,
                        ErrorCode.BEFORE_TRIGGER_REJECTED));
    }

    private void recordRefusal(TriggerDefinition trigger, String outcome, String errorName, String reason) {
        ScriptRunHistory.record(new ScriptRunRecord(scriptRun == null ? null : scriptRun.runId(),
                ScriptRunKind.BEFORE_TRIGGER, projectName, trigger.getName(), trigger.getProcedureName(), collName,
                event.name(), trigger.getDefiner(), actingUser, System.currentTimeMillis(), 0L, 1, outcome, errorName,
                reason, lastStack, null, null, false));
    }

    private BeforeTriggerOutcome failure(OperationType type, TriggerDefinition trigger, ScriptCallableException e) {
        final var code = ScriptOperationHelper.errorCodeFor(e.getErrorName());
        if (code == ErrorCode.SCRIPT_FAILED) {
            rejected.incrementAndGet();
            return reject(type, trigger, e.getErrorName() + ": " + e.getMessage());
        }
        failed.incrementAndGet();
        recordRefusal(trigger, ScriptRunRecord.OUTCOME_ERROR, e.getErrorName(), e.getMessage());
        return BeforeTriggerOutcome.rejected(new OperationResponse(type,
                "Before trigger '" + trigger.getName() + "' failed: " + e.getErrorName() + ": " + e.getMessage(),
                code));
    }

    public static long getApplied() {
        return applied.get();
    }

    public static long getReplaced() {
        return replaced.get();
    }

    public static long getRejected() {
        return rejected.get();
    }

    public static long getFailed() {
        return failed.get();
    }

    private boolean isCancelled() {
        return scriptRun != null && scriptRun.isCancelled();
    }

    @Override
    public void close() {
        for (final var callable : callables.values()) {
            callable.close();
        }
        callables.clear();
        if (scriptRun != null) {
            runRegistry.unregister(scriptRun.runId());
        }
    }
}
