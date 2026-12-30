package org.ccg.mpp.simplejs.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.debug.DebugTarget;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.host.CancellationToken;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.RunResources;
import org.ccg.mpp.simplejs.host.ScriptRunMetrics;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.ccg.mpp.simplejs.internal.debug.Stepper;
import org.ccg.mpp.simplejs.internal.interpreter.BindingEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.CallStack;
import org.ccg.mpp.simplejs.internal.interpreter.ClassEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.ConstructEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.ExpressionEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.FunctionInvoker;
import org.ccg.mpp.simplejs.internal.interpreter.HasMemberEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterOpsBridge;
import org.ccg.mpp.simplejs.internal.interpreter.MemberAccessEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.MemberEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.ModuleEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.ModuleLifecycle;
import org.ccg.mpp.simplejs.internal.interpreter.ModuleRegistry;
import org.ccg.mpp.simplejs.internal.interpreter.PrivateMemberEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.ProxyDispatch;
import org.ccg.mpp.simplejs.internal.interpreter.StatementEvaluator;
import org.ccg.mpp.simplejs.nodes.AssignmentExpression;
import org.ccg.mpp.simplejs.nodes.BlockStatement;
import org.ccg.mpp.simplejs.nodes.CallExpression;
import org.ccg.mpp.simplejs.nodes.Expression;
import org.ccg.mpp.simplejs.nodes.JsNode;
import org.ccg.mpp.simplejs.nodes.MemberExpression;
import org.ccg.mpp.simplejs.nodes.PrivateIdentifier;
import org.ccg.mpp.simplejs.nodes.Program;
import org.ccg.mpp.simplejs.nodes.Statement;
import org.ccg.mpp.simplejs.values.JsAsyncGenerator;
import org.ccg.mpp.simplejs.values.JsClass;
import org.ccg.mpp.simplejs.values.JsFunction;
import org.ccg.mpp.simplejs.values.JsGlobalObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsValue;

public final class Interpreter {
    public static final JsValue SHORT_CIRCUIT = new JsValue() {
    };

    static final long COROUTINE_BYTES = 2048L;

    private final EventLoop eventLoop = new EventLoop();
    private final List<Coroutine> coroutines = new ArrayList<>();
    private final InterpreterOps ops = new InterpreterOpsBridge(this);
    private final ProxyDispatch proxies = new ProxyDispatch(ops);
    private final Intrinsics intrinsics = new Intrinsics(this::callValue, ops, eventLoop, this::driveAsyncGenerator,
            this::captureStack);
    private final MemberEvaluator members = new MemberEvaluator(this, eventLoop, proxies);
    private final StatementEvaluator statements = new StatementEvaluator(this, members, proxies);

    private final HostBindings host;
    private final ModuleRegistry moduleRegistry = new ModuleRegistry();
    private final DebugTarget debugTarget;
    private Stepper stepper;
    private final CallStack callStack = new CallStack();
    private final RunResources runResources;
    private Environment globalEnv;
    private ModuleBodyWrapper moduleBodyWrapper;
    private JsGlobalObject globalObjectValue;

    private final HasMemberEvaluator hasMembers = new HasMemberEvaluator(this);
    private final PrivateMemberEvaluator privateMembers = new PrivateMemberEvaluator(this);
    private final ConstructEvaluator constructs = new ConstructEvaluator(this);
    private final FunctionInvoker functions = new FunctionInvoker(this);

    public JsValue callFunction(JsFunction function, JsValue thisArg, List<JsValue> args) {
        return functions.callFunction(function, thisArg, args);
    }

    public JsValue callFunction(JsFunction function, JsValue thisArg, List<JsValue> args, JsValue newTarget) {
        return functions.callFunction(function, thisArg, args, newTarget);
    }

    public JsValue callValue(JsValue callee, JsValue thisArg, List<JsValue> args) {
        return functions.callValue(callee, thisArg, args);
    }

    public List<JsValue> evalArguments(List<Expression> arguments, Environment env) {
        return functions.evalArguments(arguments, env);
    }

    public JsPromise toPromise(JsValue value) {
        return functions.toPromise(value);
    }

