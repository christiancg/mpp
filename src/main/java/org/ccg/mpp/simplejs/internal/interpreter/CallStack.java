package org.ccg.mpp.simplejs.internal.interpreter;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.ccg.mpp.simplejs.elements.SourcePosition;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.internal.Environment;

public final class CallStack {
    public static final String TOP_LEVEL_MODULE = "main";
    public static final String ANONYMOUS = "<anonymous>";
    public static final String NATIVE_MODULE = "native";
    public static final int MAX_FRAMES = 32;

    public static final class Segment {
        private final Deque<CallFrame> frames = new ArrayDeque<>();
        private String function;
        private String module = TOP_LEVEL_MODULE;
        private int line;
        private int column;
        private DebugTrail trail;
        private boolean finished;

        private DebugTrail trail() {
            var existing = trail;
            if (existing == null) {
                existing = new DebugTrail();
                trail = existing;
            }
            return existing;
        }

        public boolean isFinished() {
            return finished;
        }
    }

    public record FramePosition(String function, String module, int line, int column) {
    }

    private Segment current = new Segment();

    public Segment segmentFor(String functionName, String moduleName) {
        final var segment = new Segment();
        segment.function = functionName == null || functionName.isEmpty() ? ANONYMOUS : functionName;
        if (moduleName != null) {
            segment.module = moduleName;
        }
        return segment;
    }

    public Segment swap(Segment segment) {
        final var previous = current;
        current = segment;
        return previous;
    }

    public void leave(Segment left, Segment restored, boolean finished) {
        current = restored;
        if (finished) {
            left.finished = true;
        }
    }

    public void push(String functionName, String moduleName) {
        current.frames.push(new CallFrame(current.function, current.module, current.line, current.column));
        current.function = functionName == null || functionName.isEmpty() ? ANONYMOUS : functionName;
        if (moduleName != null) {
            current.module = moduleName;
        }
        current.line = 0;
        current.column = 0;
    }

    public void pop() {
        final var frame = current.frames.poll();
        if (frame == null) {
            return;
        }
        current.function = frame.callerFunction();
        current.module = frame.callerModule();
        current.line = frame.callerLine();
        current.column = frame.callerColumn();
    }

    public void setPosition(SourcePosition position) {
        if (position != null) {
            current.line = position.line();
            current.column = position.column();
        }
    }

    public Segment currentSegment() {
        return current;
    }

    public int depth() {
        return current.frames.size();
    }

    public boolean noteStatement(Environment environment, int line) {
        return current.trail().note(current.frames.size(), environment, line);
    }

    public void noteFrameEntered(Environment environment) {
        current.trail().enter(current.frames.size(), environment);
    }

    public Environment environmentOfFrame(int frameIndex) {
        return current.trail == null ? null : current.trail.environmentAt(current.frames.size() - frameIndex);
    }

    public List<FramePosition> framePositions() {
        final var positions = new ArrayList<FramePosition>();
        positions.add(new FramePosition(current.function, current.module, current.line, current.column));
        for (final var frame : current.frames) {
            positions.add(new FramePosition(frame.callerFunction(), frame.callerModule(), frame.callerLine(),
                    frame.callerColumn()));
        }
        return positions;
    }

    public String currentModule() {
        return current.module;
    }

    public String enterModule(String moduleName) {
        final var previous = current.module;
        if (moduleName != null) {
            current.module = moduleName;
        }
        return previous;
    }

    public void exitModule(String saved) {
        current.module = saved;
    }

    public List<String> capture(int maxFrames) {
        final var rendered = new ArrayList<String>();
        rendered.add(render(current.function, current.module, current.line, current.column));
        for (final var frame : current.frames) {
            rendered.add(
                    render(frame.callerFunction(), frame.callerModule(), frame.callerLine(), frame.callerColumn()));
        }
        if (maxFrames >= 0 && rendered.size() > maxFrames) {
            final var dropped = rendered.size() - maxFrames;
            final var truncated = new ArrayList<>(rendered.subList(0, maxFrames));
            truncated.add("... " + dropped + " more frame" + (dropped == 1 ? "" : "s"));
            return List.copyOf(truncated);
        }
        return List.copyOf(rendered);
    }

    public SimpleJsRuntimeException stamp(SimpleJsRuntimeException error) {
        if (!(error instanceof JsThrowException) && !error.hasCapturedStack()) {
            error.stampIfAbsent(capture(MAX_FRAMES));
        }
        return error;
    }

    private static String render(String functionName, String moduleName, int line, int column) {
        final var location = new StringBuilder(moduleName == null ? TOP_LEVEL_MODULE : moduleName);
        if (line > 0) {
            location.append(':').append(line).append(':').append(column);
        }
        if (functionName == null) {
            return location.toString();
        }
        return functionName + " (" + location + ")";
    }
}
