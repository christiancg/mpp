package io.github.christiancg.mpp.client;

import io.github.christiancg.mpp.client.files.FileListOptions;
import io.github.christiancg.mpp.client.files.FileWriteMode;
import io.github.christiancg.mpp.client.files.FileWriteOptions;
import io.github.christiancg.mpp.client.files.StaticMountDefinition;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Consumer;

final class WireFixtureFileCases {
    private WireFixtureFileCases() {
    }

    static void add(Map<String, Consumer<Recorder>> cases) {
        cases.put("files.write_file",
                r -> r.shop.files().write("/public/index.html", "<h1>hi</h1>".getBytes(StandardCharsets.UTF_8)));
        cases.put("files.write_file_text", r -> r.shop.files().writeText("/logs/app.log", "started\n",
                FileWriteOptions.builder().mode(FileWriteMode.APPEND).build()));
        cases.put("files.write_file_conditional",
                r -> r.shop.files().write("/config.json", "{}".getBytes(StandardCharsets.UTF_8),
                        FileWriteOptions.builder().mode(FileWriteMode.CREATE).createParents(false).ifAbsent().build()));
        cases.put("files.read_file", r -> r.shop.files().readRange("/public/index.html", 0, 1_048_576));
        cases.put("files.read_file_text", r -> r.shop.files().readTextRange("/logs/app.log", 8, 4096));
        cases.put("files.stat_file", r -> r.shop.files().stat("/public/index.html"));
        cases.put("files.list_files",
                r -> r.shop.files().list("/public",
                        FileListOptions.builder().recursive(true).pageSize(1000).after("/public/app.js").build())
                        .forEach(info -> {
                        }));
        cases.put("files.delete_file", r -> r.shop.files().delete("/public", true));
        cases.put("files.move_file", r -> r.shop.files().move("/public", "/www"));
        cases.put("files.make_directory", r -> r.shop.files().makeDirectory("/assets/img"));
        staticMounts(cases);
    }

    private static void staticMounts(Map<String, Consumer<Recorder>> cases) {
        cases.put("files.save_static_mount",
                r -> r.shop.staticMounts()
                        .save(StaticMountDefinition.builder("site", "/", "/public").indexFile("index.html")
                                .fallbackFile("index.html").cacheControl("no-cache").serveHidden(false)
                                .description("The storefront").enabled(true).ifVersion(3).build()));
        cases.put("files.save_static_mount_no_index", r -> r.shop.staticMounts()
                .save(StaticMountDefinition.builder("downloads", "/downloads", "/files").noIndexFile().build()));
        cases.put("files.delete_static_mount", r -> r.shop.staticMounts().delete("site"));
        cases.put("files.list_static_mounts", r -> r.shop.staticMounts().list());
    }
}