    public JsValue construct(JsValue callee, List<JsValue> args, JsValue newTarget) {
        return constructs.construct(callee, args, newTarget);
    }

    public JsValue getPrivateMember(JsValue target, String name, Environment env) {
        return privateMembers.getPrivateMember(target, name, env);
    }

    public void setPrivateMember(JsValue target, String name, JsValue value, Environment env) {
        privateMembers.setPrivateMember(target, name, value, env);
    }

    public JsValue assignToPrivate(MemberExpression member, PrivateIdentifier priv, AssignmentExpression assignment,
            Environment env) {
        return privateMembers.assignToPrivate(member, priv, assignment, env);
    }

    public boolean hasMember(JsValue container, JsValue keyValue) {
        return hasMembers.hasMember(container, keyValue);
    }

    private final ModuleLifecycle moduleLifecycle = new ModuleLifecycle(this);
    private final MemberAccessEvaluator memberAccess = new MemberAccessEvaluator(this);

    public JsValue getStaticMember(JsClass cls, String key) {
        return memberAccess.getStaticMember(cls, key);
    }

    public JsValue globalPropertyValue(String name) {
        return memberAccess.globalPropertyValue(name);
    }

    public JsValue memberKeyValue(MemberExpression member, Environment env) {
        return memberAccess.memberKeyValue(member, env);
    }

    public String memberKey(MemberExpression member, Environment env) {
        return memberAccess.memberKey(member, env);
    }

    public JsValue importModule(String moduleId, String displayName, Supplier<Program> parser, Coroutine coroutine) {
        return moduleLifecycle.importModule(moduleId, displayName, parser, coroutine);
    }

    public JsValue cacheBuiltinModule(String moduleId, Supplier<JsValue> factory) {
        return moduleLifecycle.cacheBuiltinModule(moduleId, factory);
    }

    public JsValue referenceKey(JsValue target, JsValue rawKey) {
        return memberAccess.referenceKey(target, rawKey);
    }

    public void reportUnhandledRejections() {
        moduleLifecycle.reportUnhandledRejections();
    }

    public ProgramOutcome evaluateTopLevelModule(Program program) {
        return moduleLifecycle.evaluateTopLevelModule(program);
    }

    private final MemberIo memberIo = new MemberIo(this);

    private final FunctionFactory functionFactory = new FunctionFactory(this);

    private final EvalDispatch dispatch = new EvalDispatch(this);

    private final RunLifecycle lifecycle;
    private final CallDepth callDepth;
    private final InterpreterEvaluators evaluators;

    Interpreter(HostBindings host) {
        this.host = host;
        this.runResources = new RunResources(host.redaction());
        eventLoop.wireInterpreter(ops, intrinsics);
        final var limits = host.limits();
        this.callDepth = new CallDepth(limits.maxDepth(), limits.maxModuleDepth());
        this.lifecycle = new RunLifecycle(this, limits, host.cancellation());
        eventLoop.wireCancellation(host.cancellation());
        this.debugTarget = host.debugTarget();
        this.stepper = Stepper.attach(this, debugTarget);
        final var classes = new ClassEvaluator(this);
        this.evaluators = new InterpreterEvaluators(members, new BindingEvaluator(this, members), classes, statements,
                new ExpressionEvaluator(this, classes, proxies), new ModuleEvaluator(this, classes, host, eventLoop),
                hasMembers, privateMembers, constructs, functions, memberAccess);
    }

    public Environment activationFor(JsFunction function) {
        final var activation = function.getClosure().functionChild();
        if (stepper != null) {
            stepper.enterFunction(activation);
        }
        return activation;
    }

    public void extendDeadline(long nanos) {
        lifecycle.extendDeadline(nanos);
    }

    public static JsValue run(Program program) {
        return new Interpreter(SimpleHostBindings.empty()).evalProgram(program);
    }

    public static JsValue run(String source) {
        return run(Parser.parse(Lexer.lexWithPositions(source)));
    }

    public static ProgramOutcome run(Program program, HostBindings host) {
        return new Interpreter(host).runModule(program, (outcome, ignored) -> outcome);
    }

