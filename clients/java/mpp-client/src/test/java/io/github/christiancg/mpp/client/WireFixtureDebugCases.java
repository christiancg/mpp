package io.github.christiancg.mpp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.christiancg.mpp.client.debug.Breakpoint;
import io.github.christiancg.mpp.client.debug.DebugAction;
import io.github.christiancg.mpp.client.debug.DebugHandler;
import io.github.christiancg.mpp.client.debug.DebugOptions;
import io.github.christiancg.mpp.client.debug.DebugRunKind;
import io.github.christiancg.mpp.client.debug.DebugSession;
import io.github.christiancg.mpp.client.debug.VariablesFilter;
import io.github.christiancg.mpp.testsupport.FakeServer;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class WireFixtureDebugCases {
    static final String SESSION_ID = "9b2f6c1e-7d3a-4c55-8e21-0f4b8a6d2c11";
    private static final String RUN_ID = "3c9e2a41-58b7-4f0d-9a62-1e7d4b8c0f35";
    private static final DebugHandler IGNORED = event -> {
    };

    private WireFixtureDebugCases() {
    }

    static void add(Map<String, Consumer<Recorder>> cases) {
        cases.put("debugging.attach", r -> attach(r, DebugOptions.builder()
                .kinds(DebugRunKind.CALL_PROCEDURE, DebugRunKind.ENTRYPOINT).pauseOnThrow(false).build()));
        cases.put("debugging.attach_all", onSession(session -> assertEquals(SESSION_ID, session.id())));
        cases.put("debugging.configure", onSession(session -> session
                .configure(DebugOptions.builder().kinds(DebugRunKind.TRIGGER).pauseOnThrow(true).build())));
        cases.put("debugging.set_breakpoints",
                onSession(session -> session.setBreakpoints("getOrder",
                        List.of(Breakpoint.at(12),
                                Breakpoint.at(20).withCondition("args.pathParams.id === 'o1'").withHitCondition(">= 2"),
                                Breakpoint.at(31).withLogMessage("total is {order.total}")))));
        cases.put("debugging.clear_breakpoints", onSession(session -> session.clearBreakpoints("getOrder")));
        cases.put("debugging.set_script_breakpoints",
                onSession(session -> session.setScriptBreakpoints(
                        "import args from \"args\";\nconst total = args.qty * 2;\nreturn total;\n",
                        List.of(Breakpoint.at(2), Breakpoint.at(3).withCondition("total > 10")))));
        cases.put("debugging.continue", control(DebugAction.CONTINUE));
        cases.put("debugging.step_over", control(DebugAction.STEP_OVER));
        cases.put("debugging.step_into", control(DebugAction.STEP_INTO));
        cases.put("debugging.step_out", control(DebugAction.STEP_OUT));
        cases.put("debugging.release", control(DebugAction.RELEASE));
        cases.put("debugging.pause_run", control(DebugAction.PAUSE));
        cases.put("debugging.pause_session", onSession(DebugSession::pause));
        cases.put("debugging.stack_trace", onSession(session -> session.stackTrace(RUN_ID, 0, 20)));
        cases.put("debugging.scopes", onSession(session -> session.scopes(RUN_ID, 0)));
        cases.put("debugging.variables", onSession(session -> session.variables(RUN_ID, 1)));
        cases.put("debugging.variables_page",
                onSession(session -> session.variables(RUN_ID, 3, VariablesFilter.INDEXED, 100, 100)));
        cases.put("debugging.evaluate", onSession(session -> session.evaluate(RUN_ID, 0, "order.total * 2")));
        cases.put("debugging.source", onSession(session -> session.source(RUN_ID, "procedures/pricing")));
        cases.put("debugging.detach", onSession(DebugSession::detach));
    }

    private static void attach(Recorder recorder, DebugOptions options) {
        replyWithSession(recorder);
        try (var session = recorder.shop.debug(options, IGNORED)) {
            assertEquals(SESSION_ID, session.id());
        }
    }

    private static Consumer<Recorder> onSession(Consumer<DebugSession> action) {
        return recorder -> {
            replyWithSession(recorder);
            try (var session = recorder.shop.debug(IGNORED)) {
                action.accept(session);
            }
        };
    }

    private static void replyWithSession(Recorder recorder) {
        recorder.channel.replyWith(request -> {
            final var reply = FakeServer.ok(request);
            return "DEBUG_ATTACH".equals(request.path("type").asString()) ? reply.put("sessionId", SESSION_ID) : reply;
        });
    }

    private static Consumer<Recorder> control(DebugAction action) {
        return onSession(session -> session.control(RUN_ID, action));
    }
}
