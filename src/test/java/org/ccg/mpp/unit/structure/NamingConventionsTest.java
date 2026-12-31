package org.ccg.mpp.unit.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.ValueType;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.junit.jupiter.api.Test;

public class NamingConventionsTest {
    private static final Path MAIN = Path.of("src/main/java");
    private static final Path GOLDEN = Path.of("src/test/resources/ejson/wire-golden.txt");
    private static final Path FIXTURES = Path.of("clients/protocol/fixtures");
    private static final Pattern JSON_KEY = Pattern.compile("\"([A-Za-z]+)\":");
    private static final Pattern PRIMITIVE_KEY = Pattern.compile("addProperty\\(\"([A-Za-z]+)\"");
    private static final Pattern STORED_ERROR = Pattern.compile("\"([A-Z][a-z]+(?:[A-Z][a-z]+)+): \"");
    private static final Pattern FALLBACK_ERROR = Pattern
            .compile("respondOrError\\(\\s*[\\w.]+,\\s*ErrorCode\\.(\\w+)");
    private static final Set<String> SCRIPT_FAILED_USERS = Set.of("org/ccg/mpp/ops/BeforeTriggerContext.java",
            "org/ccg/mpp/ops/ErrorCode.java", "org/ccg/mpp/ops/ScriptOperationHelper.java");
    private static final Set<String> NOT_MEASURES = Set.of("expectedSize");
    private static final Set<String> DOCUMENT_FIELDS_IN_FIXTURES = Set.of("size");
    private static final Set<String> RATES = Set.of("serviceMaxInstructionsPerSecondPerProject");
    private static final Set<String> RATIOS = Set.of("virtualNodesPerNode");
    private static final Set<String> OPERATION_ERRORS = Set.of("ERROR_AUTHENTICATING", "ERROR_LISTENING",
            "ERROR_AGGREGATING", "ERROR_REINDEXING");

    private static List<String> offenders(Stream<String> names, Predicate<String> breaksTheRule) {
        return names.filter(breaksTheRule).sorted().toList();
    }

    private static Stream<ConfigKey> keysOf(ValueType type) {
        return ConfigKey.all().stream().filter(key -> key.type() == type);
    }

    private static String upperSnakeCase(String camelCase) {
        return camelCase.replaceAll("([A-Z])", "_$1").toUpperCase(Locale.ROOT);
    }

    static boolean hasBareUnit(String name) {
        return !NOT_MEASURES.contains(name) && ("size".equals(name) || name.endsWith("Size"))
                || name.matches(".*(Millis|Seconds|Secs|Duration|Timestamp|Kb|Mb)");
    }

    static boolean isBareCount(String name) {
        return name.matches(".+(Entries|Members|Calls|Documents|Collections|Indexes|Pages|Users|Projects)");
    }