    public static <T> T run(Program program, HostBindings host, ModuleBodyWrapper around, ResultFinisher<T> finisher) {
        return run(program, host, around, finisher, null);
    }

    public static <T> T run(Program program, HostBindings host, ModuleBodyWrapper around, ResultFinisher<T> finisher,
            Consumer<ScriptRunMetrics> metrics) {
        final var interpreter = new Interpreter(host);
        interpreter.moduleBodyWrapper = around;
        return interpreter.runModule(program, finisher, metrics);
    }

    public static ProgramOutcome run(String source, HostBindings host) {
        return run(Parser.parse(Lexer.lexWithPositions(source)), host);
    }

    <T> T runModule(Program program, ResultFinisher<T> finisher) {
        return runModule(program, finisher, null);
    }

    <T> T runModule(Program program, ResultFinisher<T> finisher, Consumer<ScriptRunMetrics> metrics) {
        try {
            final var outcome = moduleLifecycle.evaluateTopLevelModule(program);
            final var finished = finisher.finish(outcome, ops);
            eventLoop.drain();
            moduleLifecycle.reportUnhandledRejections();
            return finished;
        } catch (SimpleJsRuntimeException error) {
            throw callStack.stamp(error);
        } finally {
            if (metrics != null) {
                metrics.accept(new ScriptRunMetrics(lifecycle.getInstructionsUsed(), host.limits().instructionBudget(),
                        lifecycle.getPeakBytesUsed(), lifecycle.getMemoryBudgetBytes(), 0L, 0L));
            }
            endRun();
        }
    }

    private ProgramOutcome evaluateStamped(Program program) {
        try {
            return evaluateTopLevelModule(program);
        } catch (SimpleJsRuntimeException error) {
            throw callStack.stamp(error);
        }
    }

    private List<String> captureStack() {
        return callStack.capture(CallStack.MAX_FRAMES);
    }

    public static Session open(Program program, HostBindings host) {
        final var interpreter = new Interpreter(host);
        try {
            return new Session(interpreter, interpreter.evaluateStamped(program));
        } catch (RuntimeException | Error failure) {
            interpreter.reportUnhandledRejections();
            interpreter.endRun();
            throw failure;
        }
    }

    public Completion evalBlock(BlockStatement block, Environment env) {
        return statements.evalBlock(block, env);
    }

    private JsValue driveAsyncGenerator(JsAsyncGenerator generator, MemberEvaluator.AsyncStep step, JsValue argument) {
        return members.driveAsyncGenerator(generator, step, argument);
    }

    public JsValue eval(Expression expression, Environment env) {
        return dispatch.eval(expression, env);
    }

    public JsValue evalNamed(Expression expression, Environment env, String name) {
        return dispatch.evalNamed(expression, env, name);
    }

    public Completion evalStatement(Statement statement, Environment env) {
        return dispatch.evalStatement(statement, env);
    }

    public void hoist(List<Statement> body, Environment env) {
        dispatch.hoist(body, env);
    }

    public void hoistBlock(org.ccg.mpp.simplejs.nodes.BlockStatement block, Environment env) {
        dispatch.hoistBlock(block, env);
    }

    public boolean blockIsScopeFree(org.ccg.mpp.simplejs.nodes.BlockStatement block) {
        return dispatch.planFor(block).scopeFree();
    }

    public boolean blockDeclaresUsing(org.ccg.mpp.simplejs.nodes.BlockStatement block) {
        return dispatch.planFor(block).declaresUsing();
    }

    public JsValue getMemberByKey(JsValue target, JsValue keyValue) {
        return memberIo.getMemberByKey(target, keyValue);
    }

    public JsValue getMemberByKey(JsValue target, JsValue keyValue, JsValue receiver) {
        return memberIo.getMemberByKey(target, keyValue, receiver);
    }

    public boolean setMemberByKey(JsValue target, JsValue rawKey, JsValue value) {
        return memberIo.setMemberByKey(target, rawKey, value);
    }

    public boolean setMemberByKey(JsValue target, JsValue rawKey, JsValue value, JsValue receiver) {
        return memberIo.setMemberByKey(target, rawKey, value, receiver);
    }

