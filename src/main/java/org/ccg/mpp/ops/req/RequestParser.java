package org.ccg.mpp.ops.req;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.MiddlewarePhase;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ex.InvalidRequestException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.agg.AggregationStepType;
import org.ccg.mpp.ops.req.agg.BaseAggregationStep;
import org.ccg.mpp.ops.req.agg.BaseOperator;
import org.ccg.mpp.ops.req.agg.ConjunctionOperatorType;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.TextMatchMode;
import org.ccg.mpp.ops.req.agg.mid_operators.ArrayParamMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.BaseMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.CastMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.CastToType;
import org.ccg.mpp.ops.req.agg.mid_operators.MidOperatorType;
import org.ccg.mpp.ops.req.agg.mid_operators.OneParamMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.ScriptMidOperator;
import org.ccg.mpp.ops.req.agg.operators.ConjunctionOperator;
import org.ccg.mpp.ops.req.agg.operators.CustomOperator;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.operators.RegexFieldOperator;
import org.ccg.mpp.ops.req.agg.operators.ScriptOperator;
import org.ccg.mpp.ops.req.agg.operators.TextFieldOperator;
import org.ccg.mpp.ops.req.agg.step.CountAggregationStep;
import org.ccg.mpp.ops.req.agg.step.DistinctAggregationStep;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.ccg.mpp.ops.req.agg.step.GroupByAggregationStep;
import org.ccg.mpp.ops.req.agg.step.JoinAggregationStep;
import org.ccg.mpp.ops.req.agg.step.LimitAggregationStep;
import org.ccg.mpp.ops.req.agg.step.MapAggregationStep;
import org.ccg.mpp.ops.req.agg.step.ReduceAggregationStep;
import org.ccg.mpp.ops.req.agg.step.SkipAggregationStep;
import org.ccg.mpp.ops.req.agg.step.SortAggregationStep;
import org.ccg.mpp.ops.req.agg.step.map.AddFieldMapOperator;
import org.ccg.mpp.ops.req.agg.step.map.MapOperator;
import org.ccg.mpp.ops.req.agg.step.map.MapOperatorType;
import org.ccg.mpp.ops.req.agg.step.map.RemoveFieldMapOperator;

public final class RequestParser {
    private RequestParser() {
    }

    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final Set<String> PIPELINE_KEY = Set.of("pipeline");
    private static final Map<OperationType, Class<? extends OperationRequest>> DEBUG_REQUESTS = Map.of(
            OperationType.DEBUG_ATTACH, DebugAttachRequest.class, OperationType.DEBUG_CONFIGURE,
            DebugConfigureRequest.class, OperationType.DEBUG_SET_BREAKPOINTS, DebugSetBreakpointsRequest.class,
            OperationType.DEBUG_CONTROL, DebugControlRequest.class, OperationType.DEBUG_STACK_TRACE,
            DebugStackTraceRequest.class, OperationType.DEBUG_SCOPES, DebugScopesRequest.class,
            OperationType.DEBUG_VARIABLES, DebugVariablesRequest.class, OperationType.DEBUG_EVALUATE,
            DebugEvaluateRequest.class, OperationType.DEBUG_SOURCE, DebugSourceRequest.class,
            OperationType.DEBUG_DETACH, DebugDetachRequest.class);
    private static final Map<OperationType, Class<? extends OperationRequest>> PROJECT_DEFINITION_REQUESTS = Map.of(
            OperationType.SAVE_STATIC_MOUNT, SaveStaticMountRequest.class, OperationType.DELETE_STATIC_MOUNT,
            DeleteStaticMountRequest.class, OperationType.LIST_STATIC_MOUNTS, ListStaticMountsRequest.class,
            OperationType.SAVE_SHARED_MODULE, SaveSharedModuleRequest.class, OperationType.DELETE_SHARED_MODULE,
            DeleteSharedModuleRequest.class, OperationType.LIST_SHARED_MODULES, ListSharedModulesRequest.class,
            OperationType.DELETE_RESOURCE, DeleteResourceRequest.class, OperationType.LIST_RESOURCES,
            ListResourcesRequest.class);
    private static final Map<OperationType, Class<? extends OperationRequest>> FAULT_REQUESTS = Map.of(
            OperationType.ARM_FAULT, ArmFaultRequest.class, OperationType.AWAIT_FAULT, AwaitFaultRequest.class,
            OperationType.RELEASE_FAULT, ReleaseFaultRequest.class);
    private static final String UNREADABLE_FIELD = "a field has a value of the wrong type";
    private static final String CONDITION_FIELD = "condition";
    private static final Set<String> CONDITION_KEY = Set.of(CONDITION_FIELD);
    private static final String SET_FIELD = "set";
    private static final String UNSET_FIELD = "unset";
    private static final Set<String> SAVE_HAND_PARSED_KEYS = Set.of(CONDITION_FIELD, SET_FIELD, UNSET_FIELD);
    private static final String PHASE_FIELD = "phase";
    private static final Set<String> PHASE_KEY = Set.of(PHASE_FIELD);
    private static final String VALUE_FIELD = "value";
    private static final Set<String> VALUE_KEY = Set.of(VALUE_FIELD);
    private static final String FROM_FIELD = "fromField";
    private static final String OPERATOR_FIELD = "operator";
    private static final List<String> ASSIGNMENT_SOURCES = List.of(VALUE_FIELD, FROM_FIELD, OPERATOR_FIELD);

