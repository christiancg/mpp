package org.ccg.mpp.unit.simplejs.builtins.fs;

import static org.ccg.mpp.unit.simplejs.builtins.fs.FsTestSupport.eval;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import org.ccg.mpp.data.FileWriteMode;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.builtins.fs.FsErrors;
import org.ccg.mpp.simplejs.host.FileAccess;
import org.ccg.mpp.simplejs.host.FileAccessException;
import org.ccg.mpp.simplejs.host.FileRead;
import org.ccg.mpp.simplejs.host.FileStat;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class FsErrorsTest {
    private static final SimpleJs simpleJs = IocContainer.get(SimpleJs.class);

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
    @CsvSource({"404-14,open,ENOENT", "409-20,open,EEXIST", "409-11,mkdir,EEXIST", "409-21,open,EISDIR",
            "409-21,unlink,EISDIR", "409-21,copyfile,EISDIR", "409-21,rm,EISDIR", "409-21,rename,EISDIR",
            "409-21,mkdir,ENOTDIR", "409-21,scandir,ENOTDIR", "409-22,rmdir,ENOTEMPTY", "409-23,open,EBUSY",
            "413-2,open,EFBIG", "413-3,open,ENOSPC", "400-1,open,EINVAL", "400-51,open,EINVAL", "400-52,open,EINVAL",
            "403-1,open,EACCES", "409-6,open,EPERM", "503-1,open,EIO", "500-43,open,EIO", "500-42,open,EIO"})
    public void test_every_row_of_the_mapping(String errorCode, String syscall, String expected) {
        assertEquals(expected, FsErrors.systemCodeOf(new FileAccessException(null, errorCode, "x"), syscall));
    }

    @Test
    public void test_a_local_system_code_wins_and_a_missing_code_is_eio() {
        assertEquals("EBUSY", FsErrors.systemCodeOf(new FileAccessException("EBUSY", "409-23", "x"), "open"));
        assertEquals("EIO", FsErrors.systemCodeOf(new FileAccessException(null, null, "x"), "open"));
    }

    @Test
    public void test_the_error_carries_node_properties() {
        assertEquals(
                "[\"ENOENT: no such file or directory, open '/a/b'\",\"ENOENT\",-2,\"open\",\"/a/b\",false,true,"
                        + "\"Error\"]",
                eval("try { fs.readFileSync('a/./b'); } catch (e) { return [e.message, e.code,"
                        + " e.errno, e.syscall, e.path, 'dest' in e, e instanceof Error, e.name]; }"));
        assertEquals("[\"EISDIR: illegal operation on a directory, rename '/a' -> '/d'\",\"/d\"]",
                eval("fs.mkdirSync('/d');" + " fs.writeFileSync('/d/x', ''); fs.writeFileSync('/a', '');"
                        + " try { fs.renameSync('/a', '/d'); } catch (e) { return [e.message, e.dest]; }"));
    }

    @Test
    public void test_an_unmapped_code_is_eio_with_the_mpp_code_in_cause() {
        final var result = simpleJs.run("import fs from 'fs'; try { fs.readFileSync('/x'); } catch (e) {"
                + " return [e.code, e.errno, e.cause.code, e.cause.message, e.cause instanceof Error].join('|'); }",
                new Failing(new FileAccessException(null, "500-43", "disk on fire")));
        assertEquals("EIO|-5|500-43|disk on fire|true", result.getValue().asJsonString().getValue(),
                result.getErrorMessage());
    }

    @Test
    public void test_a_read_only_user_is_refused_writes_with_eacces() {
        final var setup = eval("fs.writeFileSync('/shared.txt', 'data'); return 'ok';");
        assertEquals("\"ok\"", setup);
        final var result = FsTestSupport.runAs(FsTestSupport.READER,
                "import fs from 'fs';" + " const read = fs.readFileSync('/shared.txt', 'utf8'); let write; try {"
                        + " fs.writeFileSync('/shared.txt', 'x'); } catch (e) { write = e.code; } let w; try {"
                        + " fs.accessSync('/shared.txt', fs.constants.W_OK); } catch (e) { w = e.code; }"
                        + " fs.accessSync('/shared.txt', fs.constants.R_OK); return [read, write, w];",
                FsTestSupport.limits());
        assertEquals("[\"data\",\"EACCES\",\"EACCES\"]", FsTestSupport.json(result));
    }

    @Test
    public void test_inside_a_transaction_reads_work_and_writes_are_eperm() {
        assertEquals("[\"before\",\"EPERM\",\"EPERM\"]", FsTestSupport.json(FsTestSupport.run("import fs from 'fs';"
                + " import db from 'db'; fs.writeFileSync('/t.txt', 'before'); return db.transaction(() => {"
                + " const out = [fs.readFileSync('/t.txt', 'utf8')]; for (const call of [() =>"
                + " fs.writeFileSync('/t.txt', 'during'), () => fs.mkdirSync('/m')]) { try { call(); } catch (e) {"
                + " out.push(e.code); } } return out; });")));
        assertEquals("\"before\"", eval("return fs.readFileSync('/t.txt', 'utf8');"));
    }

    private record Failing(FileAccessException failure) implements HostBindings, FileAccess {
        @Override
        public JsonObject args() {
            return new JsonObject();
        }

        @Override
        public ProjectAccess project() {
            return null;
        }

        @Override
        public Consumer<String> console() {
            return _ -> {
            };
        }

        @Override
        public ResourceLimits limits() {
            return FsTestSupport.limits();
        }

        @Override
        public FileAccess files() {
            return this;
        }

        @Override
        public FileRead read(String path, LongConsumer chargeWindow) {
            throw failure;
        }

        @Override
        public void write(String path, byte[] content, FileWriteMode mode) {
            throw failure;
        }

        @Override
        public FileStat stat(String path) {
            throw failure;
        }

        @Override
        public List<FileStat> list(String path, boolean recursive) {
            throw failure;
        }

        @Override
        public int makeDirectory(String path, boolean recursive) {
            throw failure;
        }

        @Override
        public void delete(String path, boolean recursive) {
            throw failure;
        }

        @Override
        public void move(String from, String to, boolean overwrite) {
            throw failure;
        }

        @Override
        public boolean permits(String path, boolean write) {
            throw failure;
        }
    }
}
