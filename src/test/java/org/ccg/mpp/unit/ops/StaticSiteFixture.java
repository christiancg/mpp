package org.ccg.mpp.unit.ops;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.data.FileWriteMode;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.http.HttpRequest;
import org.ccg.mpp.http.HttpRequestHead;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.EntrypointOperationHelper;
import org.ccg.mpp.ops.HttpSiteDispatcher;
import org.ccg.mpp.ops.StaticMountOperationHelper;
import org.ccg.mpp.ops.entrypoint.EntrypointRouter;
import org.ccg.mpp.ops.files.FileOperationHelper;
import org.ccg.mpp.ops.req.InlineProcedure;
import org.ccg.mpp.ops.req.SaveEntrypointRequest;
import org.ccg.mpp.ops.req.SaveStaticMountRequest;
import org.ccg.mpp.ops.req.WriteFileRequest;
import org.ccg.mpp.ops.site.MountTable;
import org.ccg.mpp.test.TestGlobals;

final class StaticSiteFixture {
    static final String ADMIN = "site_admin";
    static final String READER = "site_reader";
    static final String PROJECT = TestGlobals.PROJECT;
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final FileSystem fs = IocContainer.get(FileSystem.class);

    private StaticSiteFixture() {
    }

    record Reply(HttpResponse response, byte[] body) {
        int status() {
            return response.status();
        }

        String header(String name) {
            return response.header(name);
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    static void createUsers() throws Exception {
        AdminOperationHelper
                .saveUserEntry(new AdminUserEntry(ADMIN, "h", true, Set.of(), new HashMap<>(), new HashMap<>()));
        grantReader(PermissionLevel.READ);
    }

    static void grantReader(PermissionLevel level) throws Exception {
        final var projects = new HashMap<String, PermissionLevel>();
        if (level != null) {
            projects.put(PROJECT, level);
        }
        AdminOperationHelper.saveUserEntry(new AdminUserEntry(READER, "h", false, Set.of(), projects, new HashMap<>()));
    }

    static void clearDefinitions() throws Exception {
        for (final var name : fs.metadataFiles().listStaticMountNames(PROJECT)) {
            fs.metadataFiles().deleteStaticMount(PROJECT, name);
            cache.removeStaticMount(PROJECT, name);
        }
        for (final var name : fs.metadataFiles().listEntrypointNames(PROJECT)) {
            fs.metadataFiles().deleteEntrypoint(PROJECT, name);
        }
        cache.removeEntrypointsForProject(PROJECT);
        IocContainer.get(MountTable.class).reload(PROJECT);
        IocContainer.get(EntrypointRouter.class).reload(PROJECT);
    }

    static void write(String path, byte[] content) {
        final var request = new WriteFileRequest(PROJECT);
        request.setPath(path);
        request.setRawContent(content);
        request.setMode(FileWriteMode.REPLACE);
        FileOperationHelper.process(request);
    }

    static void write(String path, String text) {
        write(path, text.getBytes(StandardCharsets.UTF_8));
    }

    static void mount(String name, String prefix, String folder, String definer,
            Consumer<SaveStaticMountRequest> configure) {
        final var request = new SaveStaticMountRequest(PROJECT, name, prefix, folder);
        configure.accept(request);
        StaticMountOperationHelper.process(request, definer);
    }

    static void mount(String name, String prefix, String folder) {
        mount(name, prefix, folder, ADMIN, _ -> {
        });
    }

    static void expose(String name, String method, String path, String script) throws Exception {
        final var request = new SaveEntrypointRequest(PROJECT, name, method, path);
        request.setProcedure(new InlineProcedure(name + "Proc", script));
        EntrypointOperationHelper.executeSave(request, ADMIN);
    }

    static Reply call(String requestLine, Map<String, String> headers, byte[] body) throws IOException {
        final var text = new StringBuilder(requestLine).append(" HTTP/1.1\r\n");
        headers.forEach((name, value) -> text.append(name).append(": ").append(value).append("\r\n"));
        text.append("\r\n");
        final var head = HttpRequestHead
                .read(new ByteArrayInputStream(text.toString().getBytes(StandardCharsets.ISO_8859_1)), 8192);
        final var response = HttpSiteDispatcher.handle(new HttpRequest(head, "127.0.0.1", body.length, () -> body));
        return new Reply(response, bodyOf(response));
    }

    static Reply call(String requestLine, Map<String, String> headers) throws IOException {
        return call(requestLine, headers, new byte[0]);
    }

    static Reply call(String requestLine) throws IOException {
        return call(requestLine, Map.of());
    }

    static byte[] bodyOf(HttpResponse response) throws IOException {
        if (response.stream() == null) {
            return response.body();
        }
        final var out = new ByteArrayOutputStream();
        response.stream().writeTo(out);
        return out.toByteArray();
    }
}