    public static OperationRequest parseRequest(final String message) throws InvalidRequestException {
        return parseRequest(message, Integer.MAX_VALUE);
    }

    public static OperationRequest parseRequest(final String message, final int maxTokens)
            throws InvalidRequestException {
        return parseRoot(() -> eJson.fromJson(message, JsonObject.class, Globals.MAX_REQUEST_NESTING_DEPTH, maxTokens));
    }

    public static OperationRequest parseRequest(final byte[] utf8, final int start, final int end, final int maxTokens)
            throws InvalidRequestException {
        return parseRoot(
                () -> eJson.fromJson(utf8, start, end, JsonObject.class, Globals.MAX_REQUEST_NESTING_DEPTH, maxTokens));
    }

    private static OperationRequest parseRoot(final Supplier<JsonObject> rootParser) throws InvalidRequestException {
        OperationType parsedType = null;
        try {
            final var root = rootParser.get();
            final var type = OperationType.valueOf(root.get("type").asJsonString().getValue());
            parsedType = type;
            final var request = switch (type) {
                case BULK_SAVE -> eJson.fromJson(root, BulkSaveRequest.class);
                case SAVE -> parseSaveRequest(root);
                case FIND_BY_ID -> eJson.fromJson(root, FindByIdRequest.class);
                case AGGREGATE -> parseAggregationRequest(root);
                case DELETE -> parseDeleteRequest(root);
                case CREATE_PROJECT -> eJson.fromJson(root, CreateProjectRequest.class);
                case DROP_PROJECT -> eJson.fromJson(root, DropProjectRequest.class);
                case LIST_PROJECTS -> eJson.fromJson(root, ListProjectsRequest.class);
                case CREATE_COLLECTION -> eJson.fromJson(root, CreateCollectionRequest.class);
                case LIST_COLLECTIONS -> eJson.fromJson(root, ListCollectionsRequest.class);
                case DROP_COLLECTION -> eJson.fromJson(root, DropCollectionRequest.class);
                case CREATE_INDEX -> eJson.fromJson(root, CreateIndexRequest.class);
                case DROP_INDEX -> eJson.fromJson(root, DropIndexRequest.class);
                case REINDEX -> eJson.fromJson(root, ReindexRequest.class);
                case SAVE_SCHEMA -> eJson.fromJson(root, SaveSchemaRequest.class);
                case DELETE_SCHEMA -> eJson.fromJson(root, DeleteSchemaRequest.class);
                case GET_SCHEMA -> eJson.fromJson(root, GetSchemaRequest.class);
                case CLOSE_CONNECTION -> eJson.fromJson(root, CloseConnectionRequest.class);
                case SERVER_INFO -> eJson.fromJson(root, ServerInfoRequest.class);
                case AUTHENTICATE -> eJson.fromJson(root, AuthenticateRequest.class);
                case CREATE_USER -> eJson.fromJson(root, CreateUserRequest.class);
                case DELETE_USER -> eJson.fromJson(root, DeleteUserRequest.class);
                case CHANGE_PERMISSIONS -> eJson.fromJson(root, ChangePermissionsRequest.class);
                case SET_PROJECT_OWNERS -> eJson.fromJson(root, SetProjectOwnersRequest.class);
                case SET_PROJECT_QUOTAS -> eJson.fromJson(root, SetProjectQuotasRequest.class);
                case LIST_USERS -> parseListUsersRequest(root);
                case SET_PASSWORD -> eJson.fromJson(root, SetPasswordRequest.class);
                case GET_PROJECT_STATS -> eJson.fromJson(root, GetProjectStatsRequest.class);
                case LISTEN -> parseListenRequest(root);
                case STOP_LISTEN -> eJson.fromJson(root, StopListenRequest.class);
                case START_TRANSACTION -> eJson.fromJson(root, StartTransactionRequest.class);
                case COMMIT_TRANSACTION -> eJson.fromJson(root, CommitTransactionRequest.class);
                case ROLLBACK_TRANSACTION -> eJson.fromJson(root, RollbackTransactionRequest.class);
                case RESOLVE_TRANSACTION -> eJson.fromJson(root, ResolveTransactionRequest.class);
                case LIST_TRANSACTIONS -> eJson.fromJson(root, ListTransactionsRequest.class);
                case LIST_SCRIPT_RUNS -> eJson.fromJson(root, ListScriptRunsRequest.class);
                case CANCEL_SCRIPT_RUN -> eJson.fromJson(root, CancelScriptRunRequest.class);
                case CLOSE_LIVE_STREAMS -> eJson.fromJson(root, CloseLiveStreamsRequest.class);
                case DEBUG_ATTACH, DEBUG_CONFIGURE, DEBUG_SET_BREAKPOINTS, DEBUG_CONTROL, DEBUG_STACK_TRACE,
                        DEBUG_SCOPES, DEBUG_VARIABLES, DEBUG_EVALUATE, DEBUG_SOURCE, DEBUG_DETACH ->
                    eJson.fromJson(root, DEBUG_REQUESTS.get(type));
                case LIST_TRIGGER_RUNS -> eJson.fromJson(root, ListTriggerRunsRequest.class);
                case RESOLVE_TRIGGER_RUN -> eJson.fromJson(root, ResolveTriggerRunRequest.class);
                case START_SNAPSHOT -> eJson.fromJson(root, StartSnapshotRequest.class);
                case READ_SNAPSHOT -> eJson.fromJson(root, ReadSnapshotRequest.class);
                case RELEASE_SNAPSHOT -> eJson.fromJson(root, ReleaseSnapshotRequest.class);
                case RUN_SCRIPT -> eJson.fromJson(root, RunScriptRequest.class);
                case SAVE_PROCEDURE -> eJson.fromJson(root, SaveProcedureRequest.class);
                case DELETE_PROCEDURE -> eJson.fromJson(root, DeleteProcedureRequest.class);
                case LIST_PROCEDURES -> eJson.fromJson(root, ListProceduresRequest.class);
                case CALL_PROCEDURE -> eJson.fromJson(root, CallProcedureRequest.class);
                case SAVE_TRIGGER -> eJson.fromJson(root, SaveTriggerRequest.class);
                case DELETE_TRIGGER -> eJson.fromJson(root, DeleteTriggerRequest.class);
                case LIST_TRIGGERS -> eJson.fromJson(root, ListTriggersRequest.class);
                case TEST_TRIGGER -> eJson.fromJson(root, TestTriggerRequest.class);
                case SAVE_SCHEDULE -> eJson.fromJson(root, SaveScheduleRequest.class);
                case DELETE_SCHEDULE -> eJson.fromJson(root, DeleteScheduleRequest.class);
                case LIST_SCHEDULES -> eJson.fromJson(root, ListSchedulesRequest.class);
                case SAVE_ENTRYPOINT -> eJson.fromJson(root, SaveEntrypointRequest.class);
                case DELETE_ENTRYPOINT -> eJson.fromJson(root, DeleteEntrypointRequest.class);
                case LIST_ENTRYPOINTS -> eJson.fromJson(root, ListEntrypointsRequest.class);
                case SAVE_STATIC_MOUNT, DELETE_STATIC_MOUNT, LIST_STATIC_MOUNTS, SAVE_SHARED_MODULE,
                        DELETE_SHARED_MODULE, LIST_SHARED_MODULES, DELETE_RESOURCE, LIST_RESOURCES ->
                    eJson.fromJson(root, PROJECT_DEFINITION_REQUESTS.get(type));
                case SAVE_RESOURCE -> parseSaveResourceRequest(root);
                case SAVE_MIDDLEWARE -> parseSaveMiddlewareRequest(root);
                case DELETE_MIDDLEWARE -> eJson.fromJson(root, DeleteMiddlewareRequest.class);
                case LIST_MIDDLEWARES -> eJson.fromJson(root, ListMiddlewaresRequest.class);
                case WRITE_FILE -> FileRequestBinding.write(root);
                case READ_FILE -> FileRequestBinding.read(root);
                case STAT_FILE -> eJson.fromJson(root, StatFileRequest.class);
                case LIST_FILES -> eJson.fromJson(root, ListFilesRequest.class);
                case DELETE_FILE -> eJson.fromJson(root, DeleteFileRequest.class);
                case MOVE_FILE -> eJson.fromJson(root, MoveFileRequest.class);
                case MAKE_DIRECTORY -> eJson.fromJson(root, MakeDirectoryRequest.class);
                case ARM_FAULT, AWAIT_FAULT, RELEASE_FAULT -> eJson.fromJson(root, FAULT_REQUESTS.get(type));
            };
            return Objects.requireNonNull(request, UNREADABLE_FIELD);
        } catch (Exception e) {
            throw new InvalidRequestException(parsedType, e);
        }
    }

