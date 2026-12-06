package org.ccg.mpp.unit.simplejs.builtins.web;

import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.error;
import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class RequestResponseTest {

    @Test
    public void test_a_response_carries_status_headers_and_a_typed_body() {
        assertEquals("201|true|Created|text/plain;charset=UTF-8|hi ☕|default", text("""
                const r = new Response("hi ☕", { status: 201, statusText: "Created" });
                return [r.status, r.ok, r.statusText, r.headers.get("content-type"), await r.text(), r.type].join("|");
                """));
        assertEquals("application/json|{\"a\":[1,2]}|302|https://h/next|0|error",
                text("""
                        const json = Response.json({ a: [1, 2] });
                        const moved = Response.redirect("https://h/next");
                        const failed = Response.error();
                        return [json.headers.get("content-type"), await json.text(), moved.status, moved.headers.get("location"),
                            failed.status, failed.type].join("|");
                        """));
    }

    @Test
    public void test_bodies_read_once_and_clone_reads_again() {
        assertEquals("true|false|true|TypeError|1", text("""
                const r = new Response('{"n":1}', { headers: { "content-type": "application/json" } });
                const copy = r.clone();
                const before = r.bodyUsed;
                await r.json();
                const failure = await r.text().then(() => "ok", (e) => e.name);
                return [!before, copy.bodyUsed, r.bodyUsed, failure, (await copy.json()).n].join("|");
                """));
        assertEquals("|false", text("const r = new Response(); return [await r.text(), r.bodyUsed].join('|');"));
    }

    @Test
    public void test_form_data_parses_url_encoded_and_multipart_bodies() {
        assertEquals("a b|é|line1\r\nline2|pic.png|image/png|0,255|true", text("""
                const encoded = await new Response("x=a+b&y=%C3%A9",
                    { headers: { "content-type": "application/x-www-form-urlencoded" } }).formData();
                const form = new FormData();
                form.append("title", "line1\\nline2");
                form.append("upload", new Blob([new Uint8Array([0, 255])], { type: "image/png" }), "pic.png");
                const parsed = await new Response(form).formData();
                const file = parsed.get("upload");
                return [encoded.get("x"), encoded.get("y"), parsed.get("title"), file.name, file.type,
                    (await file.bytes()).join(), file instanceof File].join("|");
                """));
        assertEquals("TypeError: Could not parse content as FormData.",
                text("return new Response('x').formData().then(() => 'parsed', (e) => e.name + ': ' + e.message);"));
    }

    @Test
    public void test_response_arguments_are_validated() {
        assertEquals("RangeError: init.status must be an integer in the range of 200 to 599",
                error("new Response('x', { status: 99 })"));
        assertEquals("TypeError: Response with null body status cannot have body",
                error("new Response('x', { status: 204 })"));
        assertEquals("RangeError: Invalid status code 200: expected 301, 302, 303, 307 or 308",
                error("Response.redirect('https://h/', 200)"));
        assertEquals("TypeError: Value is not JSON serializable", error("Response.json(undefined)"));
        assertEquals("TypeError: These headers are immutable", error("Response.error().headers.set('a', 'b')"));
    }

    @Test
    public void test_requests_normalize_their_url_and_method() {
        assertEquals("https://h/a?q=1|PATCH|purge|x|true|POST|body|false", text("""
                const r = new Request("HTTPS://H/./a?q=1", { method: "patch", headers: { "X-A": "x" } });
                const custom = new Request("https://h/", { method: "purge" });
                const posted = new Request("https://h/", { method: "post", body: "body" });
                const copy = posted.clone();
                return [r.url, r.method, custom.method, r.headers.get("x-a"), r.signal instanceof AbortSignal,
                    copy.method, await copy.text(), posted.bodyUsed].join("|");
                """));
        assertEquals("TypeError: Request with GET/HEAD method cannot have body.",
                error("new Request('https://h/', { body: 'x' })"));
        assertEquals("TypeError: 'TRACE' HTTP method is unsupported.",
                error("new Request('https://h/', { method: 'TRACE' })"));
        assertEquals("TypeError: Failed to parse URL from /relative", error("new Request('/relative')"));
        assertEquals("TypeError: Request: redirect must be follow, error or manual",
                error("new Request('https://h/', { redirect: 'sometimes' })"));
    }
}
