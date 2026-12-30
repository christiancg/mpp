package org.ccg.mpp.client;

import static org.ccg.mpp.client.ClientOptions.usage;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.ccg.mpp.config.ConfigKey;

final class ClientOptionsBuilder {
    private static final int MAX_PORT = 65_535;
    private static final Pattern PORT_DIGITS = Pattern.compile("\\d{1,5}");
    private static final Pattern BYTES_DIGITS = Pattern.compile("\\d{1,10}");
    private static final String MODES = "--shell, --exec, --dump, --restore, --health, --upload, --download, --push,"
            + " --test";

    private ClientMode mode;
    private String host = ClientOptions.DEFAULT_HOST;
    private int port = Integer.parseInt(ConfigKey.PORT.defaultValue());
    private String user = ClientOptions.DEFAULT_USER;
    private String password;
    private boolean tls;
    private boolean insecure;
    private boolean compress;
    private final List<String> requests = new ArrayList<>();
    private final LinkedHashSet<String> projects = new LinkedHashSet<>();
    private final LinkedHashSet<ClientOptions.CollectionRef> collections = new LinkedHashSet<>();
    private boolean projectsGiven;
    private boolean collectionsGiven;
    private int maxReplyBytes = Connection.MAX_REPLY_BYTES;
    private String source;
    private String project;
    private String target;
    private boolean deleteExtra;
    private boolean overwrite;
    private boolean noFiles;
    private String localRoot;
    private boolean withShared;
    private final List<String> testPaths = new ArrayList<>();
    private final List<String> namePatterns = new ArrayList<>();
    private String junit;

    int accept(String[] args, int index) {
        final var flag = args[index];
        switch (flag) {
            case "--push" -> {
                selectMode(ClientMode.PUSH);
                source = valueOf(args, index);
            }
            case "--with-shared" -> withShared = true;
            case "--test" -> {
                selectMode(ClientMode.TEST);
                var next = index + 1;
                while (next < args.length && !args[next].startsWith("--")) {
                    testPaths.add(args[next]);
                    next++;
                }
                return next;
            }
            case "--test-name-pattern" -> namePatterns.add(valueOf(args, index));
            case "--junit" -> junit = valueOf(args, index);
            case "--shell" -> selectMode(ClientMode.SHELL);
            case "--dump" -> selectMode(ClientMode.DUMP);
            case "--restore" -> selectMode(ClientMode.RESTORE);
            case "--health" -> selectMode(ClientMode.HEALTH);
            case "--mcp" -> selectMode(ClientMode.MCP);
            case "--local-root" -> localRoot = valueOf(args, index);
            case "--upload" -> {
                selectMode(ClientMode.UPLOAD);
                source = valueOf(args, index);
            }
            case "--download" -> {
                selectMode(ClientMode.DOWNLOAD);
                source = valueOf(args, index);
            }
            case "--project" -> project = valueOf(args, index);
            case "--to" -> target = valueOf(args, index);
            case "--delete-extra" -> deleteExtra = true;
            case "--overwrite" -> overwrite = true;
            case "--no-files" -> noFiles = true;
            case "--exec" -> {
                selectMode(ClientMode.EXEC);
                if (index + 1 < args.length && !args[index + 1].startsWith("--")) {
                    requests.add(args[index + 1]);
                    return index + 2;
                }
            }
            case "--tls" -> tls = true;
            case "--insecure" -> insecure = true;
            case "--compress" -> compress = true;
            case "--host" -> host = valueOf(args, index);
            case "--port" -> port = portOf(valueOf(args, index));
            case "--user" -> user = valueOf(args, index);
            case "--password" -> password = valueOf(args, index);
            case "--max-reply-bytes" -> maxReplyBytes = positiveBytesOf(valueOf(args, index));
            case "--projects" -> {
                projectsGiven = true;
                projects.addAll(itemsOf(flag, valueOf(args, index)));
            }
            case "--collections" -> {
                collectionsGiven = true;
                for (final var item : itemsOf(flag, valueOf(args, index))) {
                    collections.add(ClientOptions.CollectionRef.parse(item));
                }
            }
            default -> throw usage("unknown argument '" + flag + "'");
        }
        return takesValue(flag) ? index + 2 : index + 1;
    }

    private static boolean takesValue(String flag) {
        return switch (flag) {
            case "--host", "--port", "--user", "--password", "--projects", "--collections", "--max-reply-bytes",
                    "--upload", "--download", "--project", "--to", "--local-root", "--push", "--test-name-pattern",
                    "--junit" ->
                true;
            default -> false;
        };
    }

