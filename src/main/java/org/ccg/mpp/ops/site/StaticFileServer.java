package org.ccg.mpp.ops.site;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cluster.HybridClock;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.FileEntry;
import org.ccg.mpp.data.ProjectFilePath;
import org.ccg.mpp.data.StaticMountDefinition;
import org.ccg.mpp.ex.InvalidFilePathException;
import org.ccg.mpp.ex.ProjectFilesBusyException;
import org.ccg.mpp.fs.ProjectFileStore;
import org.ccg.mpp.http.HttpRequest;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.http.MediaTypes;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.DefinerAuthority;
import org.ccg.mpp.ops.OperationLocks;

public final class StaticFileServer {
    private static final ProjectFileStore store = IocContainer.get(ProjectFileStore.class);
    private static final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final Configuration configuration = Configuration.getInstance();
    private static final Logger logger = Logger.logFor(StaticFileServer.class);
    private static final String SEPARATOR = "/";
    private static final String HIDDEN_PREFIX = ".";
    private static final String NOT_FOUND = "No file serves this path";
    private static final int PERMANENT_REDIRECT = 308;
    private static final int NOT_MODIFIED = 304;
    private static final int PARTIAL_CONTENT = 206;
    private static final int RANGE_NOT_SATISFIABLE = 416;
    private static final int UNAVAILABLE = 503;

    private StaticFileServer() {
    }

    private record Located(ProjectFilePath path, FileEntry entry) {
    }

    private record Lookup(String projectName, long waitMillis) implements Representations.Lookup {
        @Override
        public FileEntry stat(ProjectFilePath path) throws IOException {
            return store.stat(projectName, path, waitMillis);
        }
    }