    private static OperationRequest parseAggregationRequest(final JsonObject parsed) {
        final var aggRequest = eJson.fromJson(parsed, AggregateRequest.class, PIPELINE_KEY);
        aggRequest.setPipeline(parseAggregationSteps(parsed.get("pipeline").asJsonArray()));
        return aggRequest;
    }

    private static OperationRequest parseSaveRequest(final JsonObject parsed) {
        final var saveRequest = eJson.fromJson(parsed, SaveRequest.class, SAVE_HAND_PARSED_KEYS);
        if (saveRequest.getDocument() != null
                && saveRequest.getDocument().get(Globals.PK_FIELD) instanceof JsonString objectId) {
            saveRequest.set_id(objectId.getValue());
        }
        final var condition = parsed.get(CONDITION_FIELD);
        if (condition != null && !condition.isJsonNull()) {
            saveRequest.setCondition(recursiveParse(condition.asJsonObject()));
        }
        final var set = parsed.get(SET_FIELD);
        if (set != null && !set.isJsonNull()) {
            saveRequest.setSet(parseFieldAssignments(set.asJsonArray()));
        }
        final var unset = parsed.get(UNSET_FIELD);
        if (unset != null && !unset.isJsonNull()) {
            saveRequest.setUnset(parseFieldNames(unset.asJsonArray()));
        }
        return saveRequest;
    }

