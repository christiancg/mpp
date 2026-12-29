package org.ccg.mpp.unit.simplejs.builtins.fs;

import static org.ccg.mpp.unit.simplejs.builtins.fs.FsTestSupport.eval;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class FsPathsTest {
    @BeforeAll
    static void setUp() throws Exception {
        FsTestSupport.setUpServer();
    }

    @AfterAll
    static void tearDown() throws Exception {
        FsTestSupport.tearDownServer();
    }

    @BeforeEach
    void start() throws Exception {
        FsTestSupport.startFiles();
    }

    @AfterEach
    void stop() {
        FsTestSupport.stopFiles();
    }

    @Test
    public void test_every_spelling_of_the_root_lists_the_project_top_level() {
        assertEquals("[true,true,\"ENOENT\"]",
                eval("fs.mkdirSync('/public'); fs.writeFileSync('/a.txt', '');"
                        + " const root = JSON.stringify(fs.readdirSync('/')); const out = ['.', './'].map(p =>"
                        + " JSON.stringify(fs.readdirSync(p)) === root);"
                        + " try { fs.readdirSync(''); } catch (e) { out.push(e.code); } return out;"));
    }

    @Test
    public void test_relative_paths_resolve_against_the_root() {
        assertEquals("[\"x\",\"x\",\"x\"]", eval("fs.mkdirSync('a'); fs.writeFileSync('a/b.txt', 'x');"
                + " return ['/a/b.txt', './a/b.txt', 'a/./b.txt'].map(p => fs.readFileSync(p, 'utf8'));"));
    }

    @Test
    public void test_dot_dot_is_lexical_and_clamps_at_the_root() {
        assertEquals("[\"b\",\"x\",\"x\"]",
                eval("fs.writeFileSync('/b', 'b'); fs.writeFileSync('/x', 'x');"
                        + " return [fs.readFileSync('/a/../b', 'utf8'), fs.readFileSync('/../x', 'utf8'),"
                        + " fs.readFileSync('../../../x', 'utf8')];"));
        assertEquals("[\"/x\"]", eval("fs.writeFileSync('/../../x', 'x'); try { fs.readFileSync('/../nope'); }"
                + " catch (e) { return [e.path.replace('nope', 'x')]; }"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/a\\\\b", "/con", "/nul.txt", "/a*b", "/a?b", "/trailing.", "/ space", "/a%b"})
    public void test_invalid_names_are_einval(String path) {
        assertEquals("\"EINVAL\"", eval("try { fs.writeFileSync('" + path + "', 'x'); } catch (e) { return e.code; }"));
    }

    @Test
    public void test_a_non_string_path_is_a_type_error() {
        assertEquals("[\"TypeError ERR_INVALID_ARG_TYPE\",\"TypeError ERR_INVALID_ARG_TYPE\"]",
                eval("const out = []; for (const p of [Buffer.from('/a'), null]) { try { fs.statSync(p); }"
                        + " catch (e) { out.push(e.name + ' ' + e.code); } } return out;"));
    }

    @Test
    public void test_path_length_and_depth_limits() {
        assertEquals("[\"ok\",\"EINVAL\"]", eval("const seg = 'a'.repeat(255); const near = '/' + [seg, seg, seg,"
                + " 'b'.repeat(100)].join('/'); const over = '/' + [seg, seg, seg, 'b'.repeat(254), 'c'].join('/');"
                + " const out = []; for (const p of [near, over]) { try { fs.mkdirSync(p, { recursive: true });"
                + " out.push('ok'); } catch (e) { out.push(e.code); } } return [out[0], over.length === 1025 ? out[1]"
                + " : over.length];"));
        assertEquals("[\"ok\",\"EINVAL\"]", eval("const levels = n => '/' + Array.from({ length: n }, (_, i) =>"
                + " 'd' + i).join('/'); const out = []; for (const n of [32, 33]) { try {"
                + " fs.mkdirSync(levels(n), { recursive: true }); out.push('ok'); } catch (e) { out.push(e.code); } }"
                + " return out;"));
    }

    @Test
    public void test_a_case_colliding_sibling_is_eexist() {
        assertEquals("\"EEXIST\"", eval("fs.writeFileSync('/Readme.md', 'x'); try { fs.writeFileSync('/README.md',"
                + " 'y'); } catch (e) { return e.code; }"));
    }

    @Test
    public void test_writing_over_a_folder_is_eisdir() {
        assertEquals("\"EISDIR\"", eval("fs.mkdirSync('/directory'); try { fs.writeFileSync('/directory', 'x'); }"
                + " catch (e) { return e.code; }"));
    }
}
