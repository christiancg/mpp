package org.ccg.mpp.unit.ops.resource;

import static org.ccg.mpp.unit.ops.resource.ResourceFixture.DEFINER;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.PROJECT;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.save;
import static org.ccg.mpp.unit.ops.resource.ResourceFixture.valued;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mockStatic;

import java.util.List;
import org.ccg.mpp.StartupWarnings;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.LogWriter;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.ResourceOperationHelper;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.ops.resource.SealingKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

public class SecretKeyMismatchWarningTest {
    private static final SealingKey OTHER_KEY = SealingKey.generate();
    private final ResourceKey resourceKey = IocContainer.get(ResourceKey.class);

    @BeforeAll
    static void setUp() throws Exception {
        ResourceFixture.setUp();
    }

    @AfterAll
    static void tearDown() throws Exception {
        ResourceFixture.tearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        ResourceFixture.reset();
    }

    private static void saveSecret(String name) {
        assertEquals(OperationStatus.OK, save(valued(name, "secret", "\"s3cr3t-value\""), DEFINER).getStatus());
    }

    private static void assertLogged(MockedStatic<LogWriter> logWriter, String expected) {
        logWriter.verify(() -> LogWriter.writeLogEntry(argThat(entry -> entry.contains(expected))));
    }

    @Test
    public void test_only_secrets_sealed_with_another_key_are_listed() {
        saveSecret("apiKey");
        assertEquals(OperationStatus.OK, save(valued("flags", "config", "{\"beta\":true}"), DEFINER).getStatus());
        assertEquals(List.of(), ResourceOperationHelper.secretsSealedWithAnotherKey(ResourceFixture.KEY.keyId()));
        assertEquals(List.of(PROJECT + "/apiKey (key " + ResourceFixture.KEY.keyId() + ")"),
                ResourceOperationHelper.secretsSealedWithAnotherKey(OTHER_KEY.keyId()));
    }

    @Test
    public void test_a_different_loaded_key_is_warned_about_with_each_secret_named() {
        saveSecret("apiKey");
        resourceKey.install(OTHER_KEY);
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfSecretsSealedWithAnotherKey();
            assertLogged(logWriter, "RESOURCE KEY WARNING: 1 secret(s) were sealed with another resource key than the"
                    + " loaded " + OTHER_KEY.keyId());
            assertLogged(logWriter, PROJECT + "/apiKey (key " + ResourceFixture.KEY.keyId() + ")");
        }
    }

    @Test
    public void test_a_long_list_is_cut_after_twenty_names() {
        for (var i = 0; i < 22; i++) {
            saveSecret("secret" + i);
        }
        resourceKey.install(OTHER_KEY);
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfSecretsSealedWithAnotherKey();
            assertLogged(logWriter, "RESOURCE KEY WARNING: 22 secret(s)");
            assertLogged(logWriter, " and 2 more. Restore the key file");
        }
    }

    @Test
    public void test_the_matching_key_is_silent() {
        saveSecret("apiKey");
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfSecretsSealedWithAnotherKey();
            logWriter.verifyNoInteractions();
        }
    }

    @Test
    public void test_no_loaded_key_is_silent() {
        saveSecret("apiKey");
        resourceKey.clear();
        try (var logWriter = mockStatic(LogWriter.class)) {
            StartupWarnings.warnIfSecretsSealedWithAnotherKey();
            logWriter.verifyNoInteractions();
        }
    }
}
