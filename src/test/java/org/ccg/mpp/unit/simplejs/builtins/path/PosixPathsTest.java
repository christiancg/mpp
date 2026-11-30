package org.ccg.mpp.unit.simplejs.builtins.path;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.ccg.mpp.simplejs.builtins.path.PosixPaths;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class PosixPathsTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"''|.", "/foo/bar//baz/asdf/quux/..|/foo/bar/baz/asdf", "../a/./b/|../a/b/",
            "/..|/", "/../x|/x", "a/../..|..", "./|./", ".|.", "//a//|/a/", "a/b/../../..|..", "/a/b/c/../../d|/a/d",
            "..a/b|..a/b", "a/.../b|a/.../b"})
    public void test_normalize(String input, String expected) {
        assertEquals(expected, PosixPaths.normalize(input));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"/foo,bar,baz/asdf,quux,..|/foo/bar/baz/asdf", "foo,,bar|foo/bar", ",|.",
            "/,..|/", "a,/b|a/b", "..,a|../a"})
    public void test_join(String parts, String expected) {
        assertEquals(expected, PosixPaths.join(List.of(parts.split(",", -1))));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"/foo/bar,./baz|/foo/bar/baz", "/foo/bar,/tmp/file/|/tmp/file",
            "a,../../..,b|/b", "''|/", "x/y|/x/y", "/a/../b|/b", "/../x|/x", ".|/", "a/,b/|/a/b"})
    public void test_resolve_against_the_project_root(String parts, String expected) {
        assertEquals(expected, PosixPaths.resolve(List.of("''".equals(parts) ? new String[]{""} : parts.split(","))));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"/data/orandea/test/aaa|/data/orandea/impl/bbb|../../impl/bbb", "/a/b|/a/b|''",
            "/a/b|/a/b/c|c", "/a/b/c|/a/b|..", "/|/x/y|x/y", "/x/y|/|../..", "/foo|/foobar|../foobar",
            "/foobar|/foo|../foo", "a|b|../b"})
    public void test_relative_both_directions(String from, String to, String expected) {
        assertEquals("''".equals(expected) ? "" : expected, PosixPaths.relative(from, to));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"/foo/bar/baz/asdf/quux|/foo/bar/baz/asdf", "/a|/", "a|.", "''|.", "//a|//",
            "/a/b/|/a", "a/b//|a"})
    public void test_dirname(String input, String expected) {
        assertEquals(expected, PosixPaths.dirname("''".equals(input) ? "" : input));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"/foo/bar/baz/asdf/quux.html||quux.html",
            "/foo/bar/baz/asdf/quux.html|.html|quux", "/a/b/|-|b", "file.txt|file.txt|''", "a.html|html|a.",
            "/a/b.c/|.c|b", "''|-|''", "//|-|''"})
    public void test_basename(String input, String suffix, String expected) {
        final var actual = PosixPaths.basename("''".equals(input) ? "" : input, "-".equals(suffix) ? null : suffix);
        assertEquals("''".equals(expected) ? "" : expected, actual);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"index.html|.html", "index.coffee.md|.md", "index.|.", "index|''", ".index|''",
            ".index.md|.md", ".bashrc|''", "a.|.", "a.b.c|.c", "/a.b/c|''", "..|''"})
    public void test_extname_edge_cases(String input, String expected) {
        assertEquals("''".equals(expected) ? "" : expected, PosixPaths.extname(input));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"/home/user/dir/file.txt|/|/home/user/dir|file.txt|.txt|file",
            "file|''|''|file|''|file", "/|/|/|''|''|''", ".bashrc|''|''|.bashrc|''|.bashrc",
            "a/b.c.d|''|a|b.c.d|.d|b.c"})
    public void test_parse_and_format_round_trip(String input, String root, String dir, String base, String ext,
            String name) {
        final var parsed = PosixPaths.parse(input);
        assertEquals(new PosixPaths.Parsed(blank(root), blank(dir), blank(base), blank(ext), blank(name)), parsed);
        if (!"/".equals(input)) {
            assertEquals(input,
                    PosixPaths.format(parsed.root(), parsed.dir(), parsed.base(), parsed.name(), parsed.ext()));
        }
    }

    private static String blank(String value) {
        return "''".equals(value) ? "" : value;
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"/ignored|/home/user/dir|file.txt|''|''|/home/user/dir/file.txt",
            "/|''|file.txt|''|''|/file.txt", "/|''|''|file|.txt|/file.txt", "''|''|''|file|txt|file.txt",
            "''|dir|''|file|''|dir/file"})
    public void test_format(String root, String dir, String base, String name, String ext, String expected) {
        assertEquals(expected, PosixPaths.format(blank(root), blank(dir), blank(base), blank(name), blank(ext)));
    }
}
