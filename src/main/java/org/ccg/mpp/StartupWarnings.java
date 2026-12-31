package org.ccg.mpp;

import java.net.InetAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.CacheSizeEstimator;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.config.HeapShares;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.fs.io.OwnerOnlyFiles;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.OnDiskNameRegistry;
import org.ccg.mpp.ops.ResourceOperationHelper;
import org.ccg.mpp.ops.resource.ResourceKey;
import org.ccg.mpp.simplejs.host.HostAllowlist;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.PublicAddressPolicy;
import org.ccg.mpp.simplejs.host.SocketAllowlist;
import org.ccg.mpp.utils.HostPortPattern;

public final class StartupWarnings {
    private static final Configuration config = Configuration.getInstance();
    private static final FileSystem fs = IocContainer.get(FileSystem.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ResourceKey resourceKey = IocContainer.get(ResourceKey.class);
    private static final Logger logger = Logger.logFor(StartupWarnings.class);
    private static final int MAX_SECRETS_NAMED = 20;
    private static final List<ConfigKey> LIMITS_OFF_AT_ZERO = List.of(ConfigKey.MAX_CONNECTIONS,
            ConfigKey.MAX_UNAUTHENTICATED_CONNECTIONS_PER_ADDRESS, ConfigKey.MAX_UNAUTHENTICATED_INVALID_REQUESTS,
            ConfigKey.MAX_FAILED_AUTH_ATTEMPTS, ConfigKey.AUTH_FAILURE_DELAY_BASE_MS,
            ConfigKey.TRANSACTION_MAX_OPERATIONS, ConfigKey.TRANSACTION_MAX_AGE_MS,
            ConfigKey.MAX_LISTENS_PER_CONNECTION, ConfigKey.MAX_LISTENS, ConfigKey.MAX_LISTENS_PER_USER,
            ConfigKey.MAX_FILTER_OPERANDS, ConfigKey.AGGREGATE_TIMEOUT_MS, ConfigKey.MAX_CONCURRENT_SCRIPTS,
            ConfigKey.MAX_CONCURRENT_SCRIPTS_PER_USER, ConfigKey.MAX_CONCURRENT_SCRIPTS_PER_PROJECT);
    private static final String LOCALHOST = "localhost";
    private static final List<ConfigKey> SIZE_LIMITS_OFF_AT_ZERO = List.of(ConfigKey.CACHE_MAX_BYTES);

    private StartupWarnings() {
    }

    public static void retainAndReportUncleanStops() {
        final var dirty = fs.indexMarkers().retainUncleanStops();
        if (!dirty.isEmpty()) {
            logger.warning("These collections stopped with field-index work outstanding, so their indexes may be"
                    + " missing entries: " + String.join(", ", dirty) + ". Run REINDEX on each of them.");
        }
        final var unbuilt = fs.indexMarkers().listMarked();
        if (!unbuilt.isEmpty()) {
            logger.warning("These field indexes were left half-built or half-dropped, so they are answered by a"
                    + " full scan until rebuilt: " + String.join(", ", unbuilt)
                    + ". Run REINDEX (or DROP_INDEX) on each of them.");
        }
    }

    public static void warnIfPlaintextClients() {
        if (!config.isTlsEnabled()) {
            logger.warning("SECURITY WARNING: tlsEnabled=false, so client connections are plaintext: passwords, "
                    + "session data and documents cross the network unencrypted. Set tlsEnabled=true and point "
                    + "tlsKeystorePath at a CA-issued PKCS12 keystore before exposing this server beyond localhost.");
        }
    }

    public static void warnIfDefaultKeystorePassword() {
        if (usesKeystore() && ConfigKey.TLS_KEYSTORE_PASSWORD.defaultValue().equals(config.getTlsKeystorePassword())) {
            logger.warning("SECURITY WARNING: tlsKeystorePassword is still the shipped value '"
                    + ConfigKey.TLS_KEYSTORE_PASSWORD.defaultValue() + "', so anyone who can read the keystore file "
                    + "can extract the private key. Set your own in mpp.cfg.");
        }
    }

    public static void warnIfProtectiveLimitsAreOff() {
        final var off = new ArrayList<String>();
        for (final var key : LIMITS_OFF_AT_ZERO) {
            if (Long.parseLong(config.stringValue(key).trim()) == 0L) {
                off.add(key.key());
            }
        }
        for (final var key : SIZE_LIMITS_OFF_AT_ZERO) {
            if (config.sizeValue(key) == 0L) {
                off.add(key.key());
            }
        }
        if (!off.isEmpty()) {
            logger.warning("SECURITY WARNING: these limits are set to 0, which turns them off: "
                    + String.join(", ", off)
                    + ". Without them one client can hold every connection, retry passwords without pause or tie up"
                    + " the server with unbounded work. Set a positive value unless something in front of this"
                    + " server enforces the same limit.");
        }
    }

    public static void warnIfStorageIsReadableByOthers() {
        warnIfAccessibleByOthers(Path.of(config.getDataPath()), "data directory (dataPath)", "chmod 700");
        warnIfAccessibleByOthers(Path.of(config.getLogPath()), "log directory (logPath)", "chmod 700");
        warnIfAccessibleByOthers(Path.of(config.stringValue(ConfigKey.FILES_PATH)),
                "project files directory (filesPath)", "chmod 700");
        if (usesKeystore()) {
            warnIfAccessibleByOthers(Path.of(config.getTlsKeystorePath()), "TLS keystore (tlsKeystorePath)",
                    "chmod 600");
        }
        warnIfAccessibleByOthers(Path.of(config.stringValue(ConfigKey.RESOURCE_KEY_PATH).trim()),
                "resource key (resourceKeyPath)", "chmod 600");
        warnIfAccessibleByOthers(Path.of(Globals.CONFIG_FILE_NAME).toAbsolutePath(), Globals.CONFIG_FILE_NAME,
                "chmod 600");
    }

    private static boolean usesKeystore() {
        return config.isTlsEnabled() || config.isClusterEnabled() && config.isClusterTlsEnabled();
    }

    private static void warnIfAccessibleByOthers(Path path, String what, String fix) {
        if (OwnerOnlyFiles.isAccessibleByOthers(path)) {
            logger.warning("SECURITY WARNING: the " + what + " at " + path.toAbsolutePath()
                    + " is accessible by group or other users, and it holds data, credentials or secrets. Run '" + fix
                    + " " + path.toAbsolutePath() + "' to restrict it to the server's own user.");
        }
    }

    public static void warnIfSecretsSealedWithAnotherKey() {
        final var loadedKeyId = resourceKey.keyId();
        if (loadedKeyId == null) {
            return;
        }
        final var foreign = ResourceOperationHelper.secretsSealedWithAnotherKey(loadedKeyId);
        if (foreign.isEmpty()) {
            return;
        }
        final var named = String.join(", ", foreign.subList(0, Math.min(foreign.size(), MAX_SECRETS_NAMED)));
        final var more = foreign.size() > MAX_SECRETS_NAMED
                ? " and " + (foreign.size() - MAX_SECRETS_NAMED) + " more"
                : "";
        logger.warning("RESOURCE KEY WARNING: " + foreign.size() + " secret(s) were sealed with another resource key"
                + " than the loaded " + loadedKeyId + " (resourceKeyPath), so scripts cannot read them: " + named + more
                + ". Restore the key file they were sealed with, or save each of them again.");
    }

    public static void warnIfWritesAreNotSynced() {
        if (!config.isSyncWrites()) {
            logger.warning("DURABILITY WARNING: syncWrites=false, so a write is acknowledged once the operating system"
                    + " has it, and an acknowledged write can be lost on power loss. Set syncWrites=true in"
                    + " mpp.cfg to sync every write to the device before acknowledging it.");
        }
    }

    public static void warnIfFaultInjectionEnabled() {
        if (config.isFaultInjectionEnabled()) {
            logger.warning("SECURITY WARNING: faultInjectionEnabled=true, so any admin can pause or halt this node "
                    + "over the wire. It is for testing and debugging only; turn it off in mpp.cfg.");
            if (!config.getPowerLossShadowPath().isBlank()) {
                logger.warning("POWER-LOSS SHADOW: powerLossShadowPath=" + config.getPowerLossShadowPath()
                        + ", so every force also copies the forced file, or the forced directory's listing, into it."
                        + " It is for the power-loss harness only and slows every synced write.");
            }
        }
    }

    public static void warnIfMetricsExposedWithoutToken() {
        final var bindAddress = config.stringValue(ConfigKey.METRICS_BIND_ADDRESS).trim();
        if (config.intValue(ConfigKey.METRICS_PORT) == 0 || !config.stringValue(ConfigKey.METRICS_TOKEN).isBlank()
                || isLoopback(bindAddress)) {
            return;
        }
        logger.warning("SECURITY WARNING: the metrics endpoint on port " + config.intValue(ConfigKey.METRICS_PORT)
                + " listens on " + (bindAddress.isEmpty() ? "every interface" : bindAddress)
                + " without a metricsToken, so anyone who reaches it can read the server's request rates, error "
                + "codes and data totals. Set metricsToken, or bind metricsBindAddress to 127.0.0.1.");
    }

    private static boolean isLoopback(String address) {
        if (LOCALHOST.equalsIgnoreCase(address)) {
            return true;
        }
        final var bare = address.startsWith("[") && address.endsWith("]")
                ? address.substring(1, address.length() - 1)
                : address;
        try {
            return !bare.isEmpty() && InetAddress.ofLiteral(bare).isLoopbackAddress();
        } catch (IllegalArgumentException notLiteral) {
            return false;
        }
    }

    public static void warnIfClusterWithoutTls() {
        if (config.isClusterEnabled() && !config.isClusterTlsEnabled()) {
            logger.warning("SECURITY WARNING: clusterTlsEnabled=false, so the cluster secret and every replicated "
                    + "document cross the network in plaintext and the secret is the only peer authentication. "
                    + "Enable clusterTlsEnabled with a shared keystore.");
        }
    }

    public static void warnIfScriptFetchEnabled() {
        if (!config.isScriptFetchEnabled()) {
            return;
        }
        final var allowlist = config.getScriptFetchAllowlist();
        if (HostAllowlist.allowsEverything(allowlist)) {
            logger.warning("scriptFetchAllowlist is '*', so any script may make this server issue HTTP requests to "
                    + "any PUBLIC host. Loopback, private, link-local (169.254.169.254), CGNAT and unique-local "
                    + "addresses are refused unless the exact host is listed, and listing an internal host exactly "
                    + "re-opens it deliberately. Narrow it in mpp.cfg to the hosts your scripts actually call, "
                    + "or set scriptFetchEnabled=false to remove the capability.");
        } else if (allowlist.isEmpty()) {
            logger.warning("scriptFetchEnabled is true but scriptFetchAllowlist is empty, so every fetch will be "
                    + "refused. Name the hosts scripts may reach.");
        } else {
            logger.info("Script fetch is enabled for: " + String.join(", ", allowlist));
        }
        final var internal = internalEntries(allowlist);
        if (!internal.isEmpty()) {
            logger.warning("SECURITY WARNING: scriptFetchAllowlist names " + String.join(", ", internal)
                    + " exactly, so any script may make this server issue HTTP requests to that internal "
                    + "address. Remove the entry unless scripts must reach it.");
        }
    }

    public static void warnIfScriptNetEnabled() {
        final var limits = NetLimits.fromConfiguration(config);
        if (!limits.enabled()) {
            return;
        }
        final var allowlist = limits.allowlist();
        if (SocketAllowlist.allowsEveryHost(allowlist)) {
            logger.warning("scriptNetAllowlist lets any script open TCP connections from this server to any PUBLIC "
                    + "host (" + String.join(", ", allowlist) + "). Loopback, private, link-local, CGNAT and "
                    + "unique-local addresses are refused unless the exact host is listed. Narrow it in mpp.cfg to "
                    + "the host:port pairs your scripts actually reach, or set scriptNetEnabled=false to remove the "
                    + "capability.");
        } else if (allowlist.isEmpty()) {
            logger.warning("scriptNetEnabled is true but scriptNetAllowlist is empty, so every net.connect will be "
                    + "refused. Name the host:port pairs scripts may reach.");
        } else {
            logger.info("Script net is enabled for: " + String.join(", ", allowlist));
        }
        final var internal = internalNetEntries(allowlist);
        if (!internal.isEmpty()) {
            logger.warning("SECURITY WARNING: scriptNetAllowlist names " + String.join(", ", internal)
                    + " exactly, so any script may open TCP connections from this server to that internal "
                    + "address. Remove the entry unless scripts must reach it.");
        }
    }

    static List<String> internalNetEntries(List<String> allowlist) {
        final var internal = new ArrayList<String>();
        for (final var entry : allowlist) {
            final var pattern = HostPortPattern.parse(entry);
            if (pattern != null && !internalEntries(List.of(pattern.host())).isEmpty()) {
                internal.add(entry.trim());
            }
        }
        return internal;
    }

    static List<String> internalEntries(List<String> allowlist) {
        final var internal = new ArrayList<String>();
        for (final var raw : allowlist) {
            final var entry = raw == null ? "" : raw.trim();
            if ("localhost".equalsIgnoreCase(entry) || isPrivateLiteral(entry)) {
                internal.add(entry);
            }
        }
        return internal;
    }

    private static boolean isPrivateLiteral(String entry) {
        final var bare = entry.startsWith("[") && entry.endsWith("]") ? entry.substring(1, entry.length() - 1) : entry;
        try {
            return !PublicAddressPolicy.isPublic(InetAddress.ofLiteral(bare));
        } catch (IllegalArgumentException notLiteral) {
            return false;
        }
    }

    public static void warnIfCachesExceedHeap() {
        final var xmx = Runtime.getRuntime().maxMemory();
        final var metadataCap = config.getMetadataCacheMaxBytes();
        final var userCap = config.isCachingDisabled() || config.isCacheUnlimited() ? 0L : config.getCacheMaxBytes();
        final var scriptCap = config.isScriptsEnabled() ? config.getScriptMaxMemoryBytes() : 0L;
        final var total = userCap + metadataCap + scriptCap;
        if (total > xmx) {
            logger.warning("The configured memory budgets total " + total + " bytes (cacheMaxBytes " + userCap
                    + " + metadataCacheMaxBytes " + metadataCap + " + one script budget " + scriptCap
                    + ") but JVM -Xmx is only " + xmx
                    + " bytes. Lower the budgets or raise -Xmx, otherwise a fully-warm node cannot fit in heap.");
        }
    }

    public static void warnIfCacheMaxBytesClamped() {
        final var configured = config.stringValue(ConfigKey.CACHE_MAX_BYTES);
        if (HeapShares.clampsCacheMaxBytes(configured)) {
            logger.warning("cacheMaxBytes=" + configured.trim() + " is more than "
                    + Math.round(Globals.CACHE_HEAP_CEILING * 100) + "% of the JVM heap ("
                    + Runtime.getRuntime().maxMemory() + " bytes), so the cache is capped at "
                    + config.getCacheMaxBytes()
                    + " bytes: the collector, scan pages and requests need the rest. Raise -Xmx, lower cacheMaxBytes, or"
                    + " set cacheMaxBytes=auto to take " + Math.round(Globals.AUTO_CACHE_HEAP_FRACTION * 100)
                    + "% of the heap.");
        }
    }

    public static void warnIfCollectionsOutgrowMaxMemory() {
        if (config.isCachingDisabled() || config.isCacheUnlimited()) {
            return;
        }
        final var maxBytes = config.getCacheMaxBytes();
        final var rowBytes = CacheSizeEstimator.minimumPkEntryBytes();
        for (final var projectName : cache.getUserProjectNames()) {
            for (final var collName : cache.getCollectionNamesForProject(projectName)) {
                final var pkBytes = documentCount(projectName, collName) * rowBytes;
                if (pkBytes > maxBytes) {
                    logger.warning("The primary-key index of " + projectName + "|" + collName + " needs at least "
                            + pkBytes + " bytes of cache, more than cacheMaxBytes (" + maxBytes + "), so it is never"
                            + " cached: keyed reads and writes scan pk.idx for the ids they name. Raise cacheMaxBytes"
                            + " above " + pkBytes + ".");
                }
            }
        }
    }

    private static long documentCount(String projectName, String collName) {
        final var pages = cache.getAdminPageEntries(projectName, collName);
        var documents = 0L;
        if (pages != null) {
            for (final var page : pages) {
                documents += page.getDocumentCount();
            }
        }
        return documents;
    }

    public static void warnIfNamesShareAnOnDiskKey() {
        for (final var group : OnDiskNameRegistry.groupedByOnDiskKey()) {
            logger.warning("These names share one on-disk path and collide on a case-insensitive filesystem: "
                    + String.join(", ", group)
                    + ". Only one of them has storage; the others read and write that one's files.");
        }
    }

    public static void warnIfProjectSharesTheClusterFolder() {
        for (final var projectName : OnDiskNameRegistry.registeredProjectsInTheClusterFolder()) {
            logger.warning("Project '" + projectName
                    + "' is stored in the directory this node keeps its cluster state in"
                    + " (node id and admin tombstones). Writes to it are refused because the name is reserved; copy"
                    + " its data out with AGGREGATE into another project before enabling clustering.");
        }
    }

    public static void warnIfXmxExceedsMaxMemory() {
        if (config.isCachingDisabled() || config.isCacheUnlimited()
                || HeapShares.isAuto(config.stringValue(ConfigKey.CACHE_MAX_BYTES))) {
            return;
        }
        final var xmx = Runtime.getRuntime().maxMemory();
        final var cap = config.getCacheMaxBytes();
        if (xmx > cap * 2L) {
            logger.warning("JVM -Xmx (" + xmx + " bytes) is more than 2x the configured cacheMaxBytes (" + cap
                    + " bytes). cacheMaxBytes bounds the user cache's modelled heap, and the collector, scan pages and "
                    + "requests need the rest; keep cacheMaxBytes around half of -Xmx so the heap the JVM commits "
                    + "stays close to what the cache is allowed to hold.");
        }
    }
}
