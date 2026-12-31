package org.ccg.mpp.ops.resource;

import java.util.Set;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.SourceCompilation;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.ModuleExports;

public final class ServiceKind implements ResourceKind {
    public static final String SOURCE_FIELD = "source";
    public static final String EXPORTS_FIELD = "exports";
    public static final String OPTIONS_FIELD = "options";
    public static final Set<String> LIFECYCLE_EXPORTS = Set.of("start", "stop");
    private static final Configuration configuration = Configuration.getInstance();
    private static final ServiceLifecycleHolder serviceLifecycle = IocContainer.get(ServiceLifecycleHolder.class);

    ServiceKind() {
    }

    @Override
    public String wireName() {
        return ResourceDefinition.SERVICE;
    }

    @Override
    public KindOutcome validated(SaveResourceRequest request, ResourceDefinition existing, String actingUser) {
        if (request.hasValue()) {
            return KindOutcome.invalid("a service takes a source, not a value");
        }
        final var source = request.getSource();
        if (source == null || source.isBlank()) {
            return KindOutcome.invalid("a service needs a source");
        }
        if (!configuration.isScriptsEnabled()) {
            return KindOutcome.refused(new OperationResponse(OperationType.SAVE_RESOURCE, ErrorCode.SCRIPTS_DISABLED));
        }
        final var options = ServiceOptions.validated(request.getOptions());
        if (options.refusal() != null) {
            return options;
        }
        final var compilation = SourceCompilation.compile(OperationType.SAVE_RESOURCE, source);
        if (compilation.refusal() != null) {
            return KindOutcome.refused(compilation.refusal());
        }
        final var compiled = compilation.compiled();
        final var missing = ProcedureOperationHelper.firstUnresolvableImport(request.getProjectName(), null, compiled);
        if (missing != null) {
            return KindOutcome.refused(new OperationResponse(OperationType.SAVE_RESOURCE,
                    ErrorCode.IMPORT_NOT_FOUND.getDefaultMessage() + ": '" + missing + "'",
                    ErrorCode.IMPORT_NOT_FOUND));
        }
        final var exports = new JsonArray();
        for (final var name : ModuleExports.namesOf(compiled)) {
            if (!LIFECYCLE_EXPORTS.contains(name)) {
                exports.add(new JsonString(name));
            }
        }
        final var body = new JsonObject();
        body.add(SOURCE_FIELD, new JsonString(source));
        body.add(EXPORTS_FIELD, exports);
        if (actingUser != null) {
            body.add(ResourceDefinition.DEFINER_FIELD, new JsonString(actingUser));
        }
        body.add(OPTIONS_FIELD, options.body());
        return KindOutcome.of(body);
    }

    @Override
    public JsonObject listed(ResourceDefinition definition, ListingView view) {
        final var json = view.base(definition);
        final var options = definition.bodyValue(OPTIONS_FIELD);
        json.add(OPTIONS_FIELD, options == null ? new JsonObject() : options);
        final var exports = definition.bodyValue(EXPORTS_FIELD);
        json.add(EXPORTS_FIELD, exports == null ? new JsonArray() : exports);
        final var definer = definition.getDefiner();
        json.add(ResourceDefinition.DEFINER_FIELD, definer == null ? JsonNull.INSTANCE : new JsonString(definer));
        if (view.includeValues()) {
            json.add(SOURCE_FIELD, new JsonString(definition.bodyString(SOURCE_FIELD)));
        }
        json.add("instance", serviceLifecycle.instanceOf(view.projectName(), definition.getName()));
        return json;
    }

    @Override
    public void retired(String projectName, ResourceDefinition definition) {
        serviceLifecycle.retire(projectName, definition.getName());
    }
}
