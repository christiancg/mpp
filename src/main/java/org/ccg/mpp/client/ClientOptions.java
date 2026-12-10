package org.ccg.mpp.client;

import java.util.List;
import java.util.Map;

public record ClientOptions(ClientMode mode, String host, int port, String user, String password, boolean tls,
        boolean insecure, boolean compress, List<String> commands, List<String> projects,
        List<CollectionRef> collections, int maxReplyBytes, Transfer transfer, boolean includeFiles, String localRoot,
        PushOptions push, TestOptions tests) {
    public static final String PASSWORD_ENV = "MPP_PASSWORD";
    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final String DEFAULT_USER = "admin";
    public static final String DEFAULT_TEST_PATH = "tests";

    public record Transfer(String source, String project, String target, boolean deleteExtra, boolean overwrite) {
    }

    public record PushOptions(String folder, String project, boolean withShared) {
    }

    public record TestOptions(List<String> paths, String project, List<String> namePatterns, String junit) {
    }

    public record CollectionRef(String project, String collection) {
        static CollectionRef parse(String item) {
            final var parts = item.split("\\.", -1);
            if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                throw usage("--collections takes project.collection items, got '" + item + "'");
            }
            return new CollectionRef(parts[0], parts[1]);
        }
    }

    public static ClientOptions parse(String[] args, Map<String, String> env) {
        final var builder = new ClientOptionsBuilder();
        var index = 0;
        while (index < args.length) {
            index = builder.accept(args, index);
        }
        return builder.build(env);
    }

    static ClientException usage(String message) {
        return new ClientException(message, ClientException.USAGE);
    }
}
