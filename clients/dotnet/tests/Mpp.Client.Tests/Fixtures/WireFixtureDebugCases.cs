using System.Collections.Generic;
using System.Threading.Tasks;
using Mpp.Client.Debugging;
using Mpp.Client.Internal;
using Mpp.Client.Tests.Support;

namespace Mpp.Client.Tests.Fixtures;

internal static class WireFixtureDebugCases
{
    public const string SessionId = "9b2f6c1e-7d3a-4c55-8e21-0f4b8a6d2c11";
    public const string RunId = "3c9e2a41-58b7-4f0d-9a62-1e7d4b8c0f35";

    public static void Add(Dictionary<string, FixtureCall> cases)
    {
        cases["debugging.attach"] = r => r.Raw(DebugRequestEncoder.Attach(
            "shop", [DebugRunKind.CallProcedure, DebugRunKind.Entrypoint], false));
        cases["debugging.attach_all"] = r => r.Raw(DebugRequestEncoder.Attach("shop", null, null));
        cases["debugging.configure"] = r => Session(r).ConfigureAsync([DebugRunKind.Trigger], true);
        cases["debugging.set_breakpoints"] = r => Session(r).SetBreakpointsAsync("getOrder",
        [
            new Breakpoint(12),
            new Breakpoint(20) { Condition = "args.pathParams.id === 'o1'", HitCondition = ">= 2" },
            new Breakpoint(31) { LogMessage = "total is {order.total}" },
        ]);
        cases["debugging.clear_breakpoints"] = r => Session(r).SetBreakpointsAsync("getOrder", []);
        cases["debugging.set_script_breakpoints"] = r => Session(r).SetScriptBreakpointsAsync(
            "import args from \"args\";\nconst total = args.qty * 2;\nreturn total;\n",
            [new Breakpoint(2), new Breakpoint(3) { Condition = "total > 10" }]);
        cases["debugging.continue"] = r => Session(r).ControlAsync(RunId, DebugAction.Continue);
        cases["debugging.step_over"] = r => Session(r).ControlAsync(RunId, DebugAction.StepOver);
        cases["debugging.step_into"] = r => Session(r).ControlAsync(RunId, DebugAction.StepInto);
        cases["debugging.step_out"] = r => Session(r).ControlAsync(RunId, DebugAction.StepOut);
        cases["debugging.release"] = r => Session(r).ControlAsync(RunId, DebugAction.Release);
        cases["debugging.pause_run"] = r => Session(r).ControlAsync(RunId, DebugAction.Pause);
        cases["debugging.pause_session"] = r => Session(r).PauseAsync();
        cases["debugging.stack_trace"] = r => Session(r).StackTraceAsync(RunId, 0, 20);
        cases["debugging.scopes"] = r => Session(r).ScopesAsync(RunId, 0);
        cases["debugging.variables"] = r => Session(r).VariablesAsync(RunId, 1);
        cases["debugging.variables_page"] = r => Session(r).VariablesAsync(
            RunId, 3, new VariablesOptions { Filter = VariablesFilter.Indexed, Start = 100, Count = 100 });
        cases["debugging.evaluate"] = r => Session(r).EvaluateAsync(RunId, 0, "order.total * 2");
        cases["debugging.source"] = r => Session(r).SourceAsync(RunId, "procedures/pricing");
        cases["debugging.detach"] = r => Session(r).DetachAsync();
    }

    public static DebugSession Session(Recorder recorder, DebugOptions? options = null) =>
        new(recorder.Channel, SessionId, [], options ?? new DebugOptions(), () => Task.CompletedTask);
}