    public JsValue getMember(JsValue target, String key) {
        return memberIo.getMember(target, key);
    }

    public JsValue evalCall(CallExpression call, Environment env) {
        return functionFactory.evalCall(call, env);
    }

    public JsFunction makeFunction(String name, List<JsNode> params, JsNode body, boolean arrow, boolean expressionBody,
            boolean async, boolean generator, Environment closure, String sourceText) {
        return functionFactory.makeFunction(name, params, body, arrow, expressionBody, async, generator, closure,
                sourceText);
    }

    public void tick() {
        lifecycle.tick();
    }

    public void tick(long weight) {
        lifecycle.tick(weight);
    }

    public void checkDeadline() {
        lifecycle.checkDeadline();
    }

    public void charge(long bytes) {
        lifecycle.charge(bytes);
    }

    public void release(long bytes) {
        lifecycle.release(bytes);
    }

    public void noteAllocation(long bytes) {
        lifecycle.noteAllocation(bytes);
    }

    private Coroutine runningCoroutine;

    public Coroutine runningCoroutine() {
        return runningCoroutine;
    }

    public Coroutine swapRunningCoroutine(Coroutine next) {
        final var previous = runningCoroutine;
        runningCoroutine = next;
        return previous;
    }

    public void registerCoroutine(Coroutine coroutine) {
        lifecycle.charge(COROUTINE_BYTES);
        coroutines.add(coroutine);
    }

    public void endRun() {
        try {
            lifecycle.cancelPendingCoroutines();
        } finally {
            runResources.closeAll();
        }
    }

    public JsValue evalProgram(Program program) {
        return lifecycle.evalProgram(program);
    }

    public InterpreterEvaluators getEvaluators() {
        return evaluators;
    }

    public CallDepth getCallDepth() {
        return callDepth;
    }

    public CallStack getCallStack() {
        return callStack;
    }

    RunLifecycle getLifecycle() {
        return lifecycle;
    }

    public CancellationToken getCancellation() {
        return lifecycle.getCancellation();
    }

    public List<Coroutine> getCoroutines() {
        return coroutines;
    }

    public long getDeadlineNanos() {
        return lifecycle.getDeadlineNanos();
    }

    DebugTarget getDebugTarget() {
        return debugTarget;
    }

    public EventLoop getEventLoop() {
        return eventLoop;
    }

    FunctionFactory getFunctionFactory() {
        return functionFactory;
    }

    public Environment getGlobalEnv() {
        return globalEnv;
    }

    public void setGlobalEnv(Environment globalEnv) {
        this.globalEnv = globalEnv;
    }

    public JsGlobalObject getGlobalObjectValue() {
        return globalObjectValue;
    }

    public void setGlobalObjectValue(JsGlobalObject globalObjectValue) {
        this.globalObjectValue = globalObjectValue;
    }

    public HostBindings getHost() {
        return host;
    }

    public long getInstructionsRemaining() {
        return lifecycle.getInstructionsRemaining();
    }

    public void setInstructionsRemaining(long instructionsRemaining) {
        lifecycle.setInstructionsRemaining(instructionsRemaining);
    }

    public long getInstructionsUsed() {
        return lifecycle.getInstructionsUsed();
    }

    public void setInstructionsUsed(long instructionsUsed) {
        lifecycle.setInstructionsUsed(instructionsUsed);
    }

    public Intrinsics getIntrinsics() {
        return intrinsics;
    }

    MemberIo getMemberIo() {
        return memberIo;
    }

    public ModuleBodyWrapper getModuleBodyWrapper() {
        return moduleBodyWrapper;
    }

    public ModuleRegistry getModuleRegistry() {
        return moduleRegistry;
    }

    public InterpreterOps getOps() {
        return ops;
    }

    public ProxyDispatch getProxies() {
        return proxies;
    }

    public RunResources getRunResources() {
        return runResources;
    }

    public Stepper getStepper() {
        return stepper;
    }

    public void setStepper(Stepper stepper) {
        this.stepper = stepper;
    }
}
