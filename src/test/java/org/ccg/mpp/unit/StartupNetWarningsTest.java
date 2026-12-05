package org.ccg.mpp.unit;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;

import org.ccg.mpp.StartupWarnings;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.log.LogWriter;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

public class StartupNetWarningsTest {
    private final Configuration config = Configuration.getInstance();
    private String origEnabled;
    private String origAllowlist;

    @BeforeEach
    public void setUp() {
        origEnabled = config.stringValue(ConfigKey.SCRIPT_NET_ENABLED);
        origAllowlist = config.stringValue(ConfigKey.SCRIPT_NET_ALLOWLIST);
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(config, "scriptNetEnabled", origEnabled);
        TestUtils.setPrivateField(config, "scriptNetAllowlist", origAllowlist);
    }

    private void enableNet(String allowlist) throws Exception {
        TestUtils.setPrivateField(config, "scriptNetEnabled", "true");
        TestUtils.setPrivateField(config, "scriptNetAllowlist", allowlist);
    }

    private static void assertLogged(MockedStatic<LogWriter> logWriter, String expected) {
        logWriter.verify(() -> LogWriter.writeLogEntry(argThat(entry -> entry.contains(expected))));
    }

    private static void assertNoSecurityWarning(MockedStatic<LogWriter> logWriter) {
        logWriter.verify(() -> LogWriter.writeLogEntry(argThat(entry -> entry.contains("SECURITY WARNING"))), never());
    }

    @Test
    public void test_a_wildcard_net_allowlist_is_warned_about() throws Exception {
        enableNet("*");
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfScriptNetEnabled();
            assertLogged(logWriter, "scriptNetAllowlist lets any script open TCP connections");
            assertLogged(logWriter, "any PUBLIC host (*)");
            assertNoSecurityWarning(logWriter);
        }
    }

    @Test
    public void test_a_wildcard_host_on_one_port_is_warned_about_too() throws Exception {
        enableNet("*:5432");
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfScriptNetEnabled();
            assertLogged(logWriter, "any PUBLIC host (*:5432)");
        }
    }

    @Test
    public void test_an_exact_internal_entry_is_a_security_warning() throws Exception {
        enableNet("*, 10.0.0.5:5432, Localhost:*, [::1]:6379, db.example.com:5432, 8.8.8.8:53");
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfScriptNetEnabled();
            assertLogged(logWriter,
                    "SECURITY WARNING: scriptNetAllowlist names 10.0.0.5:5432, Localhost:*, [::1]:6379 exactly");
        }
    }

    @Test
    public void test_an_empty_net_allowlist_is_warned_about_as_useless() throws Exception {
        enableNet("");
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfScriptNetEnabled();
            assertLogged(logWriter, "every net.connect will be refused");
        }
    }

    @Test
    public void test_a_named_net_allowlist_is_reported_as_information() throws Exception {
        enableNet("db.example.com:5432");
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfScriptNetEnabled();
            assertLogged(logWriter, "Script net is enabled for: db.example.com:5432");
            assertNoSecurityWarning(logWriter);
        }
    }

    @Test
    public void test_disabled_net_says_nothing() throws Exception {
        TestUtils.setPrivateField(config, "scriptNetEnabled", "false");
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfScriptNetEnabled();
            logWriter.verifyNoInteractions();
        }
    }
}
