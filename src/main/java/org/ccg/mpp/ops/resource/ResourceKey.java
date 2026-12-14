package org.ccg.mpp.ops.resource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.function.BooleanSupplier;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.fs.ResourceKeyStore;
import org.ccg.mpp.fs.io.OwnerOnlyFiles.Creation;
import org.ccg.mpp.log.Logger;

public final class ResourceKey {
    private static final Logger logger = Logger.logFor(ResourceKey.class);
    private final Configuration configuration = Configuration.getInstance();
    private volatile SealingKey key;

    public SealingKey current() {
        return key;
    }

    public String keyId() {
        final var loaded = key;
        return loaded == null ? null : loaded.keyId();
    }

    public void install(SealingKey loaded) {
        key = loaded;
    }

    public void clear() {
        key = null;
    }

    public void load(BooleanSupplier secretsStored) throws IOException {
        final var path = Path.of(configuration.stringValue(ConfigKey.RESOURCE_KEY_PATH).trim());
        if (!ResourceKeyStore.exists(path)) {
            create(path, secretsStored);
            return;
        }
        loadExisting(path, secretsStored);
    }

    private void loadExisting(Path path, BooleanSupplier secretsStored) throws IOException {
        try {
            key = parsed(ResourceKeyStore.read(path));
            logger.info("Loaded the resource key " + key.keyId() + " from " + path.toAbsolutePath());
        } catch (IOException | IllegalArgumentException unreadable) {
            key = null;
            refuseUnreadable(path, unreadable.getMessage(), secretsStored);
        }
    }

    private void create(Path path, BooleanSupplier secretsStored) throws IOException {
        if (configuration.isClusterEnabled()) {
            throw new IOException("the resource key " + path.toAbsolutePath() + " does not exist. Every node of a"
                    + " cluster must hold the same key file, so a cluster node never generates one: copy it from a"
                    + " running node (or create it once with 32 random bytes in Base64) and start again");
        }
        if (secretsStored.getAsBoolean()) {
            throw new IOException("the resource key " + path.toAbsolutePath() + " does not exist (resourceKeyPath),"
                    + " and the projects hold secrets sealed with a resource key, so a generated key could never read"
                    + " them. Restore the key file from the backup and start again. To give those secrets up"
                    + " instead, write a new key there yourself (32 random bytes in Base64), start, and save or"
                    + " delete every secret again");
        }
        final var raw = SealingKey.randomBytes();
        final var creation = ResourceKeyStore.create(path, Base64.getEncoder().encodeToString(raw) + "\n");
        if (creation == Creation.ALREADY_EXISTED) {
            loadExisting(path, secretsStored);
            return;
        }
        if (creation == Creation.DEFAULT_PERMISSIONS) {
            logger.warning("Could not create " + path + " as owner-only; creating it with default permissions");
        }
        key = SealingKey.of(raw);
        logger.info("Created the resource key " + key.keyId() + " at " + path.toAbsolutePath()
                + "; back it up with the data, since secrets cannot be read without it");
    }

    private static void refuseUnreadable(Path path, String reason, BooleanSupplier secretsStored) throws IOException {
        final var message = "the resource key " + path.toAbsolutePath() + " cannot be read (" + reason + ")";
        if (secretsStored.getAsBoolean()) {
            throw new IOException(message + ", and the projects hold secrets sealed with a resource key. Restore"
                    + " the key file and start again");
        }
        logger.warning(message + ". No project holds a secret yet, so the server starts, but no secret can be"
                + " saved until the file holds 32 bytes in Base64");
    }

    private static SealingKey parsed(String text) {
        final var raw = Base64.getDecoder().decode(text.trim().getBytes(StandardCharsets.US_ASCII));
        return SealingKey.of(raw);
    }
}
