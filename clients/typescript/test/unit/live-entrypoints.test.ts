import { describe, expect, test } from "vitest";
import { Admin, EntrypointMethod, Project } from "../../src/index.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { RecordingChannel, recordingContext } from "../support/recording-channel.js";

function setup(reply: (request: JsonObject) => JsonObject) {
    const channel = new RecordingChannel();
    channel.replies = (request) => ({ type: request.type ?? null, status: "OK", ...reply(request) });
    const context = recordingContext(channel);
    return { channel, shop: new Project(context, "shop"), admin: new Admin(context) };
}

const byName = { name: "ping", method: EntrypointMethod.GET, path: "/ping", procedureName: "noop" } as const;

describe("live entrypoints", () => {
    test("a live entrypoint sends live and its streams close by entrypoint or for the whole project", async () => {
        const { shop, channel } = setup((request) =>
            request.type === "CLOSE_LIVE_STREAMS" ? { closedCount: request.entrypointName === undefined ? 5 : 2 } : {},
        );
        await shop.entrypoints().save({ ...byName, live: true });
        expect(channel.requests.at(-1)?.live).toBe(true);
        await shop.entrypoints().save(byName);
        expect(channel.requests.at(-1)).not.toHaveProperty("live");
        expect(await shop.entrypoints().closeLiveStreams("ping")).toBe(2);
        expect(channel.requests.at(-1)).toEqual({
            type: "CLOSE_LIVE_STREAMS",
            project: "shop",
            entrypointName: "ping",
        });
        expect(await shop.entrypoints().closeLiveStreams()).toBe(5);
        expect(channel.requests.at(-1)).toEqual({ type: "CLOSE_LIVE_STREAMS", project: "shop" });
    });

    test("a close reply without a count reads as 0", async () => {
        const { shop } = setup(() => ({}));
        expect(await shop.entrypoints().closeLiveStreams()).toBe(0);
    });

    test("the server-wide close sends no project", async () => {
        const { admin, channel } = setup(() => ({ closedCount: 3 }));
        expect(await admin.scriptRuns().closeLiveStreams()).toBe(3);
        expect(channel.requests.at(-1)).toEqual({ type: "CLOSE_LIVE_STREAMS" });
    });
});