    private static List<String> parseFieldNames(final JsonArray names) {
        final var fields = new ArrayList<String>(names.size());
        for (final var name : names) {
            fields.add(name.isJsonNull() ? null : name.asJsonString().getValue());
        }
        return fields;
    }

    private static List<FieldAssignment> parseFieldAssignments(final JsonArray entries) {
        final var assignments = new ArrayList<FieldAssignment>(entries.size());
        for (final var entry : entries) {
            assignments.add(parseFieldAssignment(entry.asJsonObject()));
        }
        return assignments;
    }

    private static FieldAssignment parseFieldAssignment(final JsonObject entry) {
        final var fieldName = entry.get("field") instanceof JsonString name ? name.getValue() : null;
        final var sources = ASSIGNMENT_SOURCES.stream().filter(entry::has).toList();
        if (sources.size() != 1) {
            return new FieldAssignment.Ambiguous(fieldName);
        }
        final var source = sources.getFirst();
        final var given = entry.get(source);
        return switch (source) {
            case FROM_FIELD -> new FieldAssignment.FromField(fieldName, given.asJsonString().getValue());
            case OPERATOR_FIELD -> new FieldAssignment.Computed(fieldName, parseMidOperator(given.asJsonObject()));
            default -> new FieldAssignment.Literal(fieldName, given);
        };
    }

    private static OperationRequest parseSaveMiddlewareRequest(final JsonObject parsed) {
        final var request = eJson.fromJson(parsed, SaveMiddlewareRequest.class, PHASE_KEY);
        final var phase = parsed.get(PHASE_FIELD);
        if (phase != null && phase.isJsonString()) {
            request.setPhase(MiddlewarePhase.parse(phase.asJsonString().getValue()));
        }
        return request;
    }

    private static OperationRequest parseSaveResourceRequest(final JsonObject parsed) {
        final var request = eJson.fromJson(parsed, SaveResourceRequest.class, VALUE_KEY);
        request.setValue(parsed.get(VALUE_FIELD));
        return request;
    }

    private static OperationRequest parseDeleteRequest(final JsonObject parsed) {
        final var deleteRequest = eJson.fromJson(parsed, DeleteRequest.class, CONDITION_KEY);
        final var condition = parsed.get(CONDITION_FIELD);
        if (condition != null && !condition.isJsonNull()) {
            deleteRequest.setCondition(recursiveParse(condition.asJsonObject()));
        }
        return deleteRequest;
    }

