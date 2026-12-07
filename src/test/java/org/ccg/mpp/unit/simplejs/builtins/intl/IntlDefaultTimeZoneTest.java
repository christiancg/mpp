package org.ccg.mpp.unit.simplejs.builtins.intl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.ZoneId;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class IntlDefaultTimeZoneTest {
    private record ZonedBindings(ZoneId timeZone) implements HostBindings {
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
            return null;
        }

        @Override
        public ResourceLimits limits() {
            return ResourceLimits.unlimited();
        }
    }

    private static String resolvedTimeZone(String hostZone, String options) {
        final var result = new SimpleJs().run(
                "return new Intl.DateTimeFormat('en', " + options + ").resolvedOptions().timeZone;",
                new ZonedBindings(ZoneId.of(hostZone)));
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    @ParameterizedTest
    @CsvSource({"Etc/UTC, UTC", "UTC, UTC", "GMT, UTC", "Etc/GMT, UTC", "Etc/UCT, UTC", "Z, UTC",
            "Europe/Berlin, Europe/Berlin"})
    public void test_a_utc_host_zone_resolves_to_the_canonical_utc(String hostZone, String expected) {
        assertEquals(expected, resolvedTimeZone(hostZone, "{}"));
    }

    @ParameterizedTest
    @CsvSource({"Etc/UTC", "Etc/GMT", "UTC"})
    public void test_an_explicit_utc_alias_keeps_its_name(String requested) {
        assertEquals(requested, resolvedTimeZone("Etc/UTC", "{ timeZone: '" + requested + "' }"));
    }
}
