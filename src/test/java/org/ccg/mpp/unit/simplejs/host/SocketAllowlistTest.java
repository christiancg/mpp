package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.ccg.mpp.simplejs.host.SocketAllowlist;
import org.junit.jupiter.api.Test;

public class SocketAllowlistTest {
    @Test
    public void test_matches_host_and_port() {
        final var allowlist = List.of("db.example.com:5432", "*.cache.example.com:6379", "mail.example.com:*");
        assertTrue(SocketAllowlist.allows(allowlist, "DB.example.com", 5432));
        assertFalse(SocketAllowlist.allows(allowlist, "db.example.com", 5433));
        assertTrue(SocketAllowlist.allows(allowlist, "a.cache.example.com", 6379));
        assertFalse(SocketAllowlist.allows(allowlist, "cache.example.com", 6379));
        assertTrue(SocketAllowlist.allows(allowlist, "mail.example.com", 25));
        assertFalse(SocketAllowlist.allows(allowlist, "other.example.com", 25));
    }

    @Test
    public void test_the_bare_wildcard_allows_every_host_and_port() {
        assertTrue(SocketAllowlist.allows(List.of("*"), "anything.example", 1));
        assertTrue(SocketAllowlist.allows(List.of("*:25"), "anything.example", 25));
        assertFalse(SocketAllowlist.allows(List.of("*:25"), "anything.example", 26));
    }

    @Test
    public void test_malformed_empty_and_null_inputs_allow_nothing() {
        assertFalse(SocketAllowlist.allows(List.of(), "db", 1));
        assertFalse(SocketAllowlist.allows(null, "db", 1));
        assertFalse(SocketAllowlist.allows(List.of("db"), "db", 1));
        assertFalse(SocketAllowlist.allows(List.of("*"), null, 1));
        assertFalse(SocketAllowlist.allows(List.of("*"), " ", 1));
    }

    @Test
    public void test_only_an_exact_host_lists_exactly() {
        assertTrue(SocketAllowlist.listsExactly(List.of("127.0.0.1:5432"), "127.0.0.1", 5432));
        assertTrue(SocketAllowlist.listsExactly(List.of("127.0.0.1:*"), "127.0.0.1", 9));
        assertFalse(SocketAllowlist.listsExactly(List.of("127.0.0.1:5432"), "127.0.0.1", 5433));
        assertFalse(SocketAllowlist.listsExactly(List.of("*"), "127.0.0.1", 5432));
        assertFalse(SocketAllowlist.listsExactly(List.of("*.example.com:1"), "a.example.com", 1));
    }

    @Test
    public void test_an_ipv6_literal_matches_its_unbracketed_host() {
        assertTrue(SocketAllowlist.allows(List.of("[::1]:5432"), "::1", 5432));
        assertTrue(SocketAllowlist.listsExactly(List.of("[::1]:5432"), "::1", 5432));
    }

    @Test
    public void test_allows_every_host_spots_any_wildcard_host_entry() {
        assertTrue(SocketAllowlist.allowsEveryHost(List.of("db:1", "*")));
        assertTrue(SocketAllowlist.allowsEveryHost(List.of("*:5432")));
        assertFalse(SocketAllowlist.allowsEveryHost(List.of("*.example.com:1", "db:*", "broken")));
    }
}
