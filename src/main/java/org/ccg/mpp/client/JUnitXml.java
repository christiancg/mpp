package org.ccg.mpp.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.ccg.mpp.fs.io.LocalTrees;

public final class JUnitXml {
    private static final double MILLIS_PER_SECOND = 1000.0;
    private static final int CONTROL_LIMIT = 0x20;
    private static final String QUOTE = "\"";

    private JUnitXml() {
    }

    public static void write(Path file, List<TestCommand.FileResult> results) {
        try (var output = LocalTrees.create(file, true)) {
            output.write(render(results).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new ClientException("cannot write the JUnit report '" + file + "': " + e.getMessage(),
                    ClientException.FAILED, e);
        }
    }

    public static String render(List<TestCommand.FileResult> results) {
        final var xml = new StringBuilder(4096).append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        final var totals = new Counts();
        final var suites = new StringBuilder(4096);
        for (final var result : results) {
            final var counts = countsOf(result);
            totals.add(counts);
            suite(suites, result, counts);
        }
        xml.append("<testsuites").append(totals.attributes()).append(">\n").append(suites).append("</testsuites>\n");
        return xml.toString();
    }

    private static final class Counts {
        private long tests;
        private long failures;
        private long errors;
        private long skipped;
        private long durationMs;

        void add(Counts other) {
            tests += other.tests;
            failures += other.failures;
            errors += other.errors;
            skipped += other.skipped;
            durationMs += other.durationMs;
        }

        String attributes() {
            return attribute("tests", String.valueOf(tests)) + attribute("failures", String.valueOf(failures))
                    + attribute("errors", String.valueOf(errors)) + attribute("skipped", String.valueOf(skipped))
                    + attribute("time", seconds(durationMs));
        }
    }

    private static Counts countsOf(TestCommand.FileResult result) {
        final var counts = new Counts();
        counts.durationMs = result.durationMs();
        if (result.error() != null) {
            counts.tests = 1;
            counts.errors = 1;
            return counts;
        }
        for (final var entry : result.report().tests()) {
            counts.tests++;
            switch (entry.status()) {
                case FAILED -> counts.failures++;
                case CANCELLED -> counts.errors++;
                case SKIPPED, TODO -> counts.skipped++;
                default -> {
                }
            }
        }
        return counts;
    }

    private static void suite(StringBuilder xml, TestCommand.FileResult result, Counts counts) {
        xml.append("  <testsuite").append(attribute("name", result.path())).append(counts.attributes()).append(">\n");
        if (result.error() != null) {
            xml.append("    <testcase").append(attribute("classname", result.path()))
                    .append(attribute("name", result.path())).append(attribute("time", seconds(result.durationMs())))
                    .append(attribute("file", result.path())).append(">\n      <error")
                    .append(attribute("message", result.error())).append(attribute("type", "error")).append('>')
                    .append(text(result.error())).append("</error>\n");
            systemOut(xml, result.logs());
            xml.append("    </testcase>\n");
        } else {
            for (final var entry : result.report().tests()) {
                testcase(xml, result, entry);
            }
        }
        xml.append("  </testsuite>\n");
    }

    private static void testcase(StringBuilder xml, TestCommand.FileResult result, TestReport.Entry entry) {
        final var suites = entry.path().size() > 1
                ? entry.path().subList(0, entry.path().size() - 1)
                : List.<String>of();
        final var classname = suites.isEmpty()
                ? result.path()
                : result.path() + TestReport.FULL_NAME_SEPARATOR + String.join(TestReport.FULL_NAME_SEPARATOR, suites);
        xml.append("    <testcase").append(attribute("classname", classname)).append(attribute("name", entry.name()))
                .append(attribute("time", seconds(Math.round(entry.durationMs()))))
                .append(attribute("file", result.path()));
        if (entry.line() > 0) {
            xml.append(attribute("line", String.valueOf(entry.line())));
        }
        xml.append(">\n");
        outcome(xml, entry);
        systemOut(xml, result.report().logsOf(entry, result.logs()).lines());
        xml.append("    </testcase>\n");
    }

    private static void outcome(StringBuilder xml, TestReport.Entry entry) {
        final var message = TestOutput.messageOf(entry);
        final var error = entry.error();
        final var body = error != null && error.stack() != null ? error.stack() : message;
        final var type = error != null && error.name() != null ? error.name() : "Error";
        switch (entry.status()) {
            case FAILED -> xml.append("      <failure").append(attribute("message", message))
                    .append(attribute("type", type)).append('>').append(text(body)).append("</failure>\n");
            case CANCELLED -> xml.append("      <error").append(attribute("message", message))
                    .append(attribute("type", "cancelled")).append('>').append(text(body)).append("</error>\n");
            case SKIPPED, TODO -> {
                final var reason = entry.reason() == null
                        ? entry.status().name().toLowerCase(Locale.ROOT)
                        : entry.reason();
                xml.append("      <skipped").append(attribute("message", reason)).append("/>\n");
            }
            default -> {
            }
        }
    }

    private static void systemOut(StringBuilder xml, List<String> lines) {
        if (!lines.isEmpty()) {
            xml.append("      <system-out>").append(text(String.join("\n", lines) + "\n")).append("</system-out>\n");
        }
    }

    private static String seconds(long millis) {
        return String.format(Locale.ROOT, "%.3f", millis / MILLIS_PER_SECOND);
    }

    private static String attribute(String name, String value) {
        return " " + name + "=" + QUOTE + escape(value, true) + QUOTE;
    }

    private static String text(String value) {
        return escape(value, false);
    }

    public static String escape(String value, boolean inAttribute) {
        final var escaped = new StringBuilder(value.length() + 16);
        for (var i = 0; i < value.length(); i++) {
            final var c = value.charAt(i);
            switch (c) {
                case '<' -> escaped.append("&lt;");
                case '>' -> escaped.append("&gt;");
                case '&' -> escaped.append("&amp;");
                case '"' -> escaped.append("&quot;");
                case '\'' -> escaped.append("&apos;");
                case '\n' -> escaped.append(inAttribute ? "&#10;" : "\n");
                case '\r' -> escaped.append("&#13;");
                case '\t' -> escaped.append(inAttribute ? "&#9;" : "\t");
                default -> appendChecked(escaped, value, i);
            }
            if (Character.isHighSurrogate(c) && i + 1 < value.length()
                    && Character.isLowSurrogate(value.charAt(i + 1))) {
                escaped.append(value.charAt(++i));
            }
        }
        return escaped.toString();
    }

    private static void appendChecked(StringBuilder escaped, String value, int index) {
        final var c = value.charAt(index);
        final var pairedHigh = Character.isHighSurrogate(c) && index + 1 < value.length()
                && Character.isLowSurrogate(value.charAt(index + 1));
        final var lone = Character.isSurrogate(c) && !pairedHigh;
        if (c < CONTROL_LIMIT || c == '￾' || c == '￿' || lone) {
            escaped.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
        } else {
            escaped.append(c);
        }
    }
}
