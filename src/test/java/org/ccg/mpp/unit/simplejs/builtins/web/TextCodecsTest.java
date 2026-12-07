package org.ccg.mpp.unit.simplejs.builtins.web;

import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.error;
import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class TextCodecsTest {

    @Test
    public void test_text_encoder_writes_utf8_and_replaces_lone_surrogates() {
        assertEquals("utf-8|226,130,172|239,191,189|240,159,152,128|0|Uint8Array",
                text("""
                        const encoder = new TextEncoder();
                        return [encoder.encoding, encoder.encode("€").join(), encoder.encode("\\uD800").join(),
                            encoder.encode("😀").join(), encoder.encode().length, encoder.encode("x").constructor.name].join("|");
                        """));
    }

    @Test
    public void test_encode_into_stops_before_a_character_that_does_not_fit() {
        assertEquals("2,3|104,195,169|5,7", text("""
                const target = new Uint8Array(3);
                const first = new TextEncoder().encodeInto("héllo", target);
                const big = new TextEncoder().encodeInto("h😀ll", new Uint8Array(10));
                return [first.read + "," + first.written, target.join(), big.read + "," + big.written].join("|");
                """));
    }

    @Test
    public void test_text_decoder_handles_boms_errors_and_labels() {
        assertEquals("€|\\uFEFFx|x|\\uFFFD|windows-1252|€ÿ|é|utf-16le",
                text("""
                        const show = (s) => s.replace("\\uFEFF", "\\\\uFEFF").replace("\\uFFFD", "\\\\uFFFD");
                        return [new TextDecoder().decode(new Uint8Array([0xE2, 0x82, 0xAC])),
                            show(new TextDecoder("utf-8", { ignoreBOM: true }).decode(new Uint8Array([0xEF, 0xBB, 0xBF, 0x78]))),
                            new TextDecoder().decode(new Uint8Array([0xEF, 0xBB, 0xBF, 0x78]).buffer),
                            show(new TextDecoder().decode(new Uint8Array([0xFF]))),
                            new TextDecoder("latin1").encoding,
                            new TextDecoder("latin1").decode(new Uint8Array([0x80, 0xFF])),
                            new TextDecoder("utf-16le").decode(new DataView(new Uint8Array([0xE9, 0x00]).buffer)),
                            new TextDecoder("UTF-16").encoding].join("|");
                        """));
    }

    @Test
    public void test_streaming_decode_keeps_a_split_character_for_the_next_chunk() {
        assertEquals("[]|[€]|[a\\uFFFD]",
                text("""
                        const decoder = new TextDecoder();
                        const first = decoder.decode(new Uint8Array([0xE2, 0x82]), { stream: true });
                        const second = decoder.decode(new Uint8Array([0xAC]));
                        const truncated = new TextDecoder().decode(new Uint8Array([0x61, 0xE2, 0x82]));
                        return ["[" + first + "]", "[" + second + "]", "[" + truncated.replace("\\uFFFD", "\\\\uFFFD") + "]"].join("|");
                        """));
    }

    @Test
    public void test_fatal_decoders_throw_type_errors_and_unknown_labels_range_errors() {
        assertEquals("TypeError: The encoded data was not valid for encoding utf-8",
                error("new TextDecoder('utf-8', { fatal: true }).decode(new Uint8Array([0xC3]))"));
        assertEquals("RangeError: The encoding label provided ('klingon') is invalid.",
                error("new TextDecoder('klingon')"));
        assertEquals("TypeError: Constructor TextEncoder requires 'new'", error("TextEncoder()"));
        assertEquals("TypeError: TextDecoder.decode expects an ArrayBuffer, a TypedArray or a DataView",
                error("new TextDecoder().decode('text')"));
        assertEquals("TypeError: TextEncoder.encodeInto expects a Uint8Array destination",
                error("new TextEncoder().encodeInto('x', new Uint16Array(2))"));
    }

    @Test
    public void test_atob_and_btoa_follow_forgiving_base64() {
        assertEquals("aGVsbG8=|hello|hello|/wA=|255,0", text("""
                const binary = atob(btoa(String.fromCharCode(255, 0)));
                return [btoa("hello"), atob("aGVsbG8"), atob(" aGVs\\nbG8= "), btoa(String.fromCharCode(255, 0)),
                    binary.charCodeAt(0) + "," + binary.charCodeAt(1)].join("|");
                """));
        assertEquals("InvalidCharacterError|btoa: the string contains characters outside of the Latin1 range",
                text("try { btoa('€'); } catch (e) { return e.name + '|' + e.message; }"));
        assertEquals("InvalidCharacterError", text("try { atob('a'); } catch (e) { return e.name; }"));
        assertEquals("InvalidCharacterError", text("try { atob('ab*c'); } catch (e) { return e.name; }"));
    }
}
