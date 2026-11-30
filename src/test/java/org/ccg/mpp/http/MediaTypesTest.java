package org.ccg.mpp.http;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class MediaTypesTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"index.html|text/html; charset=utf-8", "APP.JS|text/javascript; charset=utf-8",
            "module.mjs|text/javascript; charset=utf-8", "style.css|text/css; charset=utf-8",
            "data.json|application/json", "logo.svg|image/svg+xml", "photo.JPEG|image/jpeg", "font.woff2|font/woff2",
            "app.wasm|application/wasm", "site.webmanifest|application/manifest+json", "notes|application/octet-stream",
            "archive.tar.zst|application/octet-stream", "trailing.|application/octet-stream",
            ".hidden|application/octet-stream"})
    public void test_content_type_by_extension(String name, String expected) {
        assertEquals(expected, MediaTypes.contentTypeOf(name));
    }
}
