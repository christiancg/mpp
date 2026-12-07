package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeStreamTest {
    @Test
    public void test_a_readable_emits_its_chunks_then_end_then_close() {
        assertRun("[\"data:a\",\"data:b\",\"data:c\",\"end\",\"close\"]", """
                import { Readable } from "stream";
                const events = [];
                const parts = ["a", "b", "c"];
                const r = new Readable({ read() { this.push(parts.length ? parts.shift() : null); } });
                r.on("data", (c) => events.push("data:" + c));
                r.on("end", () => events.push("end"));
                await new Promise((resolve) => r.on("close", () => { events.push("close"); resolve(); }));
                return JSON.stringify(events);
                """);
    }

    @Test
    public void test_paused_mode_reads_through_readable_events() {
        assertRun("{\"reads\":[\"he\",\"llo\"],\"ended\":true,\"flowing\":false}",
                """
                        import { Readable } from "stream";
                        const r = new Readable({ read() {} });
                        r.push("he"); r.push("llo"); r.push(null);
                        const reads = [];
                        r.on("readable", () => { let chunk; while ((chunk = r.read()) !== null) reads.push(chunk.toString()); });
                        await new Promise((resolve) => r.on("end", resolve));
                        return JSON.stringify({ reads, ended: r.readableEnded, flowing: r.readableFlowing });
                        """);
    }

    @Test
    public void test_read_n_takes_exactly_n_bytes_across_chunks() {
        assertRun("{\"a\":\"ab\",\"b\":\"cdef\",\"left\":1,\"rest\":\"g\"}", """
                import { Readable } from "stream";
                const r = new Readable({ read() {} });
                r.push("abc"); r.push("defg");
                const a = r.read(2).toString();
                const b = r.read(4).toString();
                const left = r.readableLength;
                r.push(null);
                const rest = r.read().toString();
                return JSON.stringify({ a, b, left, rest });
                """);
    }

    @Test
    public void test_write_returns_false_at_the_high_water_mark_and_drain_follows() {
        assertRun(
                "{\"results\":[true,false,false],\"events\":[\"write:1\",\"write:2\",\"write:3\"]"
                        + ",\"finished\":true,\"length\":0}",
                """
                        import { Writable } from "stream";
                        const events = [];
                        const w = new Writable({ objectMode: true, highWaterMark: 2, write(chunk, encoding, callback) { events.push("write:" + chunk); setTimeout(callback, 1); } });
                        const results = [w.write(1), w.write(2), w.write(3)];
                        w.on("drain", () => events.push("drain"));
                        await new Promise((resolve) => w.end(resolve));
                        return JSON.stringify({ results, events, finished: w.writableFinished, length: w.writableLength });
                        """);
    }

    @Test
    public void test_cork_batches_writes_into_writev() {
        assertRun("{\"batches\":[[\"a\",\"b\",\"c\"],[\"d\"]],\"corked\":1}",
                """
                        import { Writable } from "stream";
                        const batches = [];
                        const w = new Writable({ write(chunk, encoding, callback) { batches.push([chunk.toString()]); callback(); }, writev(chunks, callback) { batches.push(chunks.map((entry) => entry.chunk.toString())); callback(); } });
                        w.cork(); w.write("a"); w.write("b"); w.write("c");
                        const corked = w.writableCorked;
                        w.uncork();
                        await new Promise((resolve) => w.end("d", resolve));
                        return JSON.stringify({ batches, corked });
                        """);
    }

    @Test
    public void test_writable_errors_carry_node_codes() {
        assertRun("[\"ERR_STREAM_NULL_VALUES:TypeError\",\"ERR_INVALID_ARG_TYPE:TypeError\",\""
                + "callback:ERR_STREAM_WRITE_AFTER_END\",\"event:ERR_STREAM_WRITE_AFTER_END" + ":write after end\"]",
                """
                        import { Writable } from "stream";
                        const w = new Writable({ write(chunk, encoding, callback) { callback(); } });
                        const codes = [];
                        for (const attempt of [() => w.write(null), () => w.write(42)]) { try { attempt(); codes.push("none"); } catch (e) { codes.push(e.code + ":" + e.name); } }
                        w.end();
                        w.on("error", (e) => codes.push("event:" + e.code + ":" + e.message));
                        await new Promise((resolve) => w.write("late", (e) => { codes.push("callback:" + e.code); resolve(); }));
                        await new Promise((resolve) => setTimeout(resolve, 5));
                        return JSON.stringify(codes);
                        """);
    }

    @Test
    public void test_push_after_eof_errors_the_stream() {
        assertRun("{\"seen\":\"ERR_STREAM_PUSH_AFTER_EOF:stream.push() after EOF\",\"destroyed" + "\":true}",
                """
                        import { Readable } from "stream";
                        const r = new Readable({ read() {} });
                        r.push(null);
                        const seen = await new Promise((resolve) => { r.on("error", (e) => resolve(e.code + ":" + e.message)); r.push("x"); });
                        return JSON.stringify({ seen, destroyed: r.destroyed });
                        """);
    }

    @Test
    public void test_set_encoding_keeps_a_character_split_across_chunks() {
        assertRun("{\"parts\":[\"€uro\"],\"encoding\":\"utf8\"}", """
                import { Readable } from "stream";
                const bytes = Buffer.from("€uro");
                const r = new Readable({ read() {} });
                r.setEncoding("utf8");
                r.push(bytes.subarray(0, 1)); r.push(bytes.subarray(1)); r.push(null);
                const parts = [];
                for await (const chunk of r) parts.push(chunk);
                return JSON.stringify({ parts, encoding: r.readableEncoding });
                """);
    }

    @Test
    public void test_transform_flush_appends_the_final_chunk() {
        assertRun("[2,4,6,\"total=6\"]",
                """
                        import { Transform, Readable } from "stream";
                        let total = 0;
                        const sum = new Transform({ objectMode: true, transform(n, encoding, callback) { total += n; callback(null, n * 2); }, flush(callback) { callback(null, "total=" + total); } });
                        const out = await Readable.from([1, 2, 3]).pipe(sum).toArray();
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_pipeline_reports_the_first_error_and_destroys_every_stream() {
        assertRun("{\"message\":\"bad chunk\",\"written\":[\"ok\"],\"destroyed\":[true,true,true]}",
                """
                        import { Readable, Transform, Writable, pipeline } from "stream";
                        const source = Readable.from(["ok", "bad", "never"]);
                        const check = new Transform({ objectMode: true, transform(chunk, encoding, callback) { callback(chunk === "bad" ? new Error("bad chunk") : null, chunk); } });
                        const written = [];
                        const sink = new Writable({ objectMode: true, write(chunk, encoding, callback) { written.push(chunk); callback(); } });
                        const message = await new Promise((resolve) => pipeline(source, check, sink, (e) => resolve(e ? e.message : "none")));
                        return JSON.stringify({ message, written, destroyed: [source.destroyed, check.destroyed, sink.destroyed] });
                        """);
    }

    @Test
    public void test_pipeline_runs_an_async_generator_stage() {
        assertRun("[\"aa\",\"bb\"]",
                """
                        import { Readable, Writable } from "stream";
                        import { pipeline } from "stream/promises";
                        const out = [];
                        await pipeline(Readable.from(["a", "b"]), async function* (source) { for await (const chunk of source) yield chunk + chunk; }, new Writable({ objectMode: true, write(chunk, encoding, callback) { out.push(chunk); callback(); } }));
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_finished_reports_a_premature_close() {
        assertRun("\"ERR_STREAM_PREMATURE_CLOSE\"", """
                import { Readable, finished } from "stream";
                const r = new Readable({ read() {} });
                const result = new Promise((resolve) => finished(r, (e) => resolve(e ? e.code : "clean")));
                r.destroy();
                return JSON.stringify(await result);
                """);
    }

    @Test
    public void test_destroy_with_an_error_emits_error_then_close() {
        assertRun("{\"events\":[\"error:boom\",\"close\"],\"errored\":\"boom\",\"destroyed\":true}", """
                import { Readable } from "stream";
                const events = [];
                const r = new Readable({ read() {} });
                r.on("error", (e) => events.push("error:" + e.message));
                r.on("close", () => events.push("close"));
                r.destroy(new Error("boom"));
                await new Promise((resolve) => setTimeout(resolve, 5));
                return JSON.stringify({ events, errored: r.errored?.message, destroyed: r.destroyed });
                """);
    }

    @Test
    public void test_breaking_out_of_async_iteration_destroys_the_stream() {
        assertRun("{\"seen\":[1,2],\"destroyed\":true}", """
                import { Readable } from "stream";
                const r = Readable.from([1, 2, 3, 4]);
                const seen = [];
                for await (const n of r) { seen.push(n); if (n === 2) break; }
                await new Promise((resolve) => setTimeout(resolve, 5));
                return JSON.stringify({ seen, destroyed: r.destroyed });
                """);
    }

    @Test
    public void test_a_duplex_without_half_open_ends_its_writable_side() {
        assertRun("{\"events\":[\"end\",\"finish\"],\"allowHalfOpen\":false}",
                """
                        import { Duplex } from "stream";
                        const events = [];
                        const d = new Duplex({ allowHalfOpen: false, read() { this.push(null); }, write(chunk, encoding, callback) { callback(); } });
                        d.on("finish", () => events.push("finish"));
                        d.on("end", () => events.push("end"));
                        d.resume();
                        await new Promise((resolve) => d.on("close", resolve));
                        return JSON.stringify({ events, allowHalfOpen: d.allowHalfOpen });
                        """);
    }

    @Test
    public void test_default_high_water_marks_follow_node() {
        assertRun("[65536,16,65536,5,65536,16]",
                """
                        import { Readable, Writable, PassThrough, getDefaultHighWaterMark } from "stream";
                        return JSON.stringify([new Readable().readableHighWaterMark, new Readable({ objectMode: true }).readableHighWaterMark, new Writable().writableHighWaterMark, new PassThrough({ highWaterMark: 5 }).writableHighWaterMark, getDefaultHighWaterMark(false), getDefaultHighWaterMark(true)]);
                        """);
    }

    @Test
    public void test_readable_from_keeps_a_string_whole_and_iterator_helpers_chain() {
        assertRun("{\"whole\":[\"abc\"],\"picked\":[4,9,16],\"total\":16,\"some\":true}", """
                import { Readable } from "stream";
                const whole = await Readable.from("abc").toArray();
                const picked = await Readable.from([1, 2, 3, 4, 5, 6]).drop(1).take(3).map((n) => n * n).toArray();
                const total = await Readable.from([1, 2, 3]).reduce((a, b) => a + b, 10);
                const some = await Readable.from([1, 2, 3]).some((n) => n > 2);
                return JSON.stringify({ whole, picked, total, some });
                """);
    }

    @Test
    public void test_pipe_unpipes_on_request_and_respects_end_false() {
        assertRun("{\"out\":[\"one\"],\"sinkEnded\":false,\"paused\":true}",
                """
                        import { PassThrough, Writable } from "stream";
                        const source = new PassThrough();
                        const out = [];
                        const sink = new Writable({ write(chunk, encoding, callback) { out.push(chunk.toString()); callback(); } });
                        source.pipe(sink, { end: false });
                        source.write("one");
                        await new Promise((resolve) => setTimeout(resolve, 5));
                        source.unpipe(sink);
                        source.write("two");
                        source.end();
                        await new Promise((resolve) => setTimeout(resolve, 5));
                        return JSON.stringify({ out, sinkEnded: sink.writableEnded, paused: source.isPaused() });
                        """);
    }

    @Test
    public void test_stream_promises_finished_resolves_after_finish() {
        assertRun("{\"finished\":true,\"ended\":true}", """
                import { Writable } from "stream";
                import { finished } from "stream/promises";
                const w = new Writable({ write(chunk, encoding, callback) { callback(); } });
                w.end("x");
                await finished(w);
                return JSON.stringify({ finished: w.writableFinished, ended: w.writableEnded });
                """);
    }

    @Test
    public void test_a_gzip_stream_honours_its_level_and_counts_bytes_written() {
        assertRun(
                "{\"stored\":true,\"packed\":true,\"written\":[12000,12000],\"back\":true,\"refu"
                        + "sed\":\"RangeError\"}",
                """
                        import zlib from "zlib";
                        import { pipeline } from "stream/promises";
                        import { Readable, Writable } from "stream";
                        const input = "level ".repeat(2000);
                        const runs = {};
                        for (const level of [0, 9]) {
                            const gzip = zlib.createGzip({ level });
                            const parts = [];
                            await pipeline(Readable.from([input.slice(0, 5000), input.slice(5000)]), gzip,
                                new Writable({ write(chunk, encoding, callback) { parts.push(chunk); callback(); } }));
                            const packed = Buffer.concat(parts);
                            runs[level] = { size: packed.length, written: gzip.bytesWritten, back: zlib.gunzipSync(packed).toString() === input };
                        }
                        let refused;
                        try { zlib.createGzip({ level: 10 }); } catch (e) { refused = e.name; }
                        return JSON.stringify({ stored: runs[0].size > input.length, packed: runs[9].size < 200,
                            written: [runs[0].written, runs[9].written], back: runs[0].back && runs[9].back, refused });
                        """);
    }

    @Test
    public void test_zlib_constructors_and_factories_carry_their_node_names() {
        assertRun(
                "[[\"Gzip\",\"createGzip\"],[\"Gunzip\",\"createGunzip\"],[\"Deflate\",\"createDef"
                        + "late\"],[\"Inflate\",\"createInflate\"],[\"DeflateRaw\",\"createDeflateRaw\"],["
                        + "\"InflateRaw\",\"createInflateRaw\"],[\"Unzip\",\"createUnzip\"]]",
                """
                        import zlib from "zlib";
                        const kinds = ["Gzip", "Gunzip", "Deflate", "Inflate", "DeflateRaw", "InflateRaw", "Unzip"];
                        return JSON.stringify(kinds.map((kind) => [zlib[kind].name, zlib["create" + kind].name]));
                        """);
    }
}