    private static Set<String> keysIn(String text, Pattern pattern) {
        return pattern.matcher(text).results().map(match -> match.group(1))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static List<Path> filesUnder(Path root, String suffix) throws IOException {
        try (var paths = Files.walk(root)) {
            return paths.filter(path -> path.toString().endsWith(suffix)).toList();
        }
    }

    @Test
    public void test_a_size_key_ends_in_bytes_and_only_a_size_key_does() {
        assertEquals(List.of(), offenders(keysOf(ValueType.SIZE).map(ConfigKey::key),
                key -> !key.endsWith("Bytes") && !key.endsWith("BytesPerProject")));
        assertEquals(List.of(), offenders(
                ConfigKey.all().stream().filter(key -> key.type() != ValueType.SIZE).map(ConfigKey::key),
                key -> key.contains("Bytes")
                        || key.endsWith("Size") && !key.equals("clusterExpectedSize") && !key.endsWith("BatchSize")));
    }

    @Test
    public void test_a_duration_key_ends_in_ms() {
        assertEquals(List.of(), offenders(ConfigKey.all().stream().map(ConfigKey::key), key -> key.matches(
                ".*(Timeout|Interval|Retention|Backoff|Lifetime|Delay|Wait|Age|Pause|Eviction|Millis|Seconds|Minutes)")));
    }

    @Test
    public void test_a_count_limit_per_scope_starts_with_max() {
        assertEquals(List.of(),
                offenders(Stream.concat(keysOf(ValueType.INT), keysOf(ValueType.LONG)).map(ConfigKey::key),
                        key -> key.matches(".*Per(?!cent|mits)[A-Z].*") && !key.startsWith("max")
                                && !RATES.contains(key) && !RATIOS.contains(key)));
    }

    @Test
    public void test_a_config_key_is_not_abbreviated() {
        assertEquals(List.of(), offenders(ConfigKey.all().stream().map(ConfigKey::key),
                key -> key.matches(".*(Ops|Conns?|Msgs?|Cfg|Num|Cnt|Tx)([A-Z].*)?")));
        assertEquals(List.of(), offenders(ConfigKey.all().stream().map(ConfigKey::name),
                name -> !name.equals(upperSnakeCase(ConfigKey.valueOf(name).key()))));
    }

    @Test
    public void test_a_failed_operation_reads_error_verb_ing_with_the_matching_message() {
        final var failures = Arrays.stream(ErrorCode.values()).filter(code -> code.name().startsWith("ERROR_"))
                .toList();
        assertFalse(failures.isEmpty());
        assertEquals(List.of(),
                offenders(failures.stream().map(ErrorCode::name), name -> !name.matches("ERROR_[A-Z]+ING(_[A-Z_]+)?")));
        assertEquals(List.of(),
                offenders(
                        failures.stream().filter(code -> !OPERATION_ERRORS.contains(code.name()))
                                .filter(code -> !code.getDefaultMessage().toLowerCase(Locale.ROOT)
                                        .startsWith(code.name().substring(0, code.name().indexOf("ING") + 3)
                                                .replace('_', ' ').toLowerCase(Locale.ROOT)))
                                .map(ErrorCode::name),
                        _ -> true));
    }

    @Test
    public void test_an_operation_that_breaks_never_answers_that_a_script_failed() throws Exception {
        final var fallbacks = new TreeSet<String>();
        final var users = new TreeSet<String>();
        for (final var source : filesUnder(MAIN, ".java")) {
            final var text = Files.readString(source);
            fallbacks.addAll(keysIn(text, FALLBACK_ERROR));
            if (text.contains("SCRIPT_FAILED")) {
                users.add(MAIN.relativize(source).toString().replace('\\', '/'));
            }
        }
        assertTrue(fallbacks.contains("ERROR_LISTING_SCRIPT_RUNS"));
        assertEquals(List.of(), offenders(fallbacks.stream(), name -> !name.startsWith("ERROR_")));
        assertEquals(SCRIPT_FAILED_USERS, users);
    }

    @Test
    public void test_an_error_name_puts_its_qualifier_where_its_siblings_do() {
        assertEquals(List.of(),
                offenders(Arrays.stream(ErrorCode.values()).map(ErrorCode::name),
                        name -> name.endsWith("_INVALID") || name.endsWith("_TOO_MANY")
                                || name.endsWith("_EXISTS") && !name.endsWith("_ALREADY_EXISTS")
                                        && !name.endsWith("_NO_LONGER_EXISTS")
                                || name.endsWith("_QUOTA_EXCEEDED") && !name.startsWith("PROJECT_")
                                || name.endsWith("_EXHAUSTED") && !name.endsWith("_BUDGET_EXHAUSTED")
                                || name.endsWith("_BUDGET_EXCEEDED") && !name.endsWith("_STEP_BUDGET_EXCEEDED")));
        assertEquals(List.of(), offenders(
                Arrays.stream(ErrorCode.values())
                        .filter(code -> code.getDefaultMessage() != null
                                && code.getDefaultMessage().contains("has the maximum number of"))
                        .map(ErrorCode::name),
                name -> !name.startsWith("TOO_MANY_")));
    }

    @Test
    public void test_every_script_error_name_ends_in_error() throws Exception {
        final var names = new ArrayList<String>();
        for (final var field : ScriptErrorNames.class.getFields()) {
            if (!field.getName().endsWith("_MESSAGE")) {
                names.add((String) field.get(null));
            }
        }
        assertFalse(names.isEmpty());
        for (final var source : filesUnder(MAIN.resolve("org/ccg/mpp/ops"), ".java")) {
            names.addAll(keysIn(Files.readString(source), STORED_ERROR));
        }
        assertEquals(List.of(), offenders(names.stream(), name -> !name.endsWith("Error")));
    }

    @Test
    public void test_a_number_on_the_wire_names_its_unit_or_that_it_is_a_count() throws Exception {
        final var written = new TreeSet<String>();
        for (final var folder : List.of("ops", "cluster", "data", "listen", "metrics")) {
            for (final var source : filesUnder(MAIN.resolve("org/ccg/mpp").resolve(folder), ".java")) {
                written.addAll(keysIn(Files.readString(source), PRIMITIVE_KEY));
            }
        }
        assertTrue(written.contains("sizeBytes"));
        assertEquals(List.of(), offenders(written.stream(), name -> hasBareUnit(name) || isBareCount(name)));
    }

    @Test
    public void test_requests_replies_and_fixtures_name_their_units() throws Exception {
        final var golden = keysIn(Files.readString(GOLDEN), JSON_KEY);
        assertTrue(golden.contains("pipeline"));
        assertEquals(List.of(), offenders(golden.stream(), name -> hasBareUnit(name) && !name.equals("size")));
        final var fixtures = new TreeSet<String>();
        for (final var file : filesUnder(FIXTURES, ".json")) {
            fixtures.addAll(keysIn(Files.readString(file), JSON_KEY));
        }
        assertEquals(List.of(),
                offenders(fixtures.stream(), name -> hasBareUnit(name) && !DOCUMENT_FIELDS_IN_FIXTURES.contains(name)));
    }

    @Test
    public void test_the_rules_catch_what_they_are_for() {
        assertTrue(hasBareUnit("size"));
        assertTrue(hasBareUnit("durationSeconds"));
        assertFalse(hasBareUnit("sizeBytes"));
        assertFalse(hasBareUnit("expectedSize"));
        assertTrue(isBareCount("procedureEntries"));
        assertFalse(isBareCount("procedureEntryCount"));
        assertEquals(Set.of("DefinerRefused"), keysIn("mark(\"DefinerRefused: \" + refusal)", STORED_ERROR));
    }
}
