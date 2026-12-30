package org.ccg.mpp.unit.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.ConfigurationValidator;
import org.ccg.mpp.test.ConfigFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class NetConfigurationValidatorTest {
    private static List<String> netErrors(Map<String, String> config) {
        return ConfigurationValidator.validate(config).stream()
                .filter(error -> (error.startsWith("scriptNet") || error.startsWith("maxSocketsPer"))).toList();
    }

    private static List<String> netErrors(Path folder, String key, String value) {
        final var config = ConfigFixture.fullValid(folder);
        config.put(key, value);
        return netErrors(config);
    }

    @Test
    public void test_the_shipped_defaults() {
        assertEquals("true", ConfigKey.SCRIPT_NET_ENABLED.defaultValue());
        assertEquals("*", ConfigKey.SCRIPT_NET_ALLOWLIST.defaultValue());
        assertEquals("5000", ConfigKey.SCRIPT_NET_CONNECT_TIMEOUT_MS.defaultValue());
        assertEquals("5000", ConfigKey.SCRIPT_NET_READ_TIMEOUT_MS.defaultValue());
        assertEquals("8", ConfigKey.MAX_SOCKETS_PER_RUN.defaultValue());
        assertEquals("64Mb", ConfigKey.SCRIPT_NET_MAX_BYTES.defaultValue());
    }

    @Test
    public void test_well_formed_allowlists_are_valid(@TempDir Path folder) {
        for (final var allowlist : new String[]{"", "*", "db.example.com:5432, *.cache.example.com:*",
                "[::1]:5432,127.0.0.1:6379", "*:25"}) {
            assertEquals(List.of(), netErrors(folder, "scriptNetAllowlist", allowlist), allowlist);
        }
    }

    @Test
    public void test_an_entry_without_a_port_or_with_a_bad_one_is_refused(@TempDir Path folder) {
        for (final var allowlist : new String[]{"db.example.com", "db.example.com:0", "db.example.com:5432,db:x",
                "::1:5432"}) {
            final var errors = netErrors(folder, "scriptNetAllowlist", allowlist);
            assertEquals(1, errors.size(), allowlist);
            assertTrue(errors.getFirst().contains("host:port"), errors.getFirst());
        }
    }

    @Test
    public void test_the_numeric_keys_are_bounded(@TempDir Path folder) {
        assertEquals(1, netErrors(folder, "scriptNetConnectTimeoutMs", "0").size());
        assertEquals(1, netErrors(folder, "scriptNetReadTimeoutMs", "0").size());
        assertEquals(1, netErrors(folder, "maxSocketsPerRun", "0").size());
        assertEquals(1, netErrors(folder, "scriptNetMaxBytes", "0").size());
        assertEquals(1, netErrors(folder, "scriptNetEnabled", "maybe").size());
    }
}
