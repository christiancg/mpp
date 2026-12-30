using System;
using System.Collections.Generic;
using System.Collections.Immutable;
using System.Linq;
using System.Text.Json.Nodes;
using Mpp.Client.Admin;
using Mpp.Client.Query;
using Mpp.Client.Scripting;
using static Mpp.Client.Internal.RequestEncoder;

namespace Mpp.Client.Internal;

internal sealed class ScriptRequestEncoder(RequestEncoder encoder)
{
    public static JsonObject RunScript(string project, string script, Document? args) =>
        Args(With(Request("RUN_SCRIPT", project), "script", script), args);

    public static JsonObject SaveProcedure(string project, ProcedureDefinition procedure)
    {
        var frame = Request("SAVE_PROCEDURE", project);
        frame["name"] = procedure.Name;
        frame["source"] = procedure.Source;
        Optional(frame, "description", procedure.Description);
        Optional(frame, "enabled", procedure.Enabled);
        Optional(frame, "ifVersion", procedure.IfVersion);
        return frame;
    }

    public static JsonObject DeleteProcedure(string project, string name) =>
        With(Request("DELETE_PROCEDURE", project), "name", name);

    public static JsonObject ListProcedures(string project, bool? includeSource) =>
        Optional(Request("LIST_PROCEDURES", project), "includeSource", includeSource);

    public static JsonObject CallProcedure(string project, string name, Document? args) =>
        Args(With(Request("CALL_PROCEDURE", project), "name", name), args);

    public static JsonObject SaveSharedModule(SharedModuleDefinition module)
    {
        ArgumentNullException.ThrowIfNull(module);
        var everyProject = module.AllProjects == true;
        if (everyProject == module.Projects is { Count: > 0 })
        {
            throw new ArgumentException("a shared module takes exactly one of AllProjects and a non-empty Projects", nameof(module));
        }
        var frame = Request("SAVE_SHARED_MODULE");
        frame["name"] = module.Name;
        frame["source"] = module.Source;
        Optional(frame, "description", module.Description);
        if (everyProject)
        {
            frame["allProjects"] = true;
        }
        else
        {
            frame["projects"] = Strings(module.Projects!);
        }
        Optional(frame, "enabled", module.Enabled);
        Optional(frame, "ifVersion", module.IfVersion);
        return frame;
    }

    public static JsonObject DeleteSharedModule(string name) => With(Request("DELETE_SHARED_MODULE"), "name", name);

    public static JsonObject ListSharedModules(string? project, bool includeSource)
    {
        var frame = Request("LIST_SHARED_MODULES", project is null ? null : Names.Project(project));
        return includeSource ? With(frame, "includeSource", true) : frame;
    }

    public static JsonObject SaveResource(string project, ResourceDefinition resource, TimeZoneInfo? zone)
    {
        ArgumentNullException.ThrowIfNull(resource);
        RequireKindFields(resource);
        var frame = Request("SAVE_RESOURCE", project);
        frame["name"] = resource.Name;
        frame["kind"] = WireNames.Upper(resource.Kind.ToString());
        Optional(frame, "value", DocumentValues.Encode(resource.Value, "value", zone));
        Optional(frame, "source", resource.Source);
        Optional(frame, "options", Options(resource.Options));
        Optional(frame, "description", resource.Description);
        Optional(frame, "enabled", resource.Enabled);
        Optional(frame, "ifVersion", resource.IfVersion);
        return frame;
    }

    public static JsonObject DeleteResource(string project, string name) =>
        With(Request("DELETE_RESOURCE", project), "name", name);

    public static JsonObject ListResources(string project, IEnumerable<string>? names, bool includeValues)
    {
        var frame = Optional(Request("LIST_RESOURCES", project), "names", names is null ? null : Strings(names));
        return includeValues ? With(frame, "includeValues", true) : frame;
    }

    public static JsonObject SaveTrigger(string project, string collection, TriggerDefinition trigger)
    {
        if (trigger.Events.Count == 0)
        {
            throw new ArgumentException("a trigger needs at least one event", nameof(trigger));
        }
        var frame = Request("SAVE_TRIGGER", project, collection);
        frame["name"] = trigger.Name;
        frame["events"] = Strings(trigger.Events.Select(triggerEvent => WireNames.Upper(triggerEvent.ToString())));
        frame["procedureName"] = trigger.ProcedureName;
        Optional(frame, "timing", Upper(trigger.Timing));
        Optional(frame, "mode", Upper(trigger.Mode));
        Optional(frame, "allowCascade", trigger.AllowCascade);
        Optional(frame, "timeoutMs", Millis(trigger.Timeout));
        Optional(frame, "enabled", trigger.Enabled);
        Optional(frame, "ifVersion", trigger.IfVersion);
        return frame;
    }

    public static JsonObject DeleteTrigger(string project, string collection, string name) =>
        With(Request("DELETE_TRIGGER", project, collection), "name", name);

    public static JsonObject ListTriggers(string project, string? collection) => Request("LIST_TRIGGERS", project, collection);

