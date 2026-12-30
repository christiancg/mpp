package org.ccg.mpp.ops.site;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.data.StaticMountDefinition;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;

public class MountTable {
    private final Logger logger = Logger.logFor(MountTable.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final Map<String, List<Entry>> tables = new ConcurrentHashMap<>();

    private record Entry(List<String> segments, StaticMountDefinition mount) {
        boolean prefixes(List<String> path) {
            return path.size() >= segments.size() && path.subList(0, segments.size()).equals(segments);
        }
    }

    public void loadAll() {
        for (final var projectName : new ArrayList<>(cache.getUserProjectNames())) {
            reload(projectName);
        }
    }

    public synchronized void reload(String projectName) {
        if (cache.getAdminProjectEntry(projectName) == null) {
            tables.remove(projectName);
            return;
        }
        final List<String> names;
        try {
            names = fs.metadataFiles().listStaticMountNames(projectName);
        } catch (IOException | RuntimeException e) {
            logger.warning("Kept the previous static mounts of project '" + projectName
                    + "': they could not be listed: " + e.getMessage());
            return;
        }
        final var previous = tables.getOrDefault(projectName, List.of());
        final var entries = new ArrayList<Entry>(names.size());
        for (final var name : names) {
            final var mount = readOrPrevious(projectName, name, previous);
            if (mount != null && mount.isEnabled() && isServable(projectName, mount)) {
                entries.add(new Entry(MountPathPrefix.segmentsOf(mount.getPathPrefix()), mount));
            }
        }
        entries.sort(Comparator.comparingInt((Entry entry) -> entry.segments().size()).reversed());
        tables.put(projectName, List.copyOf(entries));
    }

    private boolean isServable(String projectName, StaticMountDefinition mount) {
        final var serving = mount.getServing();
        final var problem = MountServingRules.problemWith(serving.pathPrefix(), serving.directory(),
                serving.indexFile(), serving.fallbackFile(), serving.cacheControl());
        if (problem != null) {
            logger.warning("Static mount '" + mount.getName() + "' in project '" + projectName
                    + "' is not served: its stored definition is not valid: " + problem);
        }
        return problem == null;
    }

    private StaticMountDefinition readOrPrevious(String projectName, String name, List<Entry> previous) {
        try {
            return cache.getStaticMount(projectName, name);
        } catch (RuntimeException unreadable) {
            logger.warning("Kept the previous definition of static mount '" + name + "' in project '" + projectName
                    + "': it could not be read: " + unreadable.getMessage());
            return previous.stream().map(Entry::mount).filter(mount -> mount.getName().equals(name)).findFirst()
                    .orElse(null);
        }
    }

    public void forgetProject(String projectName) {
        tables.remove(projectName);
    }

    public StaticMountMatch match(String projectName, List<String> segments) {
        for (final var entry : tables.getOrDefault(projectName, List.of())) {
            if (entry.prefixes(segments)) {
                return new StaticMountMatch(entry.mount(), segments.subList(entry.segments().size(), segments.size()));
            }
        }
        return null;
    }
}
