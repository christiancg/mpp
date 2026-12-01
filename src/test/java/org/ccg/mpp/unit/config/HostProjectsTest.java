package org.ccg.mpp.unit.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import org.ccg.mpp.config.HostProjects;
import org.ccg.mpp.config.Rule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

public class HostProjectsTest {
    @Test
    public void test_parses_pairs_and_folds_hosts() {
        assertEquals(Map.of("shop.example.com", "shop", "admin.example.com", "back_office"),
                HostProjects.parse(" Shop.Example.com = shop , admin.example.com=back_office"));
        assertEquals(Map.of(), HostProjects.parse(""));
        assertEquals(Map.of(), HostProjects.parse(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"shop.example.com", "=shop", "shop.example.com=sh", "bad host=shop",
            "a.com=shop,a.com=other", "a.com=shop,", "a.com=s p"})
    public void test_refuses_malformed_mappings(String value) {
        assertThrows(IllegalArgumentException.class, () -> HostProjects.parse(value));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"shop.example.com:8990|shop.example.com", "SHOP.example.com.|shop.example.com",
            "[::1]:8990|[::1]", "localhost|localhost"})
    public void test_host_of_a_header(String header, String expected) {
        assertEquals(expected, HostProjects.hostOf(header));
    }

    @Test
    public void test_the_rule_reports_the_parse_failure() {
        assertNull(Rule.hostProjects().check().apply("a.example.com=shop"));
        assertEquals("maps the host a.com twice", Rule.hostProjects().check().apply("a.com=shop,a.com=other"));
    }
}
