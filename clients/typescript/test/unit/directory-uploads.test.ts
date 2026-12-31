import { mkdir, mkdtemp, rm, symlink, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { ConflictError, Project } from "../../src/index.js";
import { remoteRoot } from "../../src/internal/directory-upload.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { error, ok, RecordingChannel, recordingContext } from "../support/recording-channel.js";

const STAGING = /\/\.[^/]+\.upload-[A-Za-z0-9]{8}$/;

let local: string;

function setup(reply: (request: JsonObject) => JsonObject | undefined = () => undefined) {
    const channel = new RecordingChannel();
    channel.replies = (request) =>
        reply(request) ??
        (request.type === "MOVE_FILE"
            ? ok(request, { path: request.to as string, version: "5", movedCount: 1 })
            : ok(request));
    return { channel, files: new Project(recordingContext(channel), "shop").files() };
}

function field(request: JsonObject, name: string): string {
    const value = request[name];
    return typeof value === "string" ? value : JSON.stringify(value);
}

function summary(requests: readonly JsonObject[]): string[] {
    return requests.map((request) => {
        switch (request.type) {
            case "MAKE_DIRECTORY":
                return `MKDIR ${field(request, "path")} ${field(request, "createParents")}`;
            case "WRITE_FILE":
                return `WRITE ${field(request, "mode")} ${STAGING.test(request.path as string)}`;
            case "MOVE_FILE":
                return `MOVE ${field(request, "to")} ${field(request, "overwrite")}`;
            default:
                return `${field(request, "type")} ${field(request, "path")}`;
        }
    });
}

async function tree(files: Record<string, string>, directories: readonly string[] = []): Promise<void> {
    for (const directory of directories) {
        await mkdir(join(local, directory), { recursive: true });
    }
    for (const [path, content] of Object.entries(files)) {
        await mkdir(join(local, path, ".."), { recursive: true });
        await writeFile(join(local, path), content);
    }
}

function entry(path: string, kind = "FILE"): JsonObject {
    return { path, kind, sizeBytes: 0, version: "1", updatedAt: 1 };
}

beforeEach(async () => {
    local = await mkdtemp(join(tmpdir(), "mpp-upload-dir-"));
});

afterEach(async () => {
    await rm(local, { recursive: true, force: true });
});

describe("directory uploads", () => {
    test("directories are made first in path order, then every file is uploaded in path order", async () => {
        await tree({ "b.txt": "bee", "a/x.txt": "ex", "a-b.txt": "", "a/deep/y.txt": "why" }, ["empty", "a/hollow"]);
        const { channel, files } = setup();
        expect(await files.uploadDirectory(local, "/site")).toEqual({ uploadedCount: 4, deletedCount: 0 });
        expect(summary(channel.requests)).toEqual([
            "MKDIR /site true",
            "MKDIR /site/a true",
            "MKDIR /site/a/deep true",
            "MKDIR /site/a/hollow true",
            "MKDIR /site/empty true",
            "WRITE CREATE true",
            "MOVE /site/a-b.txt true",
            "WRITE CREATE true",
            "MOVE /site/a/deep/y.txt true",
            "WRITE CREATE true",
            "MOVE /site/a/x.txt true",
            "WRITE CREATE true",
            "MOVE /site/b.txt true",
        ]);
        const writes = channel.requests.filter((request) => request.type === "WRITE_FILE");
        expect(writes.map((request) => Buffer.from(request.content as string, "base64").toString())).toEqual([
            "",
            "why",
            "ex",
            "bee",
        ]);
        expect(writes[2]?.path).toMatch(/^\/site\/a\/\.x\.txt\.upload-/);
    });

    test("the remote directory is normalised and / is the project root", async () => {
        await tree({ "a.txt": "a" });
        const { channel, files } = setup();
        await files.uploadDirectory(local, "/");
        expect(summary(channel.requests)).toEqual(["MKDIR / true", "WRITE CREATE true", "MOVE /a.txt true"]);
        expect(remoteRoot("")).toBe("/");
        expect(remoteRoot("site/")).toBe("/site");
        expect(remoteRoot("//site//deep/")).toBe("/site/deep");
        expect(remoteRoot("a/./b/../c")).toBe("/a/c");
        expect(remoteRoot("/x/..")).toBe("/");
        expect(remoteRoot("./.")).toBe("/");
        expect(remoteRoot("..")).toBe("/..");
        expect(remoteRoot("a/../../b")).toBe("/../b");
        expect(remoteRoot("../../a")).toBe("/../../a");
    });

    test("deleteExtra matches the listed paths after a .. in the remote directory", async () => {
        await tree({ "keep.txt": "k" });
        const { channel, files } = setup((request) => {
            if (request.type === "LIST_FILES") {
                return ok(request, { entries: [entry("/site/keep.txt"), entry("/site/extra.txt")], next: null });
            }
            return request.type === "DELETE_FILE" ? ok(request, { deletedCount: 1 }) : undefined;
        });
        expect(await files.uploadDirectory(local, "/tmp/../site/.", { deleteExtra: true })).toEqual({
            uploadedCount: 1,
            deletedCount: 1,
        });
        expect(summary(channel.requests)).toEqual([
            "MKDIR /site true",
            "WRITE CREATE true",
            "MOVE /site/keep.txt true",
            "LIST_FILES /site",
            "DELETE_FILE /site/extra.txt",
        ]);
    });

    test("a local path that is not a directory is refused before any request", async () => {
        await tree({ "a.txt": "a" });
        const { channel, files } = setup();
        await expect(files.uploadDirectory(join(local, "a.txt"), "/site")).rejects.toBeInstanceOf(TypeError);
        await expect(files.uploadDirectory(join(local, "missing"), "/site")).rejects.toThrow("not a directory");
        expect(channel.requests).toEqual([]);
    });

    test("the first failure stops the upload", async () => {
        await tree({ "a.txt": "a", "b.txt": "b" });
        const { channel, files } = setup((request) =>
            request.type === "MOVE_FILE" ? error(request, "ERROR", "409-21") : undefined,
        );
        await expect(files.uploadDirectory(local, "/site", { deleteExtra: true })).rejects.toBeInstanceOf(
            ConflictError,
        );
        expect(summary(channel.requests)).toEqual([
            "MKDIR /site true",
            "WRITE CREATE true",
            "MOVE /site/a.txt true",
            `DELETE_FILE ${field(channel.requests[1] ?? {}, "path")}`,
        ]);
    });

    test("deleteExtra deletes only the top-most extras and sums what the server deleted", async () => {
        await tree({ "a/x.txt": "x", "keep.txt": "k" });
        const pages: JsonObject[] = [
            {
                entries: [
                    entry("/site/a", "DIRECTORY"),
                    entry("/site/a/stale.txt"),
                    entry("/site/a/x.txt"),
                    entry("/site/keep.txt"),
                    entry("/site/old/inner.txt"),
                ],
                next: "/site/old/inner.txt",
            },
            {
                entries: [
                    entry("/site/old", "DIRECTORY"),
                    entry("/site/old/deeper", "DIRECTORY"),
                    entry("/site/old/deeper/z.txt"),
                    entry("/site"),
                    entry("/elsewhere.txt"),
                    entry("/site/zz.txt"),
                ],
                next: null,
            },
        ];
        const counts: Record<string, number> = { "/site/a/stale.txt": 1, "/site/old": 4, "/site/zz.txt": 1 };
        const { channel, files } = setup((request) => {
            if (request.type === "LIST_FILES") {
                return ok(request, pages[request.after === undefined ? 0 : 1] ?? {});
            }
            return request.type === "DELETE_FILE"
                ? ok(request, { deletedCount: counts[request.path as string] ?? 0 })
                : undefined;
        });
        expect(await files.uploadDirectory(local, "site", { deleteExtra: true })).toEqual({
            uploadedCount: 2,
            deletedCount: 6,
        });
        const lists = channel.requests.filter((request) => request.type === "LIST_FILES");
        expect(lists.map((request) => [request.path, request.recursive, request.after])).toEqual([
            ["/site", true, undefined],
            ["/site", true, "/site/old/inner.txt"],
        ]);
        const deletes = channel.requests.filter((request) => request.type === "DELETE_FILE");
        expect(deletes.map((request) => [request.path, request.recursive])).toEqual([
            ["/site/a/stale.txt", false],
            ["/site/old", true],
            ["/site/zz.txt", false],
        ]);
        expect(channel.requests.indexOf(lists[0] ?? {})).toBeGreaterThan(
            channel.requests.findLastIndex((request) => request.type === "MOVE_FILE"),
        );
    });

    test.skipIf(process.platform === "win32")(
        "a link to a file is uploaded as that file and a link to a directory is skipped",
        async () => {
            await tree({ "real/data.txt": "data" });
            await symlink(join(local, "real"), join(local, "loop"));
            await symlink(join(local, "real", "data.txt"), join(local, "alias.txt"));
            await symlink(join(local, "nowhere"), join(local, "broken"));
            const { channel, files } = setup();
            expect(await files.uploadDirectory(local, "/s")).toEqual({ uploadedCount: 2, deletedCount: 0 });
            expect(summary(channel.requests)).toEqual([
                "MKDIR /s true",
                "MKDIR /s/real true",
                "WRITE CREATE true",
                "MOVE /s/alias.txt true",
                "WRITE CREATE true",
                "MOVE /s/real/data.txt true",
            ]);
            expect(Buffer.from(channel.requests[2]?.content as string, "base64").toString()).toBe("data");
        },
    );
});
