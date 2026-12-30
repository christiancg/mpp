package org.ccg.mpp.unit.simplejs.builtins.fs;

import static org.ccg.mpp.unit.simplejs.builtins.fs.FsTestSupport.eval;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.simplejs.builtins.NativeDepth;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FsLimitsTest {
    private static final Configuration configuration = Configuration.getInstance();
    private static final String NO_UPLOAD_LEFT = " return fs.readdirSync('/', { recursive: true })"
            + ".filter(n => n.includes('.upload-')).length;";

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
        configuration.override(ConfigKey.MAX_REQUEST_BYTES, ConfigKey.MAX_REQUEST_BYTES.defaultValue());
        FsTestSupport.stopFiles();
    }

    @Test
    public void test_a_read_over_the_memory_budget_stops_the_run() {
        assertEquals("2097152", eval("fs.writeFileSync('/big', Buffer.alloc(2 * 1024 * 1024));"
                + " return String(fs.statSync('/big').size);").replace("\"", ""));
        final var result = FsTestSupport.runAs(FsTestSupport.WRITER,
                "import fs from 'fs';" + " try { fs.readFileSync('/big'); } catch (e) { return 'caught'; }",
                new ResourceLimits(-1, 30_000L, 200, 1024L * 1024));
        assertTrue(result.isError(), "the budget stop is not catchable");
        assertEquals(ScriptErrorNames.MEMORY, result.getErrorName(), result.getErrorMessage());
    }

    @Test
    public void test_a_write_over_the_max_file_size_is_efbig_before_any_request() {
        configuration.override(ConfigKey.FILES_MAX_FILE_BYTES, "1kb");
        assertEquals("[\"EFBIG\",false]", eval("const out = []; try { fs.writeFileSync('/f', Buffer.alloc(1025)); }"
                + " catch (e) { out.push(e.code); } out.push(fs.existsSync('/f')); return out;"));
        assertEquals("1024", eval("fs.writeFileSync('/f', Buffer.alloc(1024)); return String(fs.statSync('/f').size);")
                .replace("\"", ""));
    }

    @Test
    public void test_a_windowed_read_decodes_only_after_concatenating() {
        configuration.override(ConfigKey.FILES_MAX_READ_BYTES, "3");
        assertEquals("[\"héllo wörld\",true]",
                eval("fs.writeFileSync('/m', 'h\\u00e9llo w\\u00f6rld');"
                        + " return [fs.readFileSync('/m', 'utf8'), fs.readFileSync('/m').equals(Buffer.from("
                        + "'h\\u00e9llo w\\u00f6rld'))];"));
        assertEquals("[0,\"\"]", eval("fs.writeFileSync('/z', ''); return [fs.readFileSync('/z').length,"
                + " fs.readFileSync('/z', 'utf8')];"));
        assertEquals("3", eval("fs.writeFileSync('/three', 'abc'); return String(fs.readFileSync('/three').length);")
                .replace("\"", ""));
        assertEquals("4", eval("fs.writeFileSync('/four', 'abcd'); return String(fs.readFileSync('/four').length);")
                .replace("\"", ""));
    }

    @Test
    public void test_a_multi_chunk_write_lands_whole_and_leaves_no_hidden_sibling() {
        configuration.override(ConfigKey.MAX_REQUEST_BYTES, "5kb");
        assertEquals("[true,true,0]", FsTestSupport.json(FsTestSupport.run("import fs from 'fs';"
                + " const bytes = Buffer.alloc(3000); for (let i = 0; i < bytes.length; i++) bytes[i] = i % 251;"
                + " fs.writeFileSync('/up.bin', 'stale'); fs.writeFileSync('/up.bin', bytes);"
                + " fs.appendFileSync('/up.bin', bytes); const back = fs.readFileSync('/up.bin');"
                + " return [back.subarray(0, 3000).equals(bytes), back.subarray(3000).equals(bytes),"
                + " fs.readdirSync('/', { recursive: true }).filter(n => n.includes('.upload-')).length];")));
    }

    @Test
    public void test_a_failing_chunk_leaves_no_hidden_sibling_and_keeps_the_old_file() {
        configuration.override(ConfigKey.MAX_REQUEST_BYTES, "5kb");
        configuration.override(ConfigKey.FILES_MAX_BYTES_PER_PROJECT, "2000");
        assertEquals("0", eval("fs.writeFileSync('/keep.txt', 'old'); let code; try {"
                + " fs.writeFileSync('/keep.txt', Buffer.alloc(3000)); } catch (e) { code = e.code; }"
                + " if (code !== 'ENOSPC' || fs.readFileSync('/keep.txt', 'utf8') !== 'old') { return 'broken'; }"
                + NO_UPLOAD_LEFT).replace("\"", ""));
    }

    @Test
    public void test_create_mode_over_an_existing_file_cleans_up_its_sibling() {
        configuration.override(ConfigKey.MAX_REQUEST_BYTES, "5kb");
        assertEquals("0",
                eval("fs.writeFileSync('/c.bin', 'x'); let code; try { fs.writeFileSync('/c.bin',"
                        + " Buffer.alloc(3000), { flag: 'wx' }); } catch (e) { code = e.code; }"
                        + " if (code !== 'EEXIST') { return 'broken ' + code; }" + NO_UPLOAD_LEFT).replace("\"", ""));
    }

    @Test
    public void test_fs_calls_at_the_native_depth_limit_are_refused_before_any_request() {
        final var depth = (NativeDepth.MAX - NativeDepth.DB_CALL_RESERVE) / 2;
        final var refusal = "RangeError: " + NativeDepth.EXCEEDED;
        assertEquals("\"" + String.join("|", refusal, refusal, "ran", NativeDepth.EXCEEDED, "false") + "\"",
                FsTestSupport.json(FsTestSupport.runAs(FsTestSupport.WRITER, "import fs from 'fs';\n" + """
                        const rejected = [];
                        const attempts = [() => fs.writeFileSync('/deep', 'x'), () => fs.existsSync('/'),
                            () => { fs.promises.readFile('/').catch(e => rejected.push(e.message)); }];
                        function nest(n, attempt) {
                            if (n === 0) {
                                try { attempt(); return 'ran'; } catch (e) { return e.name + ': ' + e.message; }
                            }
                            return [0].map(() => nest(n - 1, attempt))[0];
                        }
                        const outcomes = attempts.map(attempt => nest(%d, attempt));
                        await null;
                        return [...outcomes, rejected[0], fs.existsSync('/deep')].join('|');
                        """.formatted(depth), new ResourceLimits(-1, 30_000L, 1000, 64L * 1024 * 1024))));
    }
}
