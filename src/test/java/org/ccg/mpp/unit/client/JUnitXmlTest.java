package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.JUnitXml;
import org.ccg.mpp.client.TestCommand;
import org.ccg.mpp.client.TestReport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

public class JUnitXmlTest {
    @TempDir
    Path work;

    private static TestReport.Entry entry(List<String> path, TestReport.Status status, TestReport.Failure error,
            String reason, long first, long end) {
        return new TestReport.Entry(path.getLast(), path, status, 7, 1500, first, end, error, reason);
    }

    private static Document parse(String xml) throws Exception {
        final var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static List<TestCommand.FileResult> sample() {
        final var failure = new TestReport.Failure("AssertionError", "ERR_ASSERTION", "strictEqual",
                "Expected <a> & \"b\" 'c'\u0001", "1", "2",
                "AssertionError [ERR_ASSERTION]: Expected\n    at main:8:3");
        final var report = new TestReport(
                List.of(entry(List.of("pricing", "passes"), TestReport.Status.PASSED, null, null, 0, 1),
                        entry(List.of("pricing", "nested", "fails"), TestReport.Status.FAILED, failure, null, 1, 3),
                        entry(List.of("skipped"), TestReport.Status.SKIPPED, null, "not <yet>", 3, 3),
                        entry(List.of("todo"), TestReport.Status.TODO, null, null, 3, 3),
                        entry(List.of("cancelled"), TestReport.Status.CANCELLED, null, null, 3, 3)),
                3);
        return List.of(
                new TestCommand.FileResult("tests/a.test.js", report, null, List.of("first", "<second>", "third"), 41),
                new TestCommand.FileResult("tests/b.test.js", null, "400-9 SyntaxError: <bad>", List.of("log"), 5));
    }

    @Test
    public void test_one_suite_per_file_with_counts_and_one_case_per_test() throws Exception {
        final var document = parse(JUnitXml.render(sample()));

        final var root = document.getDocumentElement();
        assertEquals("testsuites", root.getTagName());
        assertEquals("6", root.getAttribute("tests"));
        assertEquals("1", root.getAttribute("failures"));
        assertEquals("2", root.getAttribute("errors"));
        assertEquals("2", root.getAttribute("skipped"));
        assertEquals("0.046", root.getAttribute("time"));
        final var suites = document.getElementsByTagName("testsuite");
        assertEquals(2, suites.getLength());
        final var first = (Element) suites.item(0);
        assertEquals("tests/a.test.js", first.getAttribute("name"));
        assertEquals("5", first.getAttribute("tests"));
        assertEquals("0.041", first.getAttribute("time"));
        final var cases = first.getElementsByTagName("testcase");
        assertEquals(5, cases.getLength());
        final var failing = (Element) cases.item(1);
        assertEquals("tests/a.test.js > pricing > nested", failing.getAttribute("classname"));
        assertEquals("fails", failing.getAttribute("name"));
        assertEquals("1.500", failing.getAttribute("time"));
        assertEquals("tests/a.test.js", failing.getAttribute("file"));
        assertEquals("7", failing.getAttribute("line"));
        final var failure = (Element) failing.getElementsByTagName("failure").item(0);
        assertEquals("AssertionError", failure.getAttribute("type"));
        assertEquals("AssertionError: Expected <a> & \"b\" 'c'\\u0001", failure.getAttribute("message"));
        assertEquals("AssertionError [ERR_ASSERTION]: Expected\n    at main:8:3", failure.getTextContent());
        assertEquals("<second>\nthird\n", failing.getElementsByTagName("system-out").item(0).getTextContent());
        assertEquals("tests/a.test.js > pricing", ((Element) cases.item(0)).getAttribute("classname"));
        assertEquals("first\n", ((Element) cases.item(0)).getElementsByTagName("system-out").item(0).getTextContent());
        assertEquals(0, ((Element) cases.item(2)).getElementsByTagName("system-out").getLength());
        assertEquals("not <yet>",
                ((Element) ((Element) cases.item(2)).getElementsByTagName("skipped").item(0)).getAttribute("message"));
        assertEquals("todo",
                ((Element) ((Element) cases.item(3)).getElementsByTagName("skipped").item(0)).getAttribute("message"));
        assertEquals("cancelled",
                ((Element) ((Element) cases.item(4)).getElementsByTagName("error").item(0)).getAttribute("type"));
    }

    @Test
    public void test_a_file_error_is_one_case_with_an_error() throws Exception {
        final var document = parse(JUnitXml.render(sample()));
        final var second = (Element) document.getElementsByTagName("testsuite").item(1);
        assertEquals("1", second.getAttribute("tests"));
        assertEquals("1", second.getAttribute("errors"));
        final var error = (Element) second.getElementsByTagName("error").item(0);
        assertEquals("400-9 SyntaxError: <bad>", error.getAttribute("message"));
        assertEquals("log\n", second.getElementsByTagName("system-out").item(0).getTextContent());
    }

    @Test
    public void test_escaping_keeps_the_document_well_formed() throws Exception {
        assertEquals("&lt;&amp;&gt;&quot;&apos;", JUnitXml.escape("<&>\"'", false));
        assertEquals("a&#10;b&#13;&#9;", JUnitXml.escape("a\nb\r\t", true));
        assertEquals("a\nb&#13;\t", JUnitXml.escape("a\nb\r\t", false));
        assertEquals("\\u0000\\u001b\\uffff", JUnitXml.escape("\u0000\u001b￿", false));
        assertEquals("😀 \\ud83d \\ude00", JUnitXml.escape("😀 \uD83D \uDE00", false));
        final var name = "line\nbreak\r <&> \u0007";
        final var document = parse(
                JUnitXml.render(List.of(new TestCommand.FileResult(name, null, name, List.of(), 0))));
        assertEquals("line\nbreak\r <&> \\u0007",
                ((Element) document.getElementsByTagName("testsuite").item(0)).getAttribute("name"));
    }

    @Test
    public void test_write_creates_the_folders_and_a_bad_target_fails() throws Exception {
        final var target = work.resolve("reports/junit.xml");
        JUnitXml.write(target, sample());
        assertTrue(Files.readString(target, StandardCharsets.UTF_8).startsWith("<?xml"));
        Files.writeString(work.resolve("blocker"), "x");
        final var failure = assertThrows(ClientException.class,
                () -> JUnitXml.write(work.resolve("blocker/junit.xml"), sample()));
        assertEquals(ClientException.FAILED, failure.exitCode());
        assertFalse(failure.getMessage().isEmpty());
    }
}
