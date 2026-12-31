package org.ccg.mpp.client.mcp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.Download;
import org.ccg.mpp.client.StagedWrite;
import org.ccg.mpp.client.Upload;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.io.LocalTrees;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.utils.FilePathGrammar;

final class LocalFileTools {
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final String LOCAL_PATH = "localPath";
    private static final String PROJECT = "project";
    private static final String REMOTE_PATH = "remotePath";
    private static final String OVERWRITE = "overwrite";

    private final McpSession session;
    private final LocalRoot root;

    LocalFileTools(McpSession session, LocalRoot root) {
        this.session = session;
        this.root = root;
    }

    JsonObject call(String name, JsonObject arguments) {
        try {
            return switch (name) {
                case "upload_directory" -> uploadDirectory(arguments);
                case "download_directory" -> downloadDirectory(arguments);
                case "upload_file" -> uploadFile(arguments);
                case "download_file" -> downloadFile(arguments);
                case "session_info" -> sessionInfo();
                default -> throw McpError.invalidParams("Unknown tool: " + name);
            };
        } catch (ClientException e) {
            return ToolResults.failure(e.getMessage());
        }
    }

    private JsonObject uploadDirectory(JsonObject arguments) {
        final var shown = ToolArguments.string(arguments, LOCAL_PATH);
        final var local = root.resolve(shown);
        if (!LocalTrees.isFolder(local)) {
            throw failure("'" + shown + "' is not a local directory");
        }
        requireTreeInside(local);
        final var transfer = new ClientOptions.Transfer(local.toString(), ToolArguments.string(arguments, PROJECT),
                ToolArguments.string(arguments, REMOTE_PATH), ToolArguments.flag(arguments, "deleteExtra"), false);
        return summarised(report -> session.run(connection -> new Upload(connection, transfer, report).run()));
    }

    private JsonObject downloadDirectory(JsonObject arguments) {
        final var local = root.resolve(ToolArguments.string(arguments, LOCAL_PATH));
        final var transfer = new ClientOptions.Transfer(ToolArguments.string(arguments, REMOTE_PATH),
                ToolArguments.string(arguments, PROJECT), local.toString(), false,
                ToolArguments.flag(arguments, OVERWRITE));
        return summarised(report -> session.run(connection -> new Download(connection, transfer, report).run()));
    }

    private JsonObject uploadFile(JsonObject arguments) {
        final var shown = ToolArguments.string(arguments, LOCAL_PATH);
        final var local = root.resolve(shown);
        if (!LocalTrees.exists(local) || LocalTrees.isFolder(local)) {
            throw failure("'" + shown + "' is not a local file");
        }
        final var project = ToolArguments.string(arguments, PROJECT);
        final var remote = remotePathOf(ToolArguments.string(arguments, REMOTE_PATH));
        final long bytes = session.run(connection -> copy(connection, local, project, remote));
        return ToolResults.success("uploaded " + local + " (" + bytes + " bytes) to " + project + ":" + remote);
    }

    private JsonObject downloadFile(JsonObject arguments) {
        final var local = root.resolve(ToolArguments.string(arguments, LOCAL_PATH));
        final var project = ToolArguments.string(arguments, PROJECT);
        final var remote = ToolArguments.string(arguments, REMOTE_PATH);
        final var transfer = new ClientOptions.Transfer(remote, project, local.toString(), false,
                ToolArguments.flag(arguments, OVERWRITE));
        final long bytes = session.run(connection -> new Download(connection, transfer,
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8))
                .downloadFile(remote, local));
        return ToolResults.success("downloaded " + project + ":" + remote + " (" + bytes + " bytes) to " + local);
    }

    private JsonObject sessionInfo() {
        final var options = session.options();
        final var info = new JsonObject();
        info.add("host", options.host());
        info.addProperty("port", options.port());
        info.add("username", options.user());
        info.addProperty("admin", session.isAdmin());
        info.addProperty("tlsEnabled", options.tls());
        info.addProperty("transactionOpen", session.transactionOpen());
        info.add("localRoot", root.describe());
        return ToolResults.success(eJson.toJson(info));
    }

    private void requireTreeInside(Path local) {
        final LocalTrees.Tree tree;
        try {
            tree = LocalTrees.walk(local);
        } catch (IOException e) {
            throw failure("cannot read the directory '" + local + "': " + e.getMessage());
        }
        for (final var relative : tree.files()) {
            root.requireInside(LocalTrees.resolve(local, relative), relative);
        }
    }

    private static long copy(Connection connection, Path local, String project, String remote) {
        final var write = new StagedWrite(project, remote, connection::sendOk);
        try (var content = LocalTrees.open(local)) {
            return write.copy(content);
        } catch (IOException e) {
            abandonQuietly(write);
            throw failure("cannot read '" + local + "': " + e.getMessage());
        } catch (ClientException e) {
            abandonQuietly(write);
            throw e;
        }
    }

    private static void abandonQuietly(StagedWrite write) {
        try {
            write.abandon();
        } catch (IOException | ClientException ignored) {
        }
    }

    private static String remotePathOf(String remote) {
        try {
            return FilePathGrammar.normalized(remote);
        } catch (IllegalArgumentException e) {
            throw failure("'" + remote + "' is not a valid file path: " + e.getMessage());
        }
    }

    private interface Reporting {
        void runWith(PrintStream report);
    }

    private static JsonObject summarised(Reporting work) {
        final var captured = new ByteArrayOutputStream();
        work.runWith(new PrintStream(captured, true, StandardCharsets.UTF_8));
        return ToolResults.success(captured.toString(StandardCharsets.UTF_8).strip());
    }

    private static ClientException failure(String message) {
        return new ClientException(message, ClientException.FAILED);
    }
}
