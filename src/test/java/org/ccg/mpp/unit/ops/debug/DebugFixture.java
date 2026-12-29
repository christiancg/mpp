package org.ccg.mpp.unit.ops.debug;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.CompiledProcedureCache;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.ScriptRunRegistry;
import org.ccg.mpp.ops.debug.DebugSessions;
import org.ccg.mpp.ops.req.CallProcedureRequest;
import org.ccg.mpp.ops.req.DebugAttachRequest;
import org.ccg.mpp.ops.req.DebugBreakpointSpec;
import org.ccg.mpp.ops.req.DebugControlRequest;
import org.ccg.mpp.ops.req.DebugSetBreakpointsRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.resp.DebugAttachResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;

final class DebugFixture {
    static final String ADMIN = "dbgadmin";
    static final String DEVELOPER = "dbgdev";
    static final String RUNNER = "dbgrunner";
    static final String LIBRARY = """
            export function double(x) {
                const y = x * 2;
                return y;
            }
            """;
    static final String TARGET = """
            import { double } from "procedures/dbglib";
            import args from "args";
            const start = args.n;
            const value = double(start);
            return value + 1;
            """;
    static final List<ConfigKey> TOUCHED_KEYS = List.of(ConfigKey.SCRIPT_DEBUG_ENABLED,
            ConfigKey.SCRIPT_DEBUG_MAX_SESSIONS, ConfigKey.SCRIPT_DEBUG_MAX_PAUSED_RUNS_PER_SESSION,
            ConfigKey.SCRIPT_DEBUG_MAX_PAUSE_MS, ConfigKey.SCRIPTS_ENABLED, ConfigKey.SCRIPT_TIMEOUT_MS,
            ConfigKey.BEFORE_TRIGGER_TIMEOUT_MS, ConfigKey.TRIGGERS_ENABLED);

    static final Configuration CONFIGURATION = Configuration.getInstance();
    static final OperationProcessor PROCESSOR = IocContainer.get(OperationProcessor.class);
    static final ClientTracker CLIENTS = IocContainer.get(ClientTracker.class);
    static final DebugSessions SESSIONS = IocContainer.get(DebugSessions.class);
    static final ScriptRunRegistry REGISTRY = IocContainer.get(ScriptRunRegistry.class);

    record Client(UUID id, FrameSink frames) {
    }

    private DebugFixture() {
    }

    static void setUpServer() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        saveUser(ADMIN, true, ScriptPermissionLevel.NONE);
        saveUser(DEVELOPER, false, ScriptPermissionLevel.MANAGE);
        saveUser(RUNNER, false, ScriptPermissionLevel.RUN);
        final var admin = client(ADMIN);
        send(admin, new SaveProcedureRequest(TestGlobals.PROJECT, "dbglib", LIBRARY));
        send(admin, new SaveProcedureRequest(TestGlobals.PROJECT, "dbgmain", TARGET));
    }

    static void tearDownServer() throws Exception {
        resetConfiguration();
        SESSIONS.endAll();
        IocContainer.get(Cache.class).removeProceduresForProject(TestGlobals.PROJECT);
        IocContainer.get(CompiledProcedureCache.class).invalidateProject(TestGlobals.PROJECT);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    static void resetConfiguration() {
        for (final var key : TOUCHED_KEYS) {
            CONFIGURATION.override(key, key.defaultValue());
        }
    }

    static void saveUser(String username, boolean admin, ScriptPermissionLevel scriptLevel) throws Exception {
        final Map<String, PermissionLevel> projects = new HashMap<>(
                Map.of(TestGlobals.PROJECT, PermissionLevel.READ_WRITE));
        final Map<String, ScriptPermissionLevel> scripts = new HashMap<>(Map.of(TestGlobals.PROJECT, scriptLevel));
        AdminOperationHelper.saveUserEntry(
                new AdminUserEntry(username, "hash", admin, new HashSet<>(), projects, new HashMap<>(), scripts));
    }

    static Client client(String username) {
        final var id = CLIENTS.registerForwardedClient(username);
        final var frames = new FrameSink();
        CLIENTS.registerOutbound(id, TestUtils.inlineOutbound(frames.output()));
        return new Client(id, frames);
    }

    static OperationResponse send(Client client, OperationRequest request) {
        return PROCESSOR.processMessage(request, client.id());
    }

    static String attach(Client client) {
        final var response = send(client, new DebugAttachRequest(TestGlobals.PROJECT));
        assertInstanceOf(DebugAttachResponse.class, response, response.getMessage());
        final var sessionId = ((DebugAttachResponse) response).getSessionId();
        SESSIONS.markDelivered(UUID.fromString(sessionId));
        return sessionId;
    }

    static OperationResponse breakAt(Client client, String sessionId, String procedure, int... lines) {
        final var request = new DebugSetBreakpointsRequest();
        request.setSessionId(sessionId);
        request.setProcedureName(procedure);
        final var specs = new ArrayList<DebugBreakpointSpec>();
        for (final var line : lines) {
            specs.add(new DebugBreakpointSpec(line, null, null, null));
        }
        request.setBreakpoints(specs);
        return send(client, request);
    }

    static CompletableFuture<OperationResponse> callInBackground(String username, String procedure, int n) {
        final var caller = client(username);
        final var args = new JsonObject();
        args.addProperty("n", n);
        return CompletableFuture
                .supplyAsync(() -> send(caller, new CallProcedureRequest(TestGlobals.PROJECT, procedure, args)));
    }

    static OperationResponse control(Client client, String sessionId, String runId, String action) {
        final var request = new DebugControlRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        request.setAction(action);
        return send(client, request);
    }

    static String runIdOf(JsonObject stopped) {
        assertNotNull(stopped, "no stopped event arrived");
        return stopped.get("runId").asJsonString().getValue();
    }
}