    public static JsonObject TestTrigger(string project, string collection, string name, TriggerEvent triggerEvent, Document document)
    {
        var frame = Request("TEST_TRIGGER", project, collection);
        frame["name"] = name;
        frame["event"] = WireNames.Upper(triggerEvent.ToString());
        frame["document"] = Document(document);
        return frame;
    }

    public static JsonObject SaveSchedule(string project, ScheduleDefinition schedule)
    {
        if (schedule.Cron is null == schedule.Interval is null)
        {
            throw new ArgumentException("a schedule takes exactly one of Cron and Interval", nameof(schedule));
        }
        var frame = Request("SAVE_SCHEDULE", project);
        frame["name"] = schedule.Name;
        frame["procedureName"] = schedule.ProcedureName;
        Optional(frame, "cron", schedule.Cron);
        Optional(frame, "intervalMs", Millis(schedule.Interval));
        Args(frame, schedule.Args);
        Optional(frame, "timeoutMs", Millis(schedule.Timeout));
        Optional(frame, "description", schedule.Description);
        Optional(frame, "enabled", schedule.Enabled);
        Optional(frame, "ifVersion", schedule.IfVersion);
        return frame;
    }

    public static JsonObject DeleteSchedule(string project, string name) =>
        With(Request("DELETE_SCHEDULE", project), "name", name);

    public static JsonObject ListSchedules(string project, bool? includeArgs) =>
        Optional(Request("LIST_SCHEDULES", project), "includeArgs", includeArgs);

    public static JsonObject SaveEntrypoint(string project, EntrypointDefinition entrypoint)
    {
        RequireOneProcedure("an entrypoint", entrypoint.ProcedureName, entrypoint.Procedure, nameof(entrypoint));
        var frame = Request("SAVE_ENTRYPOINT", project);
        frame["name"] = entrypoint.Name;
        frame["method"] = WireNames.Upper(entrypoint.Method.ToString());
        frame["path"] = entrypoint.Path;
        Optional(frame, "procedureName", entrypoint.ProcedureName);
        Optional(frame, "procedure", InlineProcedure(entrypoint.Procedure));
        Optional(frame, "timeoutMs", Millis(entrypoint.Timeout));
        Optional(frame, "live", entrypoint.Live);
        Optional(frame, "description", entrypoint.Description);
        Optional(frame, "enabled", entrypoint.Enabled);
        Optional(frame, "ifVersion", entrypoint.IfVersion);
        return frame;
    }

    public static JsonObject DeleteEntrypoint(string project, string name) =>
        With(Request("DELETE_ENTRYPOINT", project), "name", name);

    public static JsonObject ListEntrypoints(string project) => Request("LIST_ENTRYPOINTS", project);

    public static JsonObject CloseLiveStreams(string? project, string? entrypointName) =>
        Optional(Request("CLOSE_LIVE_STREAMS", project), "entrypointName", entrypointName);

    public static JsonObject SaveMiddleware(string project, MiddlewareDefinition middleware)
    {
        RequireOneProcedure("a middleware", middleware.ProcedureName, middleware.Procedure, nameof(middleware));
        var frame = Request("SAVE_MIDDLEWARE", project);
        frame["name"] = middleware.Name;
        frame["phase"] = WireNames.Upper(middleware.Phase.ToString());
        Optional(frame, "order", middleware.Order);
        Optional(frame, "match", Match(middleware.Match));
        Optional(frame, "procedureName", middleware.ProcedureName);
        Optional(frame, "procedure", InlineProcedure(middleware.Procedure));
        Optional(frame, "timeoutMs", Millis(middleware.Timeout));
        Optional(frame, "description", middleware.Description);
        Optional(frame, "enabled", middleware.Enabled);
        Optional(frame, "ifVersion", middleware.IfVersion);
        return frame;
    }

    public static JsonObject DeleteMiddleware(string project, string name) =>
        With(Request("DELETE_MIDDLEWARE", project), "name", name);

    public static JsonObject ListMiddlewares(string project) => Request("LIST_MIDDLEWARES", project);

    public static JsonObject CancelScriptRun(string runId) => With(Request("CANCEL_SCRIPT_RUN"), "runId", runId);

    public static JsonObject ListTriggerRuns(TriggerRunStatus? status) =>
        Optional(Request("LIST_TRIGGER_RUNS"), "status", status is null ? null : WireNames.Upper(status.ToString()!));

    public static JsonObject ResolveTriggerRun(string triggerRunId, TriggerRunDecision decision) =>
        With(With(Request("RESOLVE_TRIGGER_RUN"), "triggerRunId", triggerRunId), "decision", WireNames.Upper(decision.ToString()));

    public static JsonObject ResolveTransaction(string transactionId, TransactionDecision decision) =>
        With(With(Request("RESOLVE_TRANSACTION"), "transactionId", transactionId), "decision", WireNames.Upper(decision.ToString()));

    public static JsonObject CreateUser(string username, string password, Permissions? granted)
    {
        var frame = Request("CREATE_USER");
        frame["username"] = username;
        frame["password"] = password;
        return granted is null ? frame : Grant(frame, granted);
    }

