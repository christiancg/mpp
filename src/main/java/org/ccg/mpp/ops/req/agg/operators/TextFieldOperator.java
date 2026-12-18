package org.ccg.mpp.ops.req.agg.operators;

import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.TextMatchMode;

public class TextFieldOperator extends FieldOperator {
    private TextMatchMode match;
    private boolean prefix;

    public TextFieldOperator(String field, JsonBaseElement value, TextMatchMode match, boolean prefix) {
        super(FieldOperatorType.TEXT, field, value);
        this.match = match == null ? TextMatchMode.ALL : match;
        this.prefix = prefix;
    }

    public TextMatchMode getMatch() {
        return match;
    }

    public void setMatch(TextMatchMode match) {
        this.match = match;
    }

    public boolean isPrefix() {
        return prefix;
    }

    public void setPrefix(boolean prefix) {
        this.prefix = prefix;
    }
}
