package org.ccg.mpp.client;

import java.io.PrintStream;
import java.util.List;

public final class TestOutput {
    private static final String TEST_INDENT = "  ";
    private static final String DETAIL_INDENT = "    ";
    private static final String LOG_PREFIX = "| ";

    private final PrintStream out;
    private final boolean github;

    public TestOutput(PrintStream out, boolean github) {
        this.out = out;
        this.github = github;
    }

    public void file(TestCommand.FileResult result) {
        if (result.error() != null) {
            out.println("ERROR " + result.path() + ": " + result.error());
            printLogs(result.logs(), 0);
            annotate(result.path(), 0, result.path(), result.error());
            return;
        }
        final var report = result.report();
        if (report.tests().isEmpty()) {
            out.println("NO TESTS " + result.path());
            return;
        }
        out.println(result.path());
        for (final var entry : report.tests()) {
            entry(result, entry);
        }
    }

    private void entry(TestCommand.FileResult result, TestReport.Entry entry) {
        switch (entry.status()) {
            case PASSED ->
                out.println(TEST_INDENT + "PASS " + entry.fullName() + " (" + millis(entry.durationMs()) + " ms)");
            case SKIPPED -> out.println(TEST_INDENT + "SKIP " + entry.fullName() + reasonOf(entry));
            case TODO -> out.println(TEST_INDENT + "TODO " + entry.fullName() + reasonOf(entry));
            default -> failure(result, entry);
        }
    }

    private void failure(TestCommand.FileResult result, TestReport.Entry entry) {
        final var label = entry.status() == TestReport.Status.CANCELLED ? "CANCELLED " : "FAIL ";
        out.println(TEST_INDENT + label + entry.fullName() + " (" + millis(entry.durationMs()) + " ms)");
        final var message = messageOf(entry);
        for (final var line : message.split("\n", -1)) {
            if (!line.isEmpty()) {
                out.println(DETAIL_INDENT + line);
            }
        }
        if (entry.error() != null && entry.error().stack() != null) {
            for (final var line : entry.error().stack().split("\n", -1)) {
                if (line.strip().startsWith("at ")) {
                    out.println(DETAIL_INDENT + line.strip());
                }
            }
        }
        final var slice = result.report().logsOf(entry, result.logs());
        printLogs(slice.lines(), slice.dropped());
        annotate(result.path(), entry.line(), entry.fullName(), message);
    }

    private void printLogs(List<String> lines, long dropped) {
        if (dropped > 0) {
            out.println(DETAIL_INDENT + LOG_PREFIX + "(" + dropped + " earlier log lines were dropped)");
        }
        for (final var line : lines) {
            out.println(DETAIL_INDENT + LOG_PREFIX + line);
        }
    }

    static String messageOf(TestReport.Entry entry) {
        if (entry.error() != null) {
            return entry.error().headline();
        }
        return entry.status() == TestReport.Status.CANCELLED ? "cancelled" : "failed";
    }

    private static String reasonOf(TestReport.Entry entry) {
        return entry.reason() == null || entry.reason().isEmpty() ? "" : " (" + entry.reason() + ")";
    }

    static long millis(double durationMs) {
        return Math.round(durationMs);
    }

    private void annotate(String file, int line, String title, String message) {
        if (!github) {
            return;
        }
        out.println("::error file=" + property(file) + (line > 0 ? ",line=" + line : "") + ",title=" + property(title)
                + "::" + data(message));
    }

    static String data(String value) {
        return value.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A");
    }

    static String property(String value) {
        return data(value).replace(":", "%3A").replace(",", "%2C");
    }

    public void summary(List<TestCommand.FileResult> results, long durationMs) {
        final var counts = new long[TestReport.Status.values().length];
        var errors = 0;
        for (final var result : results) {
            if (result.error() != null) {
                errors++;
                continue;
            }
            for (final var entry : result.report().tests()) {
                counts[entry.status().ordinal()]++;
            }
        }
        var tests = 0L;
        for (final var count : counts) {
            tests += count;
        }
        final var cancelled = counts[TestReport.Status.CANCELLED.ordinal()];
        out.println("tests " + tests + ", passed " + counts[TestReport.Status.PASSED.ordinal()] + ", failed "
                + counts[TestReport.Status.FAILED.ordinal()] + ", skipped "
                + counts[TestReport.Status.SKIPPED.ordinal()] + ", todo " + counts[TestReport.Status.TODO.ordinal()]
                + (cancelled > 0 ? ", cancelled " + cancelled : "") + ", files " + results.size()
                + (errors > 0 ? ", file errors " + errors : "") + ", " + durationMs + " ms");
    }
}
