package org.ccg.mpp.simplejs.nodes;

public class DebuggerStatement extends Statement {

    @Override
    public NodeType getType() {
        return NodeType.DEBUGGER_STATEMENT;
    }
}
