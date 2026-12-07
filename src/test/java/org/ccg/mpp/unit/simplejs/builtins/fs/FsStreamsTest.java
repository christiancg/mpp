package org.ccg.mpp.unit.simplejs.builtins.fs;

import static org.ccg.mpp.unit.simplejs.builtins.fs.FsTestSupport.eval;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FsStreamsTest {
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
    public void test_a_write_stream_writes_the_file_on_end_and_a_read_stream_reads_it_back_in_chunks() {
        assertEquals("[\"0123456789\",10,4,[\"0123\",\"4567\",\"89\"],10]",
                eval("""
                        const out = fs.createWriteStream("/stream.txt");
                        out.write("01234"); out.write(Buffer.from("56789"));
                        await new Promise((resolve, reject) => { out.on("finish", resolve); out.on("error", reject); out.end(); });
                        const input = fs.createReadStream("/stream.txt", { highWaterMark: 4 });
                        const chunks = [];
                        for await (const chunk of input) chunks.push(chunk.toString());
                        return [fs.readFileSync("/stream.txt", "utf8"), out.bytesWritten, 4, chunks, input.bytesRead];
                        """));
    }

    @Test
    public void test_a_read_stream_honours_start_end_and_encoding() {
        assertEquals("[\"2345\",\"ready\"]", eval("""
                fs.writeFileSync("/range.txt", "0123456789");
                const input = fs.createReadStream("/range.txt", { start: 2, end: 5, encoding: "utf8" });
                let ready = "pending";
                input.on("ready", () => { ready = "ready"; });
                let text = "";
                for await (const chunk of input) text += chunk;
                return [text, ready];
                """));
    }

    @Test
    public void test_an_append_stream_adds_to_the_existing_file() {
        assertEquals("\"first second\"", eval("""
                fs.writeFileSync("/log.txt", "first");
                const out = fs.createWriteStream("/log.txt", { flags: "a" });
                await new Promise((resolve) => out.end(" second", resolve));
                return fs.readFileSync("/log.txt", "utf8");
                """));
    }

    @Test
    public void test_a_missing_file_errors_the_read_stream_with_enoent() {
        assertEquals("\"ENOENT\"", eval("""
                const input = fs.createReadStream("/missing.txt");
                return await new Promise((resolve) => { input.on("error", (e) => resolve(e.code)); input.resume(); });
                """));
    }

    @Test
    public void test_a_read_stream_pipes_through_gzip_into_a_write_stream() {
        assertEquals("\"payload payload payload\"", eval("""
                import zlib from "zlib";
                import { pipeline } from "stream/promises";
                fs.writeFileSync("/plain.txt", "payload payload payload");
                await pipeline(fs.createReadStream("/plain.txt"), zlib.createGzip(), fs.createWriteStream("/plain.gz"));
                return zlib.gunzipSync(fs.readFileSync("/plain.gz")).toString();
                """));
    }
}
