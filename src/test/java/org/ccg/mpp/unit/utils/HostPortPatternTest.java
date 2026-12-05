package org.ccg.mpp.unit.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.utils.HostPortPattern;
import org.junit.jupiter.api.Test;

public class HostPortPatternTest {
    @Test
    public void test_parses_every_entry_shape() {
        assertEquals(new HostPortPattern("*", HostPortPattern.ANY_PORT), HostPortPattern.parse(" * "));
        assertEquals(new HostPortPattern("db.example.com", 5432), HostPortPattern.parse("DB.example.com:5432"));
        assertEquals(new HostPortPattern("db.example.com", HostPortPattern.ANY_PORT),
                HostPortPattern.parse("db.example.com:*"));
        assertEquals(new HostPortPattern("*.example.com", 6379), HostPortPattern.parse("*.example.com:6379"));
        assertEquals(new HostPortPattern("*", 25), HostPortPattern.parse("*:25"));
        assertEquals(new HostPortPattern("::1", 5432), HostPortPattern.parse("[::1]:5432"));
        assertEquals(new HostPortPattern("10.0.0.5", 1), HostPortPattern.parse("10.0.0.5:1"));
        assertEquals(new HostPortPattern("10.0.0.5", 65_535), HostPortPattern.parse("10.0.0.5:65535"));
    }

    @Test
    public void test_refuses_malformed_entries() {
        for (final var entry : new String[]{null, "", "db.example.com", "db.example.com:", ":5432", "db.example.com:0",
                "db.example.com:65536", "db.example.com:abc", "db.example.com:-1", "db.example.com:123456", "[::1]",
                "::1:5432", "[nope]:5432", "db example.com:1", "a.*.com:1", "**:1", "http://db:1", "db/x:1"}) {
            assertNull(HostPortPattern.parse(entry), entry);
        }
    }

    @Test
    public void test_port_matches_exactly_or_by_wildcard() {
        assertTrue(HostPortPattern.parse("db:5432").matchesPort(5432));
        assertFalse(HostPortPattern.parse("db:5432").matchesPort(5433));
        assertTrue(HostPortPattern.parse("db:*").matchesPort(1));
        assertTrue(HostPortPattern.parse("*").matchesPort(65_535));
    }

    @Test
    public void test_any_host_is_only_the_bare_wildcard_host() {
        assertTrue(HostPortPattern.parse("*").anyHost());
        assertTrue(HostPortPattern.parse("*:5432").anyHost());
        assertFalse(HostPortPattern.parse("*.example.com:5432").anyHost());
        assertFalse(HostPortPattern.parse("db:5432").anyHost());
    }
}
