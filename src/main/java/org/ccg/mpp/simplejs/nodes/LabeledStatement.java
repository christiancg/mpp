package org.ccg.mpp.simplejs.nodes;

import java.util.HashSet;
import java.util.Set;

public class LabeledStatement extends Statement {
    private final Identifier label;
    private final Statement body;
    private final Set<String> labelSet;
    private final Statement target;

    public LabeledStatement(Identifier label, Statement body) {
        this.label = label;
        this.body = body;
        final var names = new HashSet<String>();
        names.add(label.getName());
        if (body instanceof LabeledStatement nested) {
            names.addAll(nested.getLabelSet());
            this.target = nested.getTarget();
        } else {
            this.target = body;
        }
        this.labelSet = Set.copyOf(names);
    }

    public Identifier getLabel() {
        return label;
    }

    public Statement getBody() {
        return body;
    }

    public Set<String> getLabelSet() {
        return labelSet;
    }

    public Statement getTarget() {
        return target;
    }

    @Override
    public NodeType getType() {
        return NodeType.LABELED_STATEMENT;
    }
}