    private static OperationRequest parseListenRequest(final JsonObject parsed) {
        final var listenRequest = eJson.fromJson(parsed, ListenRequest.class, PIPELINE_KEY);
        final var stepsElement = parsed.get("pipeline");
        if (stepsElement == null || stepsElement.isJsonNull()) {
            return listenRequest;
        }
        final var jsonArray = stepsElement.asJsonArray();
        listenRequest.setPipeline(jsonArray.isEmpty() ? new ArrayList<>() : parseAggregationSteps(jsonArray));
        return listenRequest;
    }

    private static List<BaseAggregationStep> parseAggregationSteps(final JsonArray jsonArray) {
        final var steps = new ArrayList<BaseAggregationStep>(jsonArray.size());
        for (var i = 0; i < jsonArray.size(); i++) {
            final var typeName = jsonArray.get(i).asJsonObject().get("type").asJsonString().getValue();
            steps.add(parseAggregationStep(AggregationStepType.valueOf(typeName), jsonArray, i));
        }
        return steps;
    }

    private static BaseAggregationStep parseAggregationStep(final AggregationStepType type, final JsonArray jsonArray,
            final int index) {
        final var obj = jsonArray.get(index).asJsonObject();
        return switch (type) {
            case FILTER -> parseFilterStep(obj);
            case MAP -> parseMapStep(obj);
            case GROUP_BY -> eJson.fromJson(obj, GroupByAggregationStep.class);
            case JOIN -> eJson.fromJson(obj, JoinAggregationStep.class);
            case COUNT -> eJson.fromJson(obj, CountAggregationStep.class);
            case DISTINCT -> eJson.fromJson(obj, DistinctAggregationStep.class);
            case LIMIT -> eJson.fromJson(obj, LimitAggregationStep.class);
            case SKIP -> eJson.fromJson(obj, SkipAggregationStep.class);
            case SORT -> eJson.fromJson(obj, SortAggregationStep.class);
            case REDUCE -> parseReduceStep(obj);
        };
    }

    // Hand-written rather than eJson.fromJson: the step carries a raw JsonBaseElement initial value
    // alongside the source, which the reflective path would try to bind to a concrete type.
    private static BaseAggregationStep parseReduceStep(final JsonObject obj) {
        final var script = obj.get("script").asJsonString().getValue();
        final var initialValue = obj.get("initialValue");
        final var resultField = obj.get("resultField");
        return new ReduceAggregationStep(script, initialValue,
                resultField == null || resultField.isJsonNull() ? null : resultField.asJsonString().getValue());
    }

    private static BaseAggregationStep parseMapStep(final JsonObject obj) {
        final var operators = obj.get("operators").asJsonArray();
        return new MapAggregationStep(parseMapOperators(operators));
    }

    private static List<MapOperator> parseMapOperators(final JsonArray arr) {
        final var mapOperators = new ArrayList<MapOperator>();
        for (var mapStep : arr.asList()) {
            final var mapStepObj = mapStep.asJsonObject();
            final var condition = mapStepObj.get("condition");
            BaseOperator parsedCondition = null;
            if (condition != null && !condition.isJsonNull()) {
                parsedCondition = recursiveParse(condition.asJsonObject());
            }
            final var fieldName = mapStepObj.get("field").asJsonString().getValue();
            final var operator = mapStepObj.get("operator");
            final var hasOperator = operator != null && !operator.isJsonNull();
            final var parsed = switch (mapOperatorType(mapStepObj.get("type"), hasOperator)) {
                case ADD_FIELD -> new AddFieldMapOperator(fieldName, parsedCondition,
                        hasOperator ? parseMidOperator(operator.asJsonObject()) : null);
                case REMOVE_FIELD -> new RemoveFieldMapOperator(fieldName, parsedCondition, hasOperator);
            };
            mapOperators.add(parsed);
        }
        return mapOperators;
    }

    private static MapOperatorType mapOperatorType(final JsonBaseElement type, final boolean hasOperator) {
        if (type == null || type.isJsonNull()) {
            return hasOperator ? MapOperatorType.ADD_FIELD : MapOperatorType.REMOVE_FIELD;
        }
        return MapOperatorType.valueOf(type.asJsonString().getValue());
    }

