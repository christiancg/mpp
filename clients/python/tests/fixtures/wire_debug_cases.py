from __future__ import annotations

from mpp import Breakpoint, DebugAction, DebugRunKind, VariablesFilter
from mpp._internal import debug_requests
from tests.fixtures.recorder import FixtureCall

SESSION_ID = "9b2f6c1e-7d3a-4c55-8e21-0f4b8a6d2c11"
RUN_ID = "3c9e2a41-58b7-4f0d-9a62-1e7d4b8c0f35"


def _controlled(action: DebugAction) -> FixtureCall:
    return lambda r: r.debug_session(SESSION_ID).control(RUN_ID, action)


def add_debug_cases(cases: dict[str, FixtureCall]) -> None:
    cases["debugging.attach"] = lambda r: r.raw(
        debug_requests.attach("shop", [DebugRunKind.CALL_PROCEDURE, DebugRunKind.ENTRYPOINT], False)
    )
    cases["debugging.attach_all"] = lambda r: r.raw(debug_requests.attach("shop", None, None))
    cases["debugging.configure"] = lambda r: r.debug_session(SESSION_ID).configure(
        kinds=[DebugRunKind.TRIGGER], pause_on_throw=True
    )
    cases["debugging.set_breakpoints"] = lambda r: r.debug_session(SESSION_ID).set_breakpoints(
        "getOrder",
        [
            Breakpoint(12),
            Breakpoint(20, condition="args.pathParams.id === 'o1'", hit_condition=">= 2"),
            Breakpoint(31, log_message="total is {order.total}"),
        ],
    )
    cases["debugging.clear_breakpoints"] = lambda r: r.debug_session(SESSION_ID).set_breakpoints("getOrder", [])
    cases["debugging.set_script_breakpoints"] = lambda r: r.debug_session(SESSION_ID).set_script_breakpoints(
        'import args from "args";\nconst total = args.qty * 2;\nreturn total;\n',
        [Breakpoint(2), Breakpoint(3, condition="total > 10")],
    )
    cases["debugging.continue"] = _controlled(DebugAction.CONTINUE)
    cases["debugging.step_over"] = _controlled(DebugAction.STEP_OVER)
    cases["debugging.step_into"] = _controlled(DebugAction.STEP_INTO)
    cases["debugging.step_out"] = _controlled(DebugAction.STEP_OUT)
    cases["debugging.release"] = _controlled(DebugAction.RELEASE)
    cases["debugging.pause_run"] = lambda r: r.debug_session(SESSION_ID).pause(RUN_ID)
    cases["debugging.pause_session"] = lambda r: r.debug_session(SESSION_ID).pause()
    cases["debugging.stack_trace"] = lambda r: r.debug_session(SESSION_ID).stack_trace(RUN_ID, levels=20)
    cases["debugging.scopes"] = lambda r: r.debug_session(SESSION_ID).scopes(RUN_ID, 0)
    cases["debugging.variables"] = lambda r: r.debug_session(SESSION_ID).variables(RUN_ID, 1)
    cases["debugging.variables_page"] = lambda r: r.debug_session(SESSION_ID).variables(
        RUN_ID, 3, filter=VariablesFilter.INDEXED, start=100, count=100
    )
    cases["debugging.evaluate"] = lambda r: r.debug_session(SESSION_ID).evaluate(RUN_ID, 0, "order.total * 2")
    cases["debugging.source"] = lambda r: r.debug_session(SESSION_ID).source(RUN_ID, "procedures/pricing")
    cases["debugging.detach"] = lambda r: r.debug_session(SESSION_ID).detach()