    public static HttpResponse serve(HttpRequest request, SiteResolver.Site site, StaticMountMatch match) {
        final var mount = match.mount();
        final var projectName = site.projectName();
        final var refusal = DefinerAuthority.mountRefusal(mount.getDefiner(), projectName);
        if (refusal != null) {
            DefinerAuthority.disableStaticMount(projectName, mount, refusal);
            return notFound();
        }
        try {
            if (!locks.tryLockProjectShared(projectName, OperationLocks.lockBudgetMillis(false))) {
                return busy();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return busy();
        }
        try {
            if (cache.getAdminProjectEntry(projectName) == null) {
                return notFound();
            }
            return serveMounted(request, site, match,
                    new Lookup(projectName, configuration.longValue(ConfigKey.HTTP_READ_TIMEOUT_MS)));
        } catch (ProjectFilesBusyException e) {
            return busy();
        } catch (IOException e) {
            logger.warning("Static mount '" + mount.getName() + "' in project '" + projectName + "' could not serve "
                    + site.path() + ": " + e.getMessage());
            return HttpResponse.error(500, "Internal Server Error");
        } finally {
            locks.releaseProjectShared(projectName);
        }
    }

    private static HttpResponse serveMounted(HttpRequest request, SiteResolver.Site site, StaticMountMatch match,
            Lookup lookup) throws IOException {
        final var serving = match.mount().getServing();
        final var target = targetOf(serving, match.remainder());
        if (target == null) {
            return notFound();
        }
        final var entry = lookup.stat(target);
        if (entry != null && entry.isDirectory()) {
            if (!site.trailingSlash()) {
                return redirectWithSlash(request);
            }
            final var index = serving.indexFile() == null ? null : childFile(target, serving.indexFile());
            final var indexEntry = index == null ? null : lookup.stat(index);
            return indexEntry == null || indexEntry.isDirectory()
                    ? notFound()
                    : file(request, match.mount(), lookup, new Located(index, indexEntry));
        }
        if (entry != null) {
            return file(request, match.mount(), lookup, new Located(target, entry));
        }
        final var fallback = fallbackOf(serving, lookup);
        return fallback == null ? notFound() : file(request, match.mount(), lookup, fallback);
    }

    static ProjectFilePath targetOf(StaticMountDefinition.Serving serving, List<String> remainder) {
        for (final var segment : remainder) {
            if (segment.contains(SEPARATOR) || segment.startsWith(HIDDEN_PREFIX) && !serving.serveHidden()) {
                return null;
            }
        }
        try {
            final var folder = ProjectFilePath.parse(serving.directory());
            final var target = ProjectFilePath.parse(folder + SEPARATOR + String.join(SEPARATOR, remainder));
            final var folderSegments = folder.segments();
            final var inside = target.segments().size() >= folderSegments.size()
                    && target.segments().subList(0, folderSegments.size()).equals(folderSegments);
            return inside ? target : null;
        } catch (InvalidFilePathException outsideTheGrammar) {
            return null;
        }
    }

    private static ProjectFilePath childFile(ProjectFilePath folder, String relative) {
        try {
            return ProjectFilePath.parse(folder + SEPARATOR + relative);
        } catch (InvalidFilePathException unreachable) {
            return null;
        }
    }

    private static Located fallbackOf(StaticMountDefinition.Serving serving, Lookup lookup) throws IOException {
        if (serving.fallbackFile() == null) {
            return null;
        }
        final ProjectFilePath fallback;
        try {
            fallback = childFile(ProjectFilePath.parse(serving.directory()), serving.fallbackFile());
        } catch (InvalidFilePathException unreachable) {
            return null;
        }
        final var entry = fallback == null ? null : lookup.stat(fallback);
        return entry == null || entry.isDirectory() ? null : new Located(fallback, entry);
    }

    private static HttpResponse redirectWithSlash(HttpRequest request) {
        final var head = request.head();
        final var location = head.path() + SEPARATOR + (head.query().isEmpty() ? "" : "?" + head.query());
        return new HttpResponse(PERMANENT_REDIRECT, Map.of("Location", location), null, false);
    }

    private static HttpResponse file(HttpRequest request, StaticMountDefinition mount, Lookup lookup, Located located)
            throws IOException {
        final var head = request.head();
        final var projectName = lookup.projectName();
        final var chosen = Representations.select(head.header("Accept-Encoding"), lookup, located.path(),
                located.entry());
        final var entry = chosen.entry();
        final var etag = "\"" + entry.version() + "\"";
        final var lastModified = HybridClock.physicalOf(entry.version());
        final var headers = new LinkedHashMap<String, String>();
        headers.put(HttpResponse.CONTENT_TYPE, MediaTypes.contentTypeOf(located.path().name()));
        headers.put("ETag", etag);
        headers.put("Last-Modified", ConditionalRequests.httpDate(lastModified));
        headers.put("Cache-Control", mount.getServing().cacheControl());
        headers.put("Accept-Ranges", "bytes");
        headers.put("X-Content-Type-Options", "nosniff");
        headers.put("Vary", "Accept-Encoding");
        if (chosen.contentEncoding() != null) {
            headers.put("Content-Encoding", chosen.contentEncoding());
        }
        if (ConditionalRequests.notModified(head, etag, lastModified)) {
            return new HttpResponse(NOT_MODIFIED, headers, null, false);
        }
        final var size = entry.size();
        final var waitMillis = lookup.waitMillis();
        return switch (ByteRanges.parse(head.header("Range"), head.header("If-Range"), etag, size)) {
            case ByteRanges.Whole ignored -> HttpResponse.streamed(200, headers, new ProjectFileBody(store, projectName,
                    chosen.path(), entry.version(), new ProjectFileBody.Window(0, size), waitMillis));
            case ByteRanges.Partial partial -> {
                headers.put("Content-Range", "bytes " + partial.start() + "-" + partial.end() + "/" + size);
                yield HttpResponse.streamed(PARTIAL_CONTENT, headers,
                        new ProjectFileBody(store, projectName, chosen.path(), entry.version(),
                                new ProjectFileBody.Window(partial.start(), partial.length()), waitMillis));
            }
            case ByteRanges.Unsatisfiable ignored -> {
                headers.put("Content-Range", "bytes */" + size);
                yield new HttpResponse(RANGE_NOT_SATISFIABLE, headers, null, false);
            }
        };
    }

    private static HttpResponse notFound() {
        return HttpResponse.error(404, NOT_FOUND);
    }

    private static HttpResponse busy() {
        return HttpResponse.error(UNAVAILABLE, "The project's files are busy, retry shortly").withHeader("Retry-After",
                String.valueOf(Globals.HTTP_RETRY_AFTER_SECONDS));
    }
}
