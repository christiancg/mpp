package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeEdgeCasesTest {
    @Test
    public void test_typed_arrays_enumerate_their_indices_and_serialize_as_objects() {
        assertRun("[[\"0\",\"1\",\"2\"],[1,2,3],[[\"0\",-1],[\"1\",2]],\"{\\\"0\\\":1,\\\"1\\\":2,\\\"2\\\":3}\","
                + "\"{}\",\"{}\",\"{\\\"b\\\":{\\\"type\\\":\\\"Buffer\\\",\\\"data\\\":[97,98]}}\",[\"0\",\"1\"]]",
                """
                        const t = new Uint8Array([1, 2, 3]);
                        const entries = Object.entries(new Int16Array([-1, 2]));
                        return JSON.stringify([Object.keys(t), Object.values(t), entries, JSON.stringify(t), JSON.stringify(new ArrayBuffer(2)),
                            JSON.stringify(new DataView(new ArrayBuffer(2))), JSON.stringify({ b: Buffer.from("ab") }), Object.keys(new Float64Array(2))]);
                        """);
    }

    @Test
    public void test_odd_buffer_encodings_fall_back_to_utf8_and_errors_show_the_value() {
        assertRun(
                "[\"6162\",2,\"6162\",2,\"6162\",2,\"6162\",2,2,\"\",\"ERR_UNKNOWN_ENCODING: Unkno"
                        + "wn encoding: null\",\"ERR_UNKNOWN_ENCODING: Unknown encoding: 5\",\"ERR_UN"
                        + "KNOWN_ENCODING: Unknown encoding: nope\"]",
                """
                        const out = [];
                        for (const encoding of [null, 5, {}, ""]) {
                            out.push(Buffer.from("ab", encoding).toString("hex"), Buffer.byteLength("ab", encoding));
                        }
                        out.push(Buffer.byteLength("ab", "nope"), Buffer.from("abc").toString("nope", 5));
                        for (const encoding of [null, 5, "nope"]) {
                            try { Buffer.from("ab").toString(encoding); } catch (e) { out.push(e.code + ": " + e.message); }
                        }
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_querystring_unescape_buffer_returns_bytes_and_escape_converts_like_node() {
        assertRun(
                "[true,\"612062255a5a2b63e282ac\",\"a b\",\"0=1&1=2\",\"TypeError\",\"TypeError\"" + ",\"TypeError\"]",
                """
                        import querystring from "querystring";
                        const bytes = querystring.unescapeBuffer("a%20b%ZZ+c%e2%82%ac");
                        const spaced = querystring.unescapeBuffer("a+b", true);
                        const out = [Buffer.isBuffer(bytes), bytes.toString("hex"), spaced.toString(), querystring.stringify(new Uint8Array([1, 2]))];
                        for (const call of [() => querystring.unescapeBuffer(5), () => querystring.escape(Symbol("s")), () => querystring.unescape(Symbol("s"))]) {
                            try { call(); out.push("ok"); } catch (e) { out.push(e.name); }
                        }
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_util_format_with_nothing_is_empty_and_arguments_are_validated() {
        assertRun(
                "[\"\",\"\",\"x!\",\"function\",\"TypeError\",\"TypeError\",\"TypeError\",\"TypeError\""
                        + ",\"TypeError\"]",
                """
                        import util from "util";
                        const out = [util.format(), util.formatWithOptions({ colors: false }), util.format("%s!", "x"), typeof util.deprecate({}, "m")];
                        for (const call of [() => util.formatWithOptions(5, "x"), () => util.deprecate(5), () => util.stripVTControlCharacters(5),
                            () => util.styleText("bold", 5), () => util.toUSVString(Symbol())]) {
                            try { call(); out.push("ok"); } catch (e) { out.push(e.name); }
                        }
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_stream_helpers_validate_their_callback_and_options() {
        assertRun(
                "[\"TypeError:ERR_INVALID_ARG_TYPE\",\"TypeError:ERR_INVALID_ARG_TYPE\",\"Ra"
                        + "ngeError:ERR_OUT_OF_RANGE\",\"true\",\"TypeError:ERR_INVALID_ARG_TYPE\",\"Ty"
                        + "peError:ERR_INVALID_ARG_TYPE\",\"TypeError:ERR_INVALID_ARG_TYPE\",\"TypeEr"
                        + "ror:ERR_INVALID_ARG_TYPE\",\"TypeError:ERR_INVALID_ARG_TYPE\",\"TypeError:"
                        + "ERR_INVALID_ARG_TYPE\",\"2,4\"]",
                """
                        import { Readable } from "stream";
                        const source = () => Readable.from([1, 2]);
                        const out = [];
                        for (const call of [() => source().map(5), () => source().filter("x"), () => source().take(-1), () => source().drop(NaN).readable,
                            () => source().iterator([]), () => source().map((x) => x, 5)]) {
                            try { out.push(String(call())); } catch (e) { out.push(e.name + ":" + e.code); }
                        }
                        for (const call of [() => source().forEach(5), () => source().toArray([]), () => source().reduce(5), () => source().some(null)]) {
                            out.push(await call().then(() => "resolved", (e) => e.name + ":" + e.code));
                        }
                        out.push(await source().map((x) => x * 2).toArray().then((items) => items.join(",")));
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_push_rejects_invalid_chunks_pipe_errors_and_set_encoding_defaults() {
        assertRun("[false,[\"ERR_INVALID_ARG_TYPE\"],\"utf8\",[\"ERR_STREAM_CANNOT_PIPE\"],null" + ",null,4]",
                """
                        import { Readable, Writable, isReadable, isWritable } from "stream";
                        const readable = new Readable({ read() {} });
                        const errors = [];
                        readable.on("error", (e) => errors.push(e.code));
                        const pushed = readable.push(5);
                        const decoded = new Readable({ read() {} });
                        decoded.setEncoding();
                        const writable = new Writable({ write(chunk, encoding, callback) { callback(); } });
                        const pipeErrors = [];
                        writable.on("error", (e) => pipeErrors.push(e.code));
                        writable.pipe();
                        const views = new Readable({ read() {} });
                        views.push(new Uint16Array([1, 2]));
                        await new Promise((resolve) => setTimeout(resolve, 5));
                        return JSON.stringify([pushed, errors, decoded.readableEncoding, pipeErrors, isReadable({}), isWritable(5), views.readableLength]);
                        """);
    }

    @Test
    public void test_crypto_validates_arguments_and_output_encodings_are_lenient_like_node() {
        assertRun(
                "[true,true,true,\"TypeError:ERR_INVALID_ARG_TYPE\",\"TypeError:ERR_INVALI"
                        + "D_ARG_TYPE\",\"TypeError:ERR_INVALID_ARG_TYPE\",\"TypeError:ERR_INVALID_AR"
                        + "G_TYPE\",\"TypeError:ERR_INVALID_ARG_TYPE\",\"TypeError:ERR_INVALID_ARG_TY"
                        + "PE\",\"TypeError:ERR_INVALID_ARG_TYPE\",\"Error:ERR_OSSL_WRONG_FINAL_BLOCK"
                        + "_LENGTH\",\"TypeError:ERR_UNKNOWN_ENCODING\"]",
                """
                        import crypto from "crypto";
                        const out = [];
                        const hash = crypto.createHash("sha256").update("ab", 5).update("cd", "nope");
                        out.push(Buffer.isBuffer(hash.digest(5)), Buffer.isBuffer(crypto.createHash("sha1").digest("nope")));
                        const cipher = crypto.createCipheriv("aes-128-cbc", Buffer.alloc(16, 1), Buffer.alloc(16, 2));
                        cipher.update("x");
                        out.push(Buffer.isBuffer(cipher.final(NaN)));
                        for (const call of [() => crypto.createHash(5), () => crypto.createSign(5), () => crypto.randomUUID(5),
                            () => crypto.timingSafeEqual("a", "b"), () => crypto.randomInt(NaN), () => crypto.randomFill(new Uint8Array(2)),
                            () => crypto.createSecretKey(Buffer.alloc(16)).export(5),
                            () => crypto.createDecipheriv("aes-128-cbc", Buffer.alloc(16, 1), Buffer.alloc(16, 2)).final(),
                            () => crypto.createSecretKey("ab", "nope")]) {
                            try { call(); out.push("ok"); } catch (e) { out.push(e.name + ":" + e.code); }
                        }
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_set_max_listeners_checks_the_type_before_the_range() {
        assertRun(
                "[\"TypeError:ERR_INVALID_ARG_TYPE\",\"RangeError:ERR_OUT_OF_RANGE\",\"TypeE"
                        + "rror:ERR_INVALID_ARG_TYPE\",\"TypeError:ERR_INVALID_ARG_TYPE\"]",
                """
                        import EventEmitter from "events";
                        const out = [];
                        for (const call of [() => new EventEmitter().setMaxListeners("x"), () => new EventEmitter().setMaxListeners(-1),
                            () => EventEmitter.getEventListeners(5), () => EventEmitter.setMaxListeners("x")]) {
                            try { call(); out.push("ok"); } catch (e) { out.push(e.name + ":" + e.code); }
                        }
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_zlib_ignores_non_object_options_and_path_format_takes_any_object() {
        assertRun("[\"x\",\"y\",\"\",\"ERR_INVALID_ARG_TYPE\",\"ERR_INVALID_ARG_TYPE\"]",
                """
                        import zlib from "zlib";
                        import path from "path";
                        const out = [zlib.gunzipSync(zlib.gzipSync("x", 9)).toString(), zlib.inflateSync(zlib.deflateSync("y", "nope")).toString(),
                            path.format(new Uint8Array(0))];
                        for (const call of [() => path.format([]), () => path.format(5)]) {
                            try { call(); out.push("ok"); } catch (e) { out.push(e.code); }
                        }
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_globals_clone_errors_symbols_and_dom_exception_options() {
        assertRun(
                "[\"DataCloneError\",\"TypeError\",\"TypeError\",\"TypeError\",\"TypeError\",\"Typ"
                        + "eError\",\"a\",\"AbortError\",\"SyntaxError\"]",
                """
                        console.error(Symbol("s"));
                        clearTimeout(Symbol());
                        clearInterval("x");
                        const out = [];
                        for (const call of [() => structuredClone(() => 1), () => structuredClone(), () => structuredClone(1, 5), () => atob(), () => btoa(),
                            () => AbortSignal.timeout("x")]) {
                            try { call(); out.push("ok"); } catch (e) { out.push(e.name); }
                        }
                        out.push(structuredClone("a", () => 1), new DOMException("m", { name: "AbortError" }).name,
                            new DOMException("m", "SyntaxError").name);
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_web_methods_require_their_arguments_and_dictionaries_are_objects() {
        assertRun(
                "[\"TypeError\",\"TypeError\",\"TypeError\",\"TypeError\",\"TypeError\",\"TypeErro"
                        + "r\",\"TypeError\",\"TypeError\",\"TypeError\",\"TypeError\",\"1\",200]",
                """
                        const out = [];
                        for (const call of [() => new Headers().append("a"), () => new Headers().get(), () => new FormData().append("a"),
                            () => new URLSearchParams().set("a"), () => new EventTarget().addEventListener("x"),
                            () => new EventTarget().addEventListener("x", 5), () => URL.canParse(), () => new Response("a", 5),
                            () => new Headers(null), () => AbortSignal.any("")]) {
                            try { call(); out.push("ok"); } catch (e) { out.push(e.name); }
                        }
                        out.push(new Headers({ a: "1" }).get("a"), new Response("x", null).status);
                        return JSON.stringify(out);
                        """);
    }
}
