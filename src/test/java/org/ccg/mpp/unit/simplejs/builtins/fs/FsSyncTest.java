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

public class FsSyncTest {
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

    @ParameterizedTest
    @ValueSource(strings = {"utf8", "utf-8", "base64", "base64url", "hex", "latin1", "binary", "ascii", "utf16le"})
    public void test_write_then_read_round_trips_every_encoding(String encoding) {
        final var text = "ascii".equals(encoding) ? "plain text" : "héllo wörld!";
        assertEquals("true",
                eval("const encoded = Buffer.from('" + text + "').toString('" + encoding + "');"
                        + " fs.writeFileSync('/e.bin', encoded, '" + encoding + "');"
                        + " return fs.readFileSync('/e.bin', { encoding: '" + encoding + "' }) === encoded"
                        + " && fs.readFileSync('/e.bin', 'utf8') === '" + text + "';"));
    }

    @Test
    public void test_a_read_without_encoding_is_a_buffer() {
        assertEquals("[true,true,\"hi\"]", eval("fs.writeFileSync('/b.txt', 'hi'); const b = fs.readFileSync('/b.txt');"
                + " return [b instanceof Uint8Array, Buffer.isBuffer(b), b.toString()];"));
        assertEquals("\"hi\"", eval("return fs.readFileSync('/b.txt', { encoding: null }).toString();"));
        assertEquals("\"hi\"", eval("return fs.readFileSync('/b.txt', 'buffer').toString();"));
    }

    @Test
    public void test_writes_accept_typed_arrays_and_data_views() {
        assertEquals("\"010203|0102\"",
                eval("fs.writeFileSync('/t.bin', new Uint8Array([1, 2, 3]));"
                        + " fs.writeFileSync('/d.bin', new DataView(new Uint8Array([9, 1, 2, 9]).buffer, 1, 2));"
                        + " return fs.readFileSync('/t.bin', 'hex') + '|' + fs.readFileSync('/d.bin', 'hex');"));
        assertEquals("\"TypeError ERR_INVALID_ARG_TYPE\"",
                eval("try { fs.writeFileSync('/x', 42); } catch (e) { return e.name + ' ' + e.code; }"));
    }

    @Test
    public void test_write_and_append_flags() {
        assertEquals("\"abc\"", eval("fs.writeFileSync('/f.txt', 'a'); fs.appendFileSync('/f.txt', 'b');"
                + " fs.writeFileSync('/f.txt', 'c', { flag: 'a' }); return fs.readFileSync('/f.txt', 'utf8');"));
        assertEquals("\"EEXIST\"",
                eval("try { fs.writeFileSync('/f.txt', 'x', { flag: 'wx' }); }" + " catch (e) { return e.code; }"));
        assertEquals("\"new\"", eval(
                "fs.writeFileSync('/g.txt', 'new', { flag: 'ax' });" + " return fs.readFileSync('/g.txt', 'utf8');"));
        assertEquals("\"EINVAL\"",
                eval("try { fs.readFileSync('/g.txt', { flag: 'w' }); } catch (e) { return e.code; }"));
    }

    @Test
    public void test_empty_files_and_zero_length_writes() {
        assertEquals("[0,\"\",0]",
                eval("fs.writeFileSync('/empty', ''); const s = fs.statSync('/empty');"
                        + " fs.appendFileSync('/empty', new Uint8Array(0));"
                        + " return [s.size, fs.readFileSync('/empty', 'utf8'), fs.readFileSync('/empty').length];"));
    }

    @Test
    public void test_stat_and_lstat() {
        assertEquals("[true,false,5,true,true,33188,1]",
                eval("fs.writeFileSync('/s.txt', 'hello');"
                        + " const s = fs.statSync('/s.txt'); return [s.isFile(), s.isDirectory(), s.size,"
                        + " s.mtime instanceof Date, s.mtime.getTime() === s.mtimeMs, s.mode, s.nlink];"));
        assertEquals("[false,true,16877,false]", eval("fs.mkdirSync('/dir'); const s = fs.lstatSync('/dir');"
                + " return [s.isFile(), s.isDirectory(), s.mode, s.isSymbolicLink()];"));
        assertEquals("true", eval("return fs.statSync('/missing', { throwIfNoEntry: false }) === undefined;"));
    }

    @Test
    public void test_mkdir_recursive_returns_the_first_folder_created() {
        assertEquals("[\"/a\",\"/a/b/c/d\",null]", eval("const first = fs.mkdirSync('/a/b/c', { recursive: true });"
                + " const second = fs.mkdirSync('/a/b/c/d', { recursive: true });"
                + " const third = fs.mkdirSync('/a/b', { recursive: true }); return [first, second, third ?? null];"));
        assertEquals("[null,\"EEXIST\",\"ENOENT\"]", eval("const made = fs.mkdirSync('/solo');"
                + " let again; try { fs.mkdirSync('/solo'); } catch (e) { again = e.code; }"
                + " let deep; try { fs.mkdirSync('/p/q/r'); } catch (e) { deep = e.code; } return [made ?? null, again, deep];"));
    }

    @Test
    public void test_readdir_names_file_types_and_recursion_follow_the_listing() {
        assertEquals(
                "[[\"a.txt\",\"sub\"],[\"a.txt\",\"sub\",\"sub/b.txt\",\"sub/deep\"],"
                        + "[\"a.txt:file:/\",\"sub:dir:/\",\"b.txt:file:/sub\",\"deep:dir:/sub\"]]",
                eval("fs.mkdirSync('/sub/deep', { recursive: true }); fs.writeFileSync('/a.txt', '');"
                        + " fs.writeFileSync('/sub/b.txt', ''); return [fs.readdirSync('/'),"
                        + " fs.readdirSync('/', { recursive: true }), fs.readdirSync('/', { recursive: true,"
                        + " withFileTypes: true }).map(d => d.name + ':' + (d.isDirectory() ? 'dir' : 'file') + ':'"
                        + " + d.parentPath)];"));
        assertEquals("[\"ENOTDIR\",\"ENOENT\"]", eval("const codes = []; for (const p of ['/a.txt', '/nope']) {"
                + " try { fs.readdirSync(p); } catch (e) { codes.push(e.code); } } return codes;"));
    }

