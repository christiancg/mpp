package org.ccg.mpp.unit.client.support;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;

public final class FakeFileTree {
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final String ROOT = "/";

    private final Map<String, byte[]> files = new TreeMap<>();
    private final Map<String, Long> versions = new TreeMap<>();
    private final TreeSet<String> folders = new TreeSet<>();
    private final AtomicLong clock = new AtomicLong(100);
    private volatile int listPageSize = Integer.MAX_VALUE;
    private volatile String changeAfterFirstRead;
    private final AtomicInteger changesLeft = new AtomicInteger();
    private volatile String vanishOnRead;

    public FakeFileTree file(String path, byte[] content) {
        files.put(path, content);
        versions.put(path, clock.incrementAndGet());
        addParents(path);
        return this;
    }

    public FakeFileTree folder(String path) {
        folders.add(path);
        addParents(path);
        return this;
    }

    public void pagedBy(int size) {
        listPageSize = size;
    }

    public void changingAfterFirstRead(String path, int times) {
        changeAfterFirstRead = path;
        changesLeft.set(times);
    }

    public void vanishingOnRead(String path) {
        vanishOnRead = path;
    }

    public Map<String, byte[]> files() {
        return files;
    }

    public TreeSet<String> folders() {
        return folders;
    }

    public void serveOn(FakeLineServer server) {
        server.respond("LIST_FILES", this::list);
        server.respond("READ_FILE", this::read);
        server.respond("WRITE_FILE", this::write);
        server.respond("MOVE_FILE", this::move);
        server.respond("MAKE_DIRECTORY", this::makeDirectory);
        server.respond("DELETE_FILE", this::delete);
    }

    private void addParents(String path) {
        var slash = path.lastIndexOf('/');
        while (slash > 0) {
            folders.add(path.substring(0, slash));
            slash = path.lastIndexOf('/', slash - 1);
        }
    }

    private synchronized String list(JsonObject request) {
        final var folder = Connection.stringOf(request, "path");
        if (!ROOT.equals(folder) && !folders.contains(folder)) {
            return FakeLineServer.error("LIST_FILES", "NOT_FOUND", "404-14");
        }
        final var prefix = ROOT.equals(folder) ? ROOT : folder + "/";
        final var after = Connection.stringOf(request, "after");
        final var all = new TreeSet<String>();
        folders.stream().filter(path -> path.startsWith(prefix)).forEach(all::add);
        files.keySet().stream().filter(path -> path.startsWith(prefix)).forEach(all::add);
        final var page = new ArrayList<String>();
        for (final var path : after == null ? all : all.tailSet(after, false)) {
            page.add(path);
            if (page.size() == listPageSize) {
                break;
            }
        }
        final var entries = new JsonArray();
        for (final var path : page) {
            final var entry = new JsonObject();
            entry.add("path", new JsonString(path));
            entry.add("kind", new JsonString(folders.contains(path) ? "DIRECTORY" : "FILE"));
            entries.add(entry);
        }
        final var more = !page.isEmpty() && !all.tailSet(page.getLast(), false).isEmpty();
        final var next = more ? "\"" + page.getLast() + "\"" : "null";
        return FakeLineServer.ok("LIST_FILES", "\"entries\":" + eJson.toJson(entries) + ",\"next\":" + next);
    }

    private synchronized String read(JsonObject request) {
        final var path = Connection.stringOf(request, "path");
        if (vanishOnRead != null && vanishOnRead.equals(path)) {
            files.remove(path);
        }
        final var content = files.get(path);
        if (content == null) {
            return FakeLineServer.error("READ_FILE", "NOT_FOUND", "404-14");
        }
        final var offset = request.get("offset").asJsonNumber().getValue().intValue();
        final var length = request.get("length").asJsonNumber().getValue().intValue();
        final var end = Math.min(content.length, offset + length);
        final var window = java.util.Arrays.copyOfRange(content, Math.min(offset, end), end);
        final var reply = FakeLineServer.ok("READ_FILE", "\"version\":\"" + versions.get(path) + "\",\"content\":\""
                + Base64.getEncoder().encodeToString(window) + "\",\"eof\":" + (end == content.length));
        if (changeAfterFirstRead != null && changeAfterFirstRead.equals(path) && changesLeft.get() > 0
                && end < content.length) {
            changesLeft.decrementAndGet();
            versions.put(path, clock.incrementAndGet());
        }
        return reply;
    }

    private synchronized String write(JsonObject request) {
        final var path = Connection.stringOf(request, "path");
        final var mode = Connection.stringOf(request, "mode");
        final var bytes = Base64.getDecoder().decode(Connection.stringOf(request, "content"));
        if ("CREATE".equals(mode) && files.containsKey(path)) {
            return FakeLineServer.error("WRITE_FILE", "CONFLICT", "409-20");
        }
        if ("APPEND".equals(mode)) {
            final var existing = files.getOrDefault(path, new byte[0]);
            final var joined = java.util.Arrays.copyOf(existing, existing.length + bytes.length);
            System.arraycopy(bytes, 0, joined, existing.length, bytes.length);
            return stored(path, joined);
        }
        return stored(path, bytes);
    }

    private String stored(String path, byte[] content) {
        file(path, content);
        return FakeLineServer.ok("WRITE_FILE", "\"version\":\"" + versions.get(path) + "\"");
    }

    private synchronized String move(JsonObject request) {
        final var from = Connection.stringOf(request, "from");
        final var to = Connection.stringOf(request, "to");
        final var content = files.remove(from);
        versions.remove(from);
        if (content == null) {
            return FakeLineServer.error("MOVE_FILE", "NOT_FOUND", "404-14");
        }
        file(to, content);
        return FakeLineServer.ok("MOVE_FILE", "\"moved\":1");
    }

    private synchronized String makeDirectory(JsonObject request) {
        final var path = Connection.stringOf(request, "path");
        if (!ROOT.equals(path)) {
            folder(path);
        }
        return FakeLineServer.ok("MAKE_DIRECTORY", "\"created\":1");
    }

    private synchronized String delete(JsonObject request) {
        final var path = Connection.stringOf(request, "path");
        final var prefix = path + "/";
        final List<String> gone = new ArrayList<>();
        files.keySet().stream().filter(p -> p.equals(path) || p.startsWith(prefix)).forEach(gone::add);
        folders.stream().filter(p -> p.equals(path) || p.startsWith(prefix)).forEach(gone::add);
        gone.forEach(p -> {
            files.remove(p);
            versions.remove(p);
            folders.remove(p);
        });
        return FakeLineServer.ok("DELETE_FILE", "\"deletedCount\":" + gone.size());
    }
}