    public static JsonObject DeleteUser(string username) => With(Request("DELETE_USER"), "username", username);

    public static JsonObject ChangePermissions(string username, Permissions granted) =>
        Grant(With(Request("CHANGE_PERMISSIONS"), "username", username), granted);

    public static JsonObject SetPassword(string username, string? currentPassword, string newPassword)
    {
        var frame = With(Request("SET_PASSWORD"), "username", username);
        Optional(frame, "currentPassword", currentPassword);
        frame["newPassword"] = newPassword;
        return frame;
    }

    public JsonObject ListUsers(ImmutableArray<PipelineStep> steps) =>
        steps.IsEmpty ? Request("LIST_USERS") : With(Request("LIST_USERS"), "pipeline", encoder.Pipeline.Steps(steps));

    private static JsonObject Grant(JsonObject frame, Permissions granted)
    {
        frame["admin"] = granted.Admin;
        frame["globalPermissions"] = Strings(granted.GlobalPermissions.Select(permission => WireNames.Upper(permission.ToString())));
        frame["projectPermissions"] = Grants(granted.ProjectPermissions);
        frame["collectionPermissions"] = Grants(granted.CollectionPermissions);
        frame["scriptPermissions"] = Grants(granted.ScriptPermissions);
        return frame;
    }

    private static JsonObject Grants<TPermission>(IReadOnlyDictionary<string, TPermission> grants)
        where TPermission : struct, Enum
    {
        var encoded = new JsonObject();
        foreach (var (key, permission) in grants)
        {
            encoded[key] = WireNames.Upper(permission.ToString());
        }
        return encoded;
    }

    private static void RequireOneProcedure(string kind, string? procedureName, ProcedureDefinition? procedure, string parameter)
    {
        if (procedureName is null == procedure is null)
        {
            throw new ArgumentException($"{kind} takes exactly one of ProcedureName and Procedure", parameter);
        }
    }

    private static void RequireKindFields(ResourceDefinition resource)
    {
        var refusal = resource.Kind switch
        {
            ResourceKind.Service when resource.Source is null || resource.Value is not null => "a service resource takes a Source and no Value",
            ResourceKind.Service => null,
            _ when resource.Source is not null || resource.Options is not null => "only a service resource takes a Source or Options",
            ResourceKind.Config when resource.Value is null => "a config resource takes a Value",
            _ => null,
        };
        if (refusal is not null)
        {
            throw new ArgumentException(refusal, nameof(resource));
        }
    }

    private static JsonObject? Options(ServiceOptions? options)
    {
        if (options is null)
        {
            return null;
        }
        var encoded = new JsonObject();
        Optional(encoded, "idleTimeoutMs", Millis(options.IdleTimeout));
        Optional(encoded, "callTimeoutMs", Millis(options.CallTimeout));
        Optional(encoded, "maxPendingCalls", options.MaxPendingCalls);
        return encoded;
    }

    private static JsonObject? Match(MiddlewareMatch? match)
    {
        if (match is null)
        {
            return null;
        }
        var encoded = Criteria(new MiddlewareCriteria
        {
            Methods = match.Methods,
            PathPrefix = match.PathPrefix,
            Entrypoints = match.Entrypoints,
            Targets = match.Targets,
        });
        if (match.Exclude is { } exclude)
        {
            encoded["exclude"] = new JsonArray([.. exclude.Select<MiddlewareCriteria, JsonNode>(Criteria)]);
        }
        return encoded;
    }

    private static JsonObject Criteria(MiddlewareCriteria criteria)
    {
        var encoded = new JsonObject();
        Optional(encoded, "methods", criteria.Methods is null ? null : Strings(criteria.Methods.Select(method => WireNames.Upper(method.ToString()))));
        Optional(encoded, "pathPrefix", criteria.PathPrefix);
        Optional(encoded, "entrypoints", criteria.Entrypoints is null ? null : Strings(criteria.Entrypoints));
        Optional(encoded, "targets", criteria.Targets is null ? null : Strings(criteria.Targets.Select(target => WireNames.Upper(target.ToString()))));
        return encoded;
    }

    private static JsonObject? InlineProcedure(ProcedureDefinition? procedure)
    {
        if (procedure is null)
        {
            return null;
        }
        var inline = new JsonObject { ["name"] = procedure.Name, ["source"] = procedure.Source };
        Optional(inline, "description", procedure.Description);
        Optional(inline, "enabled", procedure.Enabled);
        Optional(inline, "ifVersion", procedure.IfVersion);
        return inline;
    }

    private static JsonObject Args(JsonObject frame, Document? args) => args is null ? frame : With(frame, "args", Document(args));

    private static JsonObject Optional(JsonObject frame, string field, JsonNode? value) =>
        value is null ? frame : With(frame, field, value);

    private static long? Millis(TimeSpan? duration) => duration is { } value ? (long)value.TotalMilliseconds : null;

    private static string? Upper<TEnum>(TEnum? value)
        where TEnum : struct, Enum =>
        value is { } known ? WireNames.Upper(known.ToString()) : null;
}