    private void selectMode(ClientMode selected) {
        final var repeatable = selected == ClientMode.EXEC || selected == ClientMode.TEST;
        if (mode != null && (mode != selected || !repeatable)) {
            throw usage("only one of " + MODES + " and --mcp may be given");
        }
        mode = selected;
    }

    private static String valueOf(String[] args, int index) {
        if (index + 1 >= args.length || args[index + 1].startsWith("--")) {
            throw usage(args[index] + " needs a value");
        }
        return args[index + 1];
    }

    private static int portOf(String value) {
        if (PORT_DIGITS.matcher(value).matches()) {
            final var parsed = Integer.parseInt(value);
            if (parsed >= 1 && parsed <= MAX_PORT) {
                return parsed;
            }
        }
        throw usage("--port must be a number between 1 and " + MAX_PORT + ", got '" + value + "'");
    }

    private static int positiveBytesOf(String value) {
        if (BYTES_DIGITS.matcher(value).matches()) {
            final var parsed = Long.parseLong(value);
            if (parsed > 0 && parsed <= Integer.MAX_VALUE) {
                return (int) parsed;
            }
        }
        throw usage("--max-reply-bytes must be a positive number of bytes, got '" + value + "'");
    }

    private static List<String> itemsOf(String flag, String value) {
        final var items = new ArrayList<String>();
        for (final var item : value.split(",", -1)) {
            if (item.isBlank()) {
                throw usage(flag + " has an empty item in '" + value + "'");
            }
            items.add(item.trim());
        }
        return items;
    }

    ClientOptions build(Map<String, String> env) {
        if (mode == null) {
            throw usage("one of " + MODES + " or --mcp is required");
        }
        if (insecure && !tls) {
            throw usage("--insecure only applies together with --tls");
        }
        if (projectsGiven && collectionsGiven) {
            throw usage("--projects and --collections cannot be combined");
        }
        if (mode != ClientMode.DUMP && (projectsGiven || collectionsGiven || compress || noFiles)) {
            throw usage("--projects, --collections, --compress and --no-files only apply to --dump");
        }
        if (localRoot != null && mode != ClientMode.MCP) {
            throw usage("--local-root only applies to --mcp");
        }
        final var resolvedPassword = password != null ? password : env.get(ClientOptions.PASSWORD_ENV);
        return new ClientOptions(mode, host, port, user, resolvedPassword, tls, insecure, compress,
                List.copyOf(requests), List.copyOf(projects), List.copyOf(collections), maxReplyBytes, transfer(),
                !noFiles, localRoot, push(), tests());
    }

    private ClientOptions.PushOptions push() {
        if (mode != ClientMode.PUSH) {
            if (withShared) {
                throw usage("--with-shared only applies to --push");
            }
            return null;
        }
        if (project == null) {
            throw usage("--push needs --project");
        }
        return new ClientOptions.PushOptions(source, project, withShared);
    }

    private ClientOptions.TestOptions tests() {
        if (mode != ClientMode.TEST) {
            if (!namePatterns.isEmpty() || junit != null) {
                throw usage("--test-name-pattern and --junit only apply to --test");
            }
            return null;
        }
        if (project == null) {
            throw usage("--test needs --project");
        }
        final var paths = testPaths.isEmpty() ? List.of(ClientOptions.DEFAULT_TEST_PATH) : List.copyOf(testPaths);
        return new ClientOptions.TestOptions(paths, project, List.copyOf(namePatterns), junit);
    }

    private ClientOptions.Transfer transfer() {
        final var transferring = mode == ClientMode.UPLOAD || mode == ClientMode.DOWNLOAD;
        if (!transferring) {
            final var projectApplies = mode == ClientMode.PUSH || mode == ClientMode.TEST;
            if (project != null && !projectApplies || target != null || deleteExtra || overwrite) {
                throw usage("--project, --to, --delete-extra and --overwrite only apply to --upload and --download,"
                        + " and --project to --push and --test");
            }
            return null;
        }
        if (project == null || target == null) {
            throw usage("--upload and --download need --project and --to");
        }
        if (deleteExtra && mode != ClientMode.UPLOAD) {
            throw usage("--delete-extra only applies to --upload");
        }
        if (overwrite && mode != ClientMode.DOWNLOAD) {
            throw usage("--overwrite only applies to --download");
        }
        return new ClientOptions.Transfer(source, project, target, deleteExtra, overwrite);
    }
}
