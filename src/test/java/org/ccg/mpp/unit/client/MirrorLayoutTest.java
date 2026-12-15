package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.MirrorItem;
import org.ccg.mpp.client.MirrorLayout;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

public class MirrorLayoutTest {
    private static final Path CONTRACT = Path.of("clients/protocol/mirror-layout.json");
    private static final EJson eJson = IocContainer.get(EJson.class);

    @TempDir
    Path mirror;

    static Stream<Arguments> cases() throws IOException {
        final var contract = eJson.fromJson(Files.readString(CONTRACT, StandardCharsets.UTF_8), JsonObject.class);
        final var cases = new ArrayList<Arguments>();
        for (final var entry : contract.get("cases").asJsonArray()) {
            final var object = entry.asJsonObject();
            cases.add(Arguments.of(Connection.stringOf(object, "path"), object));
        }
        return cases.stream();
    }

    private static MirrorItem.Kind kindOf(String wire) {
        for (final var kind : MirrorItem.Kind.values()) {
            if (kind.name().replace("_", "").equalsIgnoreCase(wire)) {
                return kind;
            }
        }
        throw new AssertionError("unknown kind " + wire);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    public void test_the_java_reader_classifies_every_contract_path_like_the_extension(String path,
            JsonObject expected) {
        final var item = MirrorLayout.itemOf(path);
        final var kind = Connection.stringOf(expected, "kind");
        if (kind == null) {
            assertNull(item, path);
            return;
        }
        assertEquals(new MirrorItem(kindOf(kind), Connection.stringOf(expected, "name"),
                Connection.stringOf(expected, "collection"), path.replace('\\', '/')), item);
    }

    @Test
    public void test_the_contract_covers_every_kind() throws IOException {
        final var kinds = new HashSet<String>();
        cases().forEach(arguments -> kinds.add(Connection.stringOf((JsonObject) arguments.get()[1], "kind")));
        for (final var kind : MirrorItem.Kind.values()) {
            assertTrue(kinds.contains(camelCase(kind)), kind.name());
        }
        assertTrue(kinds.contains(null));
    }

    private static String camelCase(MirrorItem.Kind kind) {
        final var words = kind.name().toLowerCase(Locale.ROOT).split("_");
        final var camel = new StringBuilder(words[0]);
        for (var i = 1; i < words.length; i++) {
            camel.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
        }
        return camel.toString();
    }

    private void write(String relative, String content) throws IOException {
        final var file = mirror.resolve(relative);
        Files.createDirectories(Objects.requireNonNull(file.getParent()));
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    @Test
    public void test_scan_keeps_the_layout_items_sorted_and_skips_everything_else() throws IOException {
        write("procedures/pricing.js", "export default 1;");
        write("procedures/notes.txt", "x");
        write("shared/pg.js", "export const a = 1;");
        write("resources/pgPool.json", "{}");
        write("resources/pgPool.js", "export async function query() {}");
        write("resources/pgPool.ts", "");
        write("collections/orders/schema.json", "{}");
        write("collections/orders/indexes.json", "[]");
        write("collections/orders/triggers/audit.json", "{}");
        write("data/orders/o-1.json", "{}");
        write("files/site/index.html", "<h1>");
        write("tests/pricing.test.js", "");
        write(".mpp/state.json", "{}");
        write("jsconfig.json", "{}");

        final var paths = MirrorLayout.scan(mirror).stream().map(MirrorItem::relativePath).toList();

        assertEquals(
                List.of("collections/orders/indexes.json", "collections/orders/schema.json",
                        "collections/orders/triggers/audit.json", "data/orders/o-1.json", "files/site/index.html",
                        "procedures/pricing.js", "resources/pgPool.js", "resources/pgPool.json", "shared/pg.js"),
                paths);
    }

    @Test
    public void test_resource_paths_round_trip_through_the_layout() {
        for (final var kind : List.of(MirrorItem.Kind.RESOURCE, MirrorItem.Kind.SERVICE_SOURCE)) {
            final var path = MirrorLayout.resourcePathOf(kind, "pgPool");
            assertEquals(new MirrorItem(kind, "pgPool", null, path), MirrorLayout.itemOf(path));
        }
    }

    @Test
    public void test_scan_of_a_folder_without_layout_folders_is_empty() throws IOException {
        write("tests/a.test.js", "");
        assertTrue(MirrorLayout.scan(mirror).isEmpty());
    }
}
