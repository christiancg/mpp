package org.ccg.mpp.unit.simplejs.builtins.web;

import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.error;
import static org.ccg.mpp.unit.simplejs.builtins.web.WebScripts.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class BlobFormDataTest {

    @Test
    public void test_blobs_join_their_parts_and_read_back() {
        assertEquals("3|text/plain|abc|bc|c|3|98,99||ab",
                text("""
                        const blob = new Blob(["a", new Uint8Array([98]), new Blob(["c"])], { type: "Text/Plain" });
                        return [blob.size, blob.type, await blob.text(), await blob.slice(1).text(), await blob.slice(-1).text(),
                            (await blob.arrayBuffer()).byteLength, (await blob.slice(1, 3).bytes()).join(),
                            new Blob(["x"], { type: "té" }).type, await blob.slice(0, 2, "x/y").text()].join("|");
                        """));
        assertEquals("0|", text("const b = new Blob(); return [b.size, b.type].join('|');"));
        assertEquals("TypeError: Blob parts must be an iterable of strings, buffers or blobs",
                error("new Blob('abc')"));
    }

    @Test
    public void test_files_are_blobs_with_a_name() {
        assertEquals("a.txt|5|1|true|text/plain|[object File]|true", text("""
                const file = new File(["x"], "a.txt", { type: "text/plain", lastModified: 5 });
                return [file.name, file.lastModified, file.size, file instanceof Blob, file.type,
                    Object.prototype.toString.call(file), typeof new File([], "n").lastModified === "number"].join("|");
                """));
        assertEquals("TypeError: File expects the file bits and a file name", error("new File(['x'])"));
    }

    @Test
    public void test_form_data_keeps_entries_in_order() {
        assertEquals("1|1,3|true|false|x=2,y=v|blob|photo.png|true|named.txt", text("""
                const form = new FormData();
                form.append("x", "1");
                form.append("y", "v");
                form.append("x", "3");
                const first = form.get("x");
                const all = form.getAll("x").join();
                const has = form.has("y");
                form.set("x", "2");
                form.delete("missing");
                const hasMissing = form.has("missing");
                const listed = [...form].map(([k, v]) => k + "=" + v).join();
                form.append("blob", new Blob(["data"]));
                form.append("named", new Blob(["data"]), "photo.png");
                form.append("file", new File(["t"], "named.txt"));
                return [first, all, has, hasMissing, listed, form.get("blob").name, form.get("named").name,
                    form.get("named") instanceof File, form.get("file").name].join("|");
                """));
        assertEquals("TypeError: FormData: there is no HTML form to read here", error("new FormData({})"));
        assertEquals("TypeError: Failed to execute 'append' on 'FormData': 2 arguments required, but only 1 present.",
                error("new FormData().append('only')"));
    }
}
