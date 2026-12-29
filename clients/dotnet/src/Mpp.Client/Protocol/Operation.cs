using System;
using System.Collections.Frozen;
using System.Collections.Generic;
using System.Linq;

namespace Mpp.Client.Protocol;

public sealed class Operation
{
    public static readonly Operation BulkSave = new("BULK_SAVE", OperationScope.Collection, false, true);
    public static readonly Operation Save = new("SAVE", OperationScope.Collection, false, true);
    public static readonly Operation FindById = new("FIND_BY_ID", OperationScope.Collection, false, true);
    public static readonly Operation Aggregate = new("AGGREGATE", OperationScope.Collection, false, true);
    public static readonly Operation Delete = new("DELETE", OperationScope.Collection, false, true);
    public static readonly Operation CreateProject = new("CREATE_PROJECT", OperationScope.Project, false, false);
    public static readonly Operation DropProject = new("DROP_PROJECT", OperationScope.Project, false, false);
    public static readonly Operation ListProjects = new("LIST_PROJECTS", OperationScope.None, false, false);
    public static readonly Operation CreateCollection = new("CREATE_COLLECTION", OperationScope.Collection, false, false);
    public static readonly Operation DropCollection = new("DROP_COLLECTION", OperationScope.Collection, false, false);
    public static readonly Operation ListCollections = new("LIST_COLLECTIONS", OperationScope.Project, false, false);
    public static readonly Operation CreateIndex = new("CREATE_INDEX", OperationScope.Collection, false, false);
    public static readonly Operation DropIndex = new("DROP_INDEX", OperationScope.Collection, false, false);
    public static readonly Operation Reindex = new("REINDEX", OperationScope.Collection, false, false);
    public static readonly Operation SaveSchema = new("SAVE_SCHEMA", OperationScope.Collection, false, false);
    public static readonly Operation DeleteSchema = new("DELETE_SCHEMA", OperationScope.Collection, false, false);
    public static readonly Operation GetSchema = new("GET_SCHEMA", OperationScope.Collection, false, false);
    public static readonly Operation CloseConnection = new("CLOSE_CONNECTION", OperationScope.None, false, true);
    public static readonly Operation ServerInfo = new("SERVER_INFO", OperationScope.None, false, true);
    public static readonly Operation Authenticate = new("AUTHENTICATE", OperationScope.None, false, false);
    public static readonly Operation CreateUser = new("CREATE_USER", OperationScope.None, true, false);
    public static readonly Operation DeleteUser = new("DELETE_USER", OperationScope.None, true, false);
    public static readonly Operation ChangePermissions = new("CHANGE_PERMISSIONS", OperationScope.None, true, false);
    public static readonly Operation SetProjectOwners = new("SET_PROJECT_OWNERS", OperationScope.Project, true, false);
    public static readonly Operation SetProjectQuotas = new("SET_PROJECT_QUOTAS", OperationScope.Project, false, false);
    public static readonly Operation ListUsers = new("LIST_USERS", OperationScope.None, true, false);
    public static readonly Operation SetPassword = new("SET_PASSWORD", OperationScope.None, false, false);
    public static readonly Operation GetProjectStats = new("GET_PROJECT_STATS", OperationScope.Project, false, false);
    public static readonly Operation Listen = new("LISTEN", OperationScope.Collection, false, false);
    public static readonly Operation StopListen = new("STOP_LISTEN", OperationScope.None, false, false);
    public static readonly Operation StartTransaction = new("START_TRANSACTION", OperationScope.None, false, true);
    public static readonly Operation CommitTransaction = new("COMMIT_TRANSACTION", OperationScope.None, false, true);
    public static readonly Operation RollbackTransaction = new("ROLLBACK_TRANSACTION", OperationScope.None, false, true);
    public static readonly Operation ResolveTransaction = new("RESOLVE_TRANSACTION", OperationScope.None, true, false);
    public static readonly Operation ListTransactions = new("LIST_TRANSACTIONS", OperationScope.None, true, false);
    public static readonly Operation RunScript = new("RUN_SCRIPT", OperationScope.Project, false, false);
    public static readonly Operation SaveProcedure = new("SAVE_PROCEDURE", OperationScope.Project, false, false);
    public static readonly Operation DeleteProcedure = new("DELETE_PROCEDURE", OperationScope.Project, false, false);
    public static readonly Operation ListProcedures = new("LIST_PROCEDURES", OperationScope.Project, false, false);
    public static readonly Operation CallProcedure = new("CALL_PROCEDURE", OperationScope.Project, false, false);
    public static readonly Operation SaveTrigger = new("SAVE_TRIGGER", OperationScope.Collection, false, false);
    public static readonly Operation DeleteTrigger = new("DELETE_TRIGGER", OperationScope.Collection, false, false);
    public static readonly Operation ListTriggers = new("LIST_TRIGGERS", OperationScope.OptionalCollection, false, false);
    public static readonly Operation SaveSchedule = new("SAVE_SCHEDULE", OperationScope.Project, false, false);
    public static readonly Operation DeleteSchedule = new("DELETE_SCHEDULE", OperationScope.Project, false, false);
    public static readonly Operation ListSchedules = new("LIST_SCHEDULES", OperationScope.Project, false, false);
    public static readonly Operation SaveEntrypoint = new("SAVE_ENTRYPOINT", OperationScope.Project, false, false);
    public static readonly Operation DeleteEntrypoint = new("DELETE_ENTRYPOINT", OperationScope.Project, false, false);
    public static readonly Operation ListEntrypoints = new("LIST_ENTRYPOINTS", OperationScope.Project, false, false);
    public static readonly Operation SaveMiddleware = new("SAVE_MIDDLEWARE", OperationScope.Project, false, false);
    public static readonly Operation DeleteMiddleware = new("DELETE_MIDDLEWARE", OperationScope.Project, false, false);
    public static readonly Operation ListMiddlewares = new("LIST_MIDDLEWARES", OperationScope.Project, false, false);
    public static readonly Operation SaveStaticMount = new("SAVE_STATIC_MOUNT", OperationScope.Project, false, false);
    public static readonly Operation DeleteStaticMount = new("DELETE_STATIC_MOUNT", OperationScope.Project, false, false);
    public static readonly Operation ListStaticMounts = new("LIST_STATIC_MOUNTS", OperationScope.Project, false, false);
    public static readonly Operation SaveSharedModule = new("SAVE_SHARED_MODULE", OperationScope.None, true, false);
    public static readonly Operation DeleteSharedModule = new("DELETE_SHARED_MODULE", OperationScope.None, true, false);
    public static readonly Operation ListSharedModules = new("LIST_SHARED_MODULES", OperationScope.None, false, false);
    public static readonly Operation SaveResource = new("SAVE_RESOURCE", OperationScope.Project, false, false);
    public static readonly Operation DeleteResource = new("DELETE_RESOURCE", OperationScope.Project, false, false);
    public static readonly Operation ListResources = new("LIST_RESOURCES", OperationScope.Project, false, false);
    public static readonly Operation WriteFile = new("WRITE_FILE", OperationScope.Project, false, false);
    public static readonly Operation ReadFile = new("READ_FILE", OperationScope.Project, false, true);
    public static readonly Operation StatFile = new("STAT_FILE", OperationScope.Project, false, true);
    public static readonly Operation ListFiles = new("LIST_FILES", OperationScope.Project, false, true);
    public static readonly Operation DeleteFile = new("DELETE_FILE", OperationScope.Project, false, false);
    public static readonly Operation MoveFile = new("MOVE_FILE", OperationScope.Project, false, false);
    public static readonly Operation MakeDirectory = new("MAKE_DIRECTORY", OperationScope.Project, false, false);
    public static readonly Operation ListScriptRuns = new("LIST_SCRIPT_RUNS", OperationScope.None, true, false);
    public static readonly Operation CancelScriptRun = new("CANCEL_SCRIPT_RUN", OperationScope.None, true, false);
    public static readonly Operation CloseLiveStreams = new("CLOSE_LIVE_STREAMS", OperationScope.Project, false, false);
    public static readonly Operation DebugAttach = new("DEBUG_ATTACH", OperationScope.Project, false, false);
    public static readonly Operation DebugConfigure = new("DEBUG_CONFIGURE", OperationScope.None, false, false);
    public static readonly Operation DebugSetBreakpoints = new("DEBUG_SET_BREAKPOINTS", OperationScope.None, false, false);
    public static readonly Operation DebugControl = new("DEBUG_CONTROL", OperationScope.None, false, false);
    public static readonly Operation DebugStackTrace = new("DEBUG_STACK_TRACE", OperationScope.None, false, false);
    public static readonly Operation DebugScopes = new("DEBUG_SCOPES", OperationScope.None, false, false);
    public static readonly Operation DebugVariables = new("DEBUG_VARIABLES", OperationScope.None, false, false);
    public static readonly Operation DebugEvaluate = new("DEBUG_EVALUATE", OperationScope.None, false, false);
    public static readonly Operation DebugSource = new("DEBUG_SOURCE", OperationScope.None, false, false);
    public static readonly Operation DebugDetach = new("DEBUG_DETACH", OperationScope.None, false, false);
    public static readonly Operation TestTrigger = new("TEST_TRIGGER", OperationScope.Collection, false, false);
    public static readonly Operation ListTriggerRuns = new("LIST_TRIGGER_RUNS", OperationScope.None, true, false);
    public static readonly Operation ResolveTriggerRun = new("RESOLVE_TRIGGER_RUN", OperationScope.None, true, false);

    private static readonly FrozenDictionary<string, Operation> ByName = typeof(Operation)
        .GetFields(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Static)
        .Where(field => field.FieldType == typeof(Operation))
        .Select(field => (Operation)field.GetValue(null)!)
        .ToFrozenDictionary(operation => operation.Name, StringComparer.Ordinal);

    private Operation(string name, OperationScope scope, bool adminOnly, bool allowedInTransaction)
    {
        Name = name;
        Scope = scope;
        AdminOnly = adminOnly;
        AllowedInTransaction = allowedInTransaction;
        IsRead = name is "FIND_BY_ID" or "AGGREGATE" or "SERVER_INFO" or "READ_FILE" or "STAT_FILE"
            || name.StartsWith("LIST_", StringComparison.Ordinal)
            || name.StartsWith("GET_", StringComparison.Ordinal);
    }

    public string Name { get; }

    public OperationScope Scope { get; }

    public bool AdminOnly { get; }

    public bool AllowedInTransaction { get; }

    public bool IsRead { get; }

    public static IReadOnlyCollection<Operation> All => ByName.Values;

    public static Operation? Of(string? name) =>
        name is not null && ByName.TryGetValue(name, out var operation) ? operation : null;

    public override string ToString() => Name;
}
