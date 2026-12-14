package org.ccg.mpp.unit.ops.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.fs.ResourceKeyStore;
import org.ccg.mpp.fs.io.OwnerOnlyFiles.Creation;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.ops.resource.SealingKey;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class ResourceKeyTest {
    private final Configuration config = Configuration.getInstance();
    private final ResourceKey resourceKey = IocContainer.get(ResourceKey.class);
    private SealingKey previous;
    private boolean clusterEnabled;

    @TempDir
    Path tmp;

    @BeforeEach
    void setUp() {
        previous = resourceKey.current();
        clusterEnabled = config.isClusterEnabled();
        resourceKey.clear();
    }

    @AfterEach
    void tearDown() throws Exception {
        config.override(ConfigKey.RESOURCE_KEY_PATH, ConfigKey.RESOURCE_KEY_PATH.defaultValue());
        TestUtils.setPrivateField(config, "clusterEnabled", clusterEnabled);
        resourceKey.install(previous);
    }

    private Path useKeyFile(String name) {
        final var keyFile = tmp.resolve("certs").resolve(name);
        config.override(ConfigKey.RESOURCE_KEY_PATH, keyFile.toString());
        return keyFile;
    }

    @Test
    public void test_a_standalone_server_creates_its_key_once() throws IOException {
        final var keyFile = useKeyFile("resources.key");

        resourceKey.load(() -> false);

        final var created = resourceKey.current();
        assertNotNull(created);
        final var raw = Base64.getDecoder().decode(Files.readString(keyFile).trim());
        assertEquals(SealingKey.KEY_BYTES, raw.length);
        assertEquals(SealingKey.of(raw).keyId(), resourceKey.keyId());

        resourceKey.clear();
        resourceKey.load(() -> true);

        assertEquals(created.keyId(), resourceKey.keyId(), "a restart reads the same key back");
    }

    @Test
    public void test_a_missing_key_is_never_regenerated_once_a_secret_is_stored() {
        final var keyFile = useKeyFile("resources.key");

        final var refused = assertThrows(IOException.class, () -> resourceKey.load(() -> true));

        assertTrue(refused.getMessage().contains("does not exist (resourceKeyPath)"), refused.getMessage());
        assertTrue(refused.getMessage().contains("Restore the key file from the backup"), refused.getMessage());
        assertFalse(Files.exists(keyFile), "no key is generated over the stored secrets");
        assertNull(resourceKey.current());
    }

    @Test
    public void test_a_cluster_node_never_generates_a_key() throws Exception {
        final var keyFile = useKeyFile("resources.key");
        TestUtils.setPrivateField(config, "clusterEnabled", true);

        final var refused = assertThrows(IOException.class, () -> resourceKey.load(() -> false));

        assertTrue(refused.getMessage().contains("copy it from a running node"), refused.getMessage());
        assertFalse(Files.exists(keyFile));
        assertNull(resourceKey.current());
    }

    @Test
    public void test_a_cluster_node_loads_a_copied_key() throws Exception {
        final var keyFile = useKeyFile("resources.key");
        final var raw = SealingKey.randomBytes();
        Files.createDirectories(tmp.resolve("certs"));
        Files.writeString(keyFile, Base64.getEncoder().encodeToString(raw) + "\n");
        TestUtils.setPrivateField(config, "clusterEnabled", true);

        resourceKey.load(() -> true);

        assertEquals(SealingKey.of(raw).keyId(), resourceKey.keyId());
    }

    @Test
    public void test_an_unreadable_key_only_warns_while_no_secret_is_stored() throws IOException {
        final var keyFile = useKeyFile("short.key");
        Files.createDirectories(tmp.resolve("certs"));
        Files.writeString(keyFile, Base64.getEncoder().encodeToString(new byte[16]));

        resourceKey.load(() -> false);

        assertNull(resourceKey.current());
        assertEquals(Base64.getEncoder().encodeToString(new byte[16]), Files.readString(keyFile),
                "an existing key file is never rewritten");
    }

    @Test
    public void test_an_unreadable_key_refuses_the_start_once_a_secret_is_stored() throws IOException {
        final var keyFile = useKeyFile("garbage.key");
        Files.createDirectories(tmp.resolve("certs"));
        Files.writeString(keyFile, "not base64 at all!");

        final var refused = assertThrows(IOException.class, () -> resourceKey.load(() -> true));

        assertTrue(refused.getMessage().contains("hold secrets"), refused.getMessage());
        assertNull(resourceKey.current());
    }

    @Test
    public void test_an_unreadable_key_another_process_created_first_is_handled_like_an_existing_one()
            throws IOException {
        useKeyFile("raced.key");
        try (var store = mockStatic(ResourceKeyStore.class)) {
            store.when(() -> ResourceKeyStore.exists(any())).thenReturn(false);
            store.when(() -> ResourceKeyStore.create(any(), any())).thenReturn(Creation.ALREADY_EXISTED);
            store.when(() -> ResourceKeyStore.read(any())).thenReturn("not base64 at all!");

            resourceKey.load(() -> false);

            assertNull(resourceKey.current());
        }
    }
}
