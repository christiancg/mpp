package org.ccg.mpp.ops.resp;

public class DebugFrame {
    private final int id;
    private final String name;
    private final String module;
    private final int line;
    private final int column;
    private final String sourceHash;

    public DebugFrame(int id, String name, String module, int line, int column, String sourceHash) {
        this.id = id;
        this.name = name;
        this.module = module;
        this.line = line;
        this.column = column;
        this.sourceHash = sourceHash;
    }

    public int getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getModule() {
        return module;
    }

    public int getLine() {
        return line;
    }

    public int getColumn() {
        return column;
    }

    public String getSourceHash() {
        return sourceHash;
    }
}
