package org.ccg.mpp.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;

public record TestReport(List<Entry> tests, long logLinesEmitted) {
    public static final String FULL_NAME_SEPARATOR = " > ";
    private static final String TESTS = "tests";
    private static final String SUMMARY = "summary";

    public enum Status {
        PASSED, FAILED, SKIPPED, TODO, CANCELLED
    }

    public record Failure(String name, String code, String operator, String message, String actual, String expected,
            String stack) {
        public String headline() {
            return name == null || name.isEmpty() ? orEmpty(message) : name + ": " + orEmpty(message);
        }
    }

    public record Entry(String name, List<String> path, Status status, int line, double durationMs, long firstLog,
            long endLog, Failure error, String reason) {
        public String fullName() {
            return path.isEmpty() ? name : String.join(FULL_NAME_SEPARATOR, path);
        }

        public boolean failed() {
            return status == Status.FAILED || status == Status.CANCELLED;
        }
    }

    public record LogSlice(long dropped, List<String> lines) {
    }

    public static TestReport of(JsonBaseElement result) {
        if (result == null || !result.isJsonObject()) {
            return null;
        }
        final var report = result.asJsonObject();
        final var tests = report.get(TESTS);
        final var summary = report.get(SUMMARY);
        if (tests == null || !tests.isJsonArray() || summary == null || !summary.isJsonObject()) {
            return null;
        }
        final var entries = new ArrayList<Entry>();
        for (final var test : tests.asJsonArray()) {
            if (test.isJsonObject()) {
                entries.add(entryOf(test.asJsonObject()));
            }
        }
        return new TestReport(List.copyOf(entries), (long) numberOf(report, "logLinesEmitted"));
    }

    private static Entry entryOf(JsonObject test) {
        final var name = orEmpty(Connection.stringOf(test, "name"));
        final var path = DumpScope.stringsOf(test, "path");
        final var logRange = test.get("logRange");
        long first = 0;
        long end = 0;
        if (logRange != null && logRange.isJsonArray() && logRange.asJsonArray().size() == 2) {
            first = (long) doubleOf(logRange.asJsonArray().get(0));
            end = (long) doubleOf(logRange.asJsonArray().get(1));
        }
        final var error = test.get("error");
        return new Entry(name, path, statusOf(Connection.stringOf(test, "status")), (int) numberOf(test, "line"),
                numberOf(test, "durationMs"), first, end,
                error != null && error.isJsonObject() ? failureOf(error.asJsonObject()) : null,
                Connection.stringOf(test, "reason"));
    }

    private static Failure failureOf(JsonObject error) {
        return new Failure(Connection.stringOf(error, "name"), Connection.stringOf(error, "code"),
                Connection.stringOf(error, "operator"), Connection.stringOf(error, "message"),
                Connection.stringOf(error, "actual"), Connection.stringOf(error, "expected"),
                Connection.stringOf(error, "stack"));
    }

    private static Status statusOf(String status) {
        if (status == null) {
            return Status.FAILED;
        }
        try {
            return Status.valueOf(status.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Status.FAILED;
        }
    }

    private static double numberOf(JsonObject object, String field) {
        return doubleOf(object.get(field));
    }

    private static double doubleOf(JsonBaseElement value) {
        return value != null && value.isJsonNumber() ? value.asJsonNumber().doubleValue() : 0;
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    public LogSlice logsOf(Entry entry, List<String> logs) {
        final var offset = logLinesEmitted - logs.size();
        final var lines = new ArrayList<String>();
        final var to = Math.min(entry.endLog(), logLinesEmitted);
        for (var line = Math.max(entry.firstLog(), offset); line < to; line++) {
            lines.add(logs.get((int) (line - offset)));
        }
        final var dropped = Math.max(0, Math.min(entry.endLog(), offset) - entry.firstLog());
        return new LogSlice(dropped, List.copyOf(lines));
    }
}
