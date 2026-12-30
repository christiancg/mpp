import { describe, expect, test } from "vitest";
import { Project } from "../../src/index.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { responses } from "../support/protocol-fixtures.js";
import { RecordingChannel, recordingContext } from "../support/recording-channel.js";

function setup(reply: (request: JsonObject) => JsonObject = () => ({})) {
    const channel = new RecordingChannel();
    channel.replies = (request) => ({ type: request.type ?? null, status: "OK", ...reply(request) });
    return { channel, mounts: new Project(recordingContext(channel), "shop").staticMounts() };
}

function fixtureFrame(name: string): JsonObject {
    const fixture = responses().find((candidate) => candidate.name === name);
    return fixture?.body.frame as JsonObject;
}

describe("static mounts", () => {
    test("a save answers the version of the fixture reply", async () => {
        const { mounts } = setup(() => fixtureFrame("ok.save_static_mount"));
        expect(await mounts.save({ name: "site", pathPrefix: "/", directory: "/public" })).toEqual({ version: 1 });
    });

    test("a save sends only the fields given and answers version 0 when the reply has none", async () => {
        const { mounts, channel } = setup();
        expect(await mounts.save({ name: "site", pathPrefix: "/docs", directory: "/public" })).toEqual({ version: 0 });
        expect(channel.last()).toEqual({
            type: "SAVE_STATIC_MOUNT",
            project: "shop",
            name: "site",
            pathPrefix: "/docs",
            directory: "/public",
        });
    });

    test("a list decodes the fixture reply, nulls as missing", async () => {
        const frame = fixtureFrame("ok.list_static_mounts");
        const { mounts } = setup(() => frame);
        const [site] = await mounts.list();
        expect(site).toEqual({
            name: "site",
            pathPrefix: "/",
            directory: "/public",
            url: "/shop",
            indexFile: "index.html",
            fallbackFile: undefined,
            cacheControl: "no-cache",
            serveHidden: false,
            enabled: true,
            version: 1,
            definer: "admin",
            description: undefined,
            createdAt: 1795553577765,
            updatedAt: 1795553577765,
            updatedBy: undefined,
            disabledReason: undefined,
            raw: (frame.staticMounts as JsonObject[])[0],
        });
    });

    test("a list decodes every optional field and defaults a sparse row", async () => {
        const full = {
            name: "docs",
            pathPrefix: "/docs",
            directory: "/site/docs",
            indexFile: null,
            fallbackFile: "404.html",
            cacheControl: "max-age=60",
            serveHidden: true,
            enabled: false,
            definer: "alice",
            description: "Manuals",
            version: 4,
            createdAt: 10,
            updatedAt: 20,
            updatedBy: "bob",
            disabledReason: "definer deleted",
            url: "/shop/docs",
        };
        const sparse = { name: "bare" };
        const { mounts } = setup(() => ({ staticMounts: [full, sparse, "ignored"] }));
        const [decoded, empty, third] = await mounts.list();
        expect(decoded).toMatchObject({
            indexFile: undefined,
            fallbackFile: "404.html",
            cacheControl: "max-age=60",
            serveHidden: true,
            enabled: false,
            description: "Manuals",
            updatedBy: "bob",
            disabledReason: "definer deleted",
            url: "/shop/docs",
        });
        expect(empty).toEqual({
            name: "bare",
            pathPrefix: "",
            directory: "",
            url: "",
            indexFile: undefined,
            fallbackFile: undefined,
            cacheControl: "",
            serveHidden: false,
            enabled: true,
            version: 0,
            definer: undefined,
            description: undefined,
            createdAt: 0,
            updatedAt: 0,
            updatedBy: undefined,
            disabledReason: undefined,
            raw: sparse,
        });
        expect(third).toBeUndefined();
    });

    test("a delete names the mount and an empty list answers nothing", async () => {
        const { mounts, channel } = setup();
        await mounts.delete("site");
        expect(channel.last()).toEqual({ type: "DELETE_STATIC_MOUNT", project: "shop", name: "site" });
        expect(await mounts.list()).toEqual([]);
        expect(channel.operations).toEqual(["DELETE_STATIC_MOUNT", "LIST_STATIC_MOUNTS"]);
    });
});
