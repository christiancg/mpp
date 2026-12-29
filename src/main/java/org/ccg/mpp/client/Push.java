package org.ccg.mpp.client;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.io.LocalTrees;
import org.ccg.mpp.utils.FilePathGrammar;

public final class Push {
    private static final String PROJECT_EXISTS = "409-2";
    private static final String DESCRIPTION = "description";
    private static final String ENABLED = "enabled";
    private static final String PROJECTS = "projects";
    private static final String ALL_PROJECTS = "allProjects";
    private static final String SOURCE = "source";

    private final Connection connection;
    private final ClientOptions.PushOptions options;
    private final PrintStream err;

    private record Prepared(MirrorItem item, List<JsonObject> requests) {
        Prepared(MirrorItem item, JsonObject request) {
            this(item, Stream.ofNullable(request).toList());
        }

        JsonObject request() {
            return requests().getFirst();
        }
    }

    public Push(Connection connection, ClientOptions.PushOptions options, PrintStream err) {
        this.connection = connection;
        this.options = options;
        this.err = err;
    }

    public int run() {
        final var root = rootOf();
        final var all = scan(root);
        if (all.isEmpty()) {
            throw ClientOptions.usage("--push found nothing to push in '" + options.folder() + "': it holds none of "
                    + String.join("/, ", MirrorLayout.MIRRORED_FOLDERS) + "/ with a file the layout recognises");
        }
        final var items = all.stream()
                .filter(item -> options.withShared() || item.kind() != MirrorItem.Kind.SHARED_MODULE).toList();
        final var local = ordered(prepare(root, items));
        final var projectExists = projectExists();
        final var prepared = withResources(local, projectExists);
        if (!projectExists) {
            createProject();
        }
        ensureCollections(items);
        carryOver(prepared);
        var pushed = 0;
        for (final var entry : prepared) {
            final var refusal = send(root, entry);
            if (refusal != null) {
                err.println("push stopped at " + entry.item().relativePath() + ": " + refusal);
                err.println("pushed " + pushed + " of " + prepared.size() + " items to " + options.project());
                return ClientException.FAILED;
            }
            pushed++;
            err.println("pushed " + entry.item().relativePath());
        }
        final var skipped = all.size() - items.size();
        err.println("pushed " + pushed + " items to " + options.project()
                + (skipped > 0 ? ", skipped " + skipped + " shared modules (--with-shared pushes them)" : ""));
        return ClientException.OK;
    }

    private Path rootOf() {
        try {
            final var root = Path.of(options.folder());
            if (LocalTrees.isFolder(root)) {
                return root;
            }
        } catch (InvalidPathException ignored) {
        }
        throw ClientOptions.usage("--push needs a mirror directory, and '" + options.folder() + "' is not one");
    }

    private static List<MirrorItem> scan(Path root) {
        try {
            return MirrorLayout.scan(root);
        } catch (IOException | RuntimeException e) {
            throw new ClientException("cannot read the directory '" + root + "': " + e.getMessage(),
                    ClientException.FAILED, e);
        }
    }

    private List<Prepared> prepare(Path root, List<MirrorItem> items) {
        final var prepared = new ArrayList<Prepared>();
        for (final var item : items) {
            if (item.kind() == MirrorItem.Kind.FILE) {
                requireFilePath(item);
                prepared.add(new Prepared(item, List.of()));
            } else {
                final var text = PushDefinitions.textOf(root, item);
                prepared.add(item.kind() == MirrorItem.Kind.INDEXES
                        ? new Prepared(item, PushIndexes.requests(options.project(), item, text))
                        : new Prepared(item, PushDefinitions.requestFor(options.project(), item, text)));
            }
        }
        return prepared;
    }

    private static void requireFilePath(MirrorItem item) {
        try {
            FilePathGrammar.segmentsOf(item.name());
        } catch (IllegalArgumentException e) {
            throw PushDefinitions.invalid(item, "cannot be a project file: " + e.getMessage());
        }
    }

    private static List<Prepared> ordered(List<Prepared> prepared) {
        final var rank = new HashMap<String, Integer>();
        rankByImports(prepared, MirrorItem.Kind.SHARED_MODULE, ProcedureOrder.SHARED, rank);
        rankByImports(prepared, MirrorItem.Kind.PROCEDURE, ProcedureOrder.PROCEDURES, rank);
        final Comparator<Prepared> byKind = Comparator.comparing(entry -> entry.item().kind());
        return prepared.stream().sorted(byKind.thenComparing(entry -> rank.getOrDefault(entry.item().relativePath(), 0))
                .thenComparing(entry -> orEmpty(entry.item().collection())).thenComparing(entry -> entry.item().name()))
                .toList();
    }

