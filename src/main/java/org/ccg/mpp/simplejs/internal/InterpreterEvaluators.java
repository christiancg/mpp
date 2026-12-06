package org.ccg.mpp.simplejs.internal;

import org.ccg.mpp.simplejs.internal.interpreter.BindingEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.ClassEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.ConstructEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.ExpressionEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.FunctionInvoker;
import org.ccg.mpp.simplejs.internal.interpreter.HasMemberEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.MemberAccessEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.MemberEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.ModuleEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.PrivateMemberEvaluator;
import org.ccg.mpp.simplejs.internal.interpreter.StatementEvaluator;

public record InterpreterEvaluators(MemberEvaluator members, BindingEvaluator binding, ClassEvaluator classes,
        StatementEvaluator statements, ExpressionEvaluator expressions, ModuleEvaluator modules,
        HasMemberEvaluator hasMembers, PrivateMemberEvaluator privateMembers, ConstructEvaluator constructs,
        FunctionInvoker functions, MemberAccessEvaluator memberAccess) {
}