    @Test
    public void test_rm_force_and_recursive() {
        assertEquals("[false,\"ENOENT\",\"EISDIR\",false]", eval("fs.mkdirSync('/r/s', { recursive: true });"
                + " fs.writeFileSync('/r/s/f', 'x'); fs.writeFileSync('/f', 'x'); fs.rmSync('/f');"
                + " const codes = [fs.existsSync('/f')]; try { fs.rmSync('/f'); } catch (e) { codes.push(e.code); }"
                + " fs.rmSync('/f', { force: true }); try { fs.rmSync('/r'); } catch (e) { codes.push(e.code); }"
                + " fs.rmSync('/r', { recursive: true }); codes.push(fs.existsSync('/r')); return codes;"));
    }

    @Test
    public void test_rmdir_and_unlink() {
        assertEquals("[\"ENOTEMPTY\",\"ENOTDIR\",\"EISDIR\",\"ENOENT\",false,false]",
                eval("fs.mkdirSync('/d/e', { recursive: true }); fs.writeFileSync('/file', '');"
                        + " const codes = []; for (const call of [() => fs.rmdirSync('/d'), () => fs.rmdirSync('/file'),"
                        + " () => fs.unlinkSync('/d'), () => fs.unlinkSync('/none')]) { try { call(); }"
                        + " catch (e) { codes.push(e.code); } } fs.rmdirSync('/d', { recursive: true });"
                        + " fs.unlinkSync('/file'); return [...codes, fs.existsSync('/d'), fs.existsSync('/file')];"));
    }

    @Test
    public void test_rename_over_an_existing_file_replaces_it() {
        assertEquals("[false,\"new\"]", eval("fs.writeFileSync('/old', 'new'); fs.writeFileSync('/target', 'stale');"
                + " fs.renameSync('/old', '/target'); return [fs.existsSync('/old'), fs.readFileSync('/target', 'utf8')];"));
        assertEquals("[\"ENOENT\",\"rename\",\"/ghost\",\"/x\"]", eval("try { fs.renameSync('/ghost', '/x'); }"
                + " catch (e) { return [e.code, e.syscall, e.path, e.dest]; }"));
    }

    @Test
    public void test_copy_file_with_and_without_excl() {
        assertEquals("[\"src\",\"EEXIST\",\"src\"]",
                eval("fs.writeFileSync('/src', 'src'); fs.writeFileSync('/dst', 'x');"
                        + " fs.copyFileSync('/src', '/dst'); let excl; try { fs.copyFileSync('/src', '/dst',"
                        + " fs.constants.COPYFILE_EXCL); } catch (e) { excl = e.code; } fs.copyFileSync('/src', '/fresh',"
                        + " fs.constants.COPYFILE_EXCL); return [fs.readFileSync('/dst', 'utf8'), excl,"
                        + " fs.readFileSync('/fresh', 'utf8')];"));
    }

    @Test
    public void test_access_and_exists() {
        assertEquals("[\"ok\",\"ENOENT\",\"EACCES\",\"ok\",true,false,false]", eval("fs.writeFileSync('/a', '');"
                + " fs.mkdirSync('/dir'); const out = []; for (const call of [() => fs.accessSync('/a',"
                + " fs.constants.R_OK | fs.constants.W_OK), () => fs.accessSync('/b'), () => fs.accessSync('/a',"
                + " fs.constants.X_OK), () => fs.accessSync('/dir', fs.constants.X_OK)]) { try { call();"
                + " out.push('ok'); } catch (e) { out.push(e.code); } }"
                + " return [...out, fs.existsSync('/a'), fs.existsSync('/b'), fs.existsSync(42)];"));
    }

    @Test
    public void test_constants_and_unsupported_functions() {
        assertEquals("[0,4,2,1,1,\"ENOSYS\",\"fs.watch is not supported\",\"ENOSYS\"]",
                eval("const c = fs.constants; const out = [c.F_OK, c.R_OK, c.W_OK, c.X_OK, c.COPYFILE_EXCL];"
                        + " try { fs.symlinkSync('/a', '/b'); } catch (e) { out.push(e.code); }"
                        + " try { fs.watch('/a'); } catch (e) { out.push(e.message); }"
                        + " return fs.promises.chmod('/a', 0o644).catch(e => [...out, e.code]);"));
    }

    @Test
    public void test_an_empty_path_is_enoent_and_argument_errors_throw_before_any_callback() {
        assertEquals(
                "[false,\"ENOENT\",\"ENOENT\",\"ENOENT\",\"ENOENT\",\"ERR_INVALID_ARG_TYPE\","
                        + "\"ERR_INVALID_ARG_TYPE\",\"ERR_INVALID_ARG_TYPE\"]",
                eval("const out = [fs.existsSync('')]; for (const call of [() => fs.statSync(''), () => fs.readdirSync(''),"
                        + " () => fs.readFileSync(''), () => fs.accessSync(''), () => fs.readFile(5, () => undefined),"
                        + " () => fs.createReadStream(5), () => fs.createWriteStream('a', 5)]) {"
                        + " try { call(); out.push('ok'); } catch (e) { out.push(e.code); } } return out;"));
    }
}