    private static void rankByImports(List<Prepared> prepared, MirrorItem.Kind kind, String prefix,
            Map<String, Integer> rank) {
        final var listed = new ArrayList<JsonObject>();
        final var paths = new HashMap<String, String>();
        for (final var entry : prepared) {
            if (entry.item().kind() == kind) {
                final var module = new JsonObject();
                module.add(Requests.NAME, new JsonString(entry.item().name()));
                module.add(SOURCE, entry.request().get(PushDefinitions.SOURCE));
                listed.add(module);
                paths.put(entry.item().name(), entry.item().relativePath());
            }
        }
        var position = 0;
        for (final var module : new ProcedureOrder(listed, prefix).order()) {
            rank.put(paths.get(Connection.stringOf(module, Requests.NAME)), position++);
        }
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private boolean projectExists() {
        return DumpScope.stringsOf(connection.sendOk(Requests.listProjects()), PROJECTS).contains(options.project());
    }

    private void createProject() {
        final var reply = connection.send(Requests.createProject(options.project()));
        if (!Connection.isOk(reply) && !PROJECT_EXISTS.equals(Connection.errorCodeOf(reply))) {
            throw new ClientException("cannot create the project " + options.project() + ": " + refusalOf(reply),
                    ClientException.FAILED);
        }
        err.println("created project " + options.project());
    }

    private List<Prepared> withResources(List<Prepared> prepared, boolean projectExists) {
        if (prepared.stream().noneMatch(entry -> PushResources.isResource(entry.item()))) {
            return prepared;
        }
        final var resources = new PushResources(options.project(),
                projectExists
                        ? listedByName(Requests.listResources(options.project(), true), PushResources.RESOURCES)
                        : Map.of());
        for (final var entry : prepared) {
            if (PushResources.isResource(entry.item())) {
                resources.addLocal(entry.item(), entry.request());
            }
        }
        final var resolved = new ArrayList<Prepared>();
        for (final var entry : prepared) {
            resolved.add(PushResources.isResource(entry.item())
                    ? new Prepared(entry.item(), resources.resolved(entry.item(), entry.request()))
                    : entry);
        }
        return resolved;
    }

    private void ensureCollections(List<MirrorItem> items) {
        final var collections = new TreeSet<String>();
        for (final var item : items) {
            if (item.collection() != null) {
                collections.add(item.collection());
            }
        }
        for (final var collection : collections) {
            final var reply = connection.send(Requests.createCollection(options.project(), collection));
            if (!Connection.isOk(reply)) {
                throw new ClientException("cannot create the collection " + collection + ": " + refusalOf(reply),
                        ClientException.FAILED);
            }
        }
    }

    private void carryOver(List<Prepared> prepared) {
        final var kinds = prepared.stream().map(entry -> entry.item().kind()).toList();
        if (kinds.contains(MirrorItem.Kind.PROCEDURE)) {
            final var listed = listedByName(Requests.listProcedures(options.project(), false), "procedures");
            for (final var entry : prepared) {
                if (entry.item().kind() == MirrorItem.Kind.PROCEDURE) {
                    keepSettings(listed.get(entry.item().name()), entry.request());
                }
            }
        }
        if (kinds.contains(MirrorItem.Kind.SHARED_MODULE)) {
            final var listed = listedByName(Requests.typed("LIST_SHARED_MODULES"), "sharedModules");
            for (final var entry : prepared) {
                if (entry.item().kind() == MirrorItem.Kind.SHARED_MODULE) {
                    final var current = listed.get(entry.item().name());
                    keepSettings(current, entry.request());
                    shareWithProject(current, entry.request());
                }
            }
        }
    }

    private Map<String, JsonObject> listedByName(JsonObject request, String field) {
        final var byName = new HashMap<String, JsonObject>();
        for (final var listed : DumpScope.objectsOf(connection.sendOk(request), field)) {
            final var name = Connection.stringOf(listed, Requests.NAME);
            if (name != null) {
                byName.put(name, listed);
            }
        }
        return byName;
    }

    private static void keepSettings(JsonObject current, JsonObject request) {
        if (current == null) {
            return;
        }
        final var description = current.get(DESCRIPTION);
        if (description != null && description.isJsonString()) {
            request.add(DESCRIPTION, description);
        }
        final var enabled = current.get(ENABLED);
        if (enabled != null && enabled.isJsonBoolean()) {
            request.add(ENABLED, enabled);
        }
    }

    private void shareWithProject(JsonObject current, JsonObject request) {
        final var allProjects = current == null ? null : current.get(ALL_PROJECTS);
        if (allProjects != null && allProjects.isJsonBoolean() && allProjects.asJsonBoolean().getValue()) {
            request.add(ALL_PROJECTS, JsonBoolean.TRUE);
            return;
        }
        final var names = new LinkedHashSet<String>();
        if (current != null) {
            names.addAll(DumpScope.stringsOf(current, PROJECTS));
        }
        names.add(options.project());
        final var projects = new JsonArray();
        for (final var name : names) {
            projects.add(new JsonString(name));
        }
        request.add(PROJECTS, projects);
    }

    private String send(Path root, Prepared entry) {
        final var item = entry.item();
        if (item.kind() != MirrorItem.Kind.FILE) {
            for (final var request : entry.requests()) {
                final var reply = connection.send(request);
                if (!Connection.isOk(reply)) {
                    return refusalOf(reply);
                }
            }
            return null;
        }
        try {
            Upload.writeFile(connection, options.project(), LocalTrees.resolve(root, item.relativePath()), item.name());
            return null;
        } catch (ClientException e) {
            if (e.exitCode() != ClientException.FAILED) {
                throw e;
            }
            return e.getMessage();
        }
    }

    private static String refusalOf(JsonObject reply) {
        final var code = Connection.errorCodeOf(reply);
        final var message = Connection.stringOf(reply, Connection.MESSAGE);
        return (code == null ? "" : code + " ") + (message == null ? "refused" : message);
    }
}