    private static BaseMidOperator parseMidOperator(final JsonObject obj) {
        final var midOperationType = eJson.fromJson(obj.get("type"), MidOperatorType.class);
        return switch (midOperationType) {
            case AVG, SUM, SUBTRACT, MAX, MIN, MULTIPLY, DIVIDE, POW, ROOT, CONCAT ->
                new ArrayParamMidOperator(midOperationType, obj.get("operands").asJsonArray());
            case ABS, SIZE -> new OneParamMidOperator(midOperationType, obj.get("operand").asJsonString().getValue());
            case CAST -> {
                final var toType = eJson.fromJson(obj.get("toType"), CastToType.class);
                if (toType == CastToType.CUSTOM) {
                    yield new CastMidOperator(obj.get("field").asJsonString().getValue(),
                            obj.get("customTypeName").asJsonString().getValue());
                }
                yield new CastMidOperator(obj.get("field").asJsonString().getValue(), toType);
            }
            case SCRIPT -> new ScriptMidOperator(obj.get("script").asJsonString().getValue());
        };
    }

    private static BaseAggregationStep parseFilterStep(final JsonObject obj) {
        final var operator = obj.get("operator").asJsonObject();
        return new FilterAggregationStep(recursiveParse(operator));
    }

    private static BaseOperator recursiveParse(final JsonObject operator) {
        BaseOperator parsedOperator;
        if (operator.has("fieldOperatorType")) {
            parsedOperator = parseFieldOperator(operator);
        } else if (operator.has("script")) {
            // Checked before the conjunction fallback, or a malformed script operator is read as one.
            parsedOperator = new ScriptOperator(operator.get("script").asJsonString().getValue());
        } else if (operator.has("customOperatorName")) {
            final var customOperatorName = operator.get("customOperatorName").asJsonString().getValue();
            final var fieldName = operator.get("field").asJsonString().getValue();
            final var fieldValue = operator.get("value");
            parsedOperator = new CustomOperator(customOperatorName, fieldName, fieldValue, operator);
        } else {
            final var conjunctionType = eJson.fromJson(operator.get("conjunctionType"), ConjunctionOperatorType.class);
            final var operators = operator.get("operators").asJsonArray().asList().stream().map(element -> {
                try {
                    return recursiveParse(element.asJsonObject());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }).toList();
            parsedOperator = new ConjunctionOperator(conjunctionType, operators);
        }
        return parsedOperator;
    }

    private static FieldOperator parseFieldOperator(final JsonObject operator) {
        final var fieldName = operator.get("field").asJsonString().getValue();
        final var fieldValue = operator.get("value");
        final var operatorType = eJson.fromJson(operator.get("fieldOperatorType"), FieldOperatorType.class);
        return switch (operatorType) {
            case REGEX -> new RegexFieldOperator(fieldName, fieldValue, flagsOf(operator));
            case TEXT -> new TextFieldOperator(fieldName, fieldValue, textMatchOf(operator),
                    isPresent(operator, "prefix") && operator.get("prefix").asJsonBoolean().getValue());
            default -> new FieldOperator(operatorType, fieldName, fieldValue);
        };
    }

    private static boolean isPresent(final JsonObject obj, final String key) {
        final var element = obj.get(key);
        return element != null && !element.isJsonNull();
    }

    private static String flagsOf(final JsonObject operator) {
        return isPresent(operator, "flags") ? operator.get("flags").asJsonString().getValue() : null;
    }

    private static TextMatchMode textMatchOf(final JsonObject operator) {
        if (!isPresent(operator, "match")) {
            return null;
        }
        final var match = eJson.fromJson(operator.get("match"), TextMatchMode.class);
        if (match == null) {
            throw new IllegalArgumentException("TEXT match must be ALL, ANY or PHRASE");
        }
        return match;
    }

    private static ListUsersRequest parseListUsersRequest(final JsonObject parsed) {
        final var req = eJson.fromJson(parsed, ListUsersRequest.class);
        final var stepsEl = parsed.get("pipeline");
        if (stepsEl == null || stepsEl.isJsonNull()) {
            return req;
        }
        final var jsonArray = stepsEl.asJsonArray();
        if (jsonArray.asList().isEmpty()) {
            return req;
        }
        final var roughSteps = req.getPipeline();
        if (roughSteps == null || roughSteps.isEmpty()) {
            return req;
        }
        final var steps = new ArrayList<BaseAggregationStep>();
        for (var i = 0; i < roughSteps.size(); i++) {
            steps.add(parseAggregationStep(roughSteps.get(i).getType(), jsonArray, i));
        }
        req.setPipeline(steps);
        return req;
    }
}
