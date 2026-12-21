import { describe, expect, test } from "vitest";
import { closedMessage, liveDescription, liveStreamsIn } from "../../src/core/live-streams.js";

describe("live streams", () => {
    test("the project's counts are read per entrypoint", () => {
        const stats = {
            projects: [
                { name: "other", liveStreams: { open: 9, entrypoints: [{ name: "feed", open: 9 }] } },
                {
                    name: "shop",
                    liveStreams: {
                        open: 3,
                        entrypoints: [{ name: "orderLive", open: 2 }, { name: "cart" }, { open: 1 }, "junk"],
                    },
                },
            ],
        };
        const found = liveStreamsIn(stats, "shop");
        expect(found?.open).toBe(3);
        expect([...(found?.byEntrypoint ?? [])]).toEqual([
            ["orderLive", 2],
            ["cart", 0],
        ]);
    });

    test("a project without liveStreams, an unknown project and odd shapes give nothing", () => {
        expect(liveStreamsIn({ projects: [{ name: "shop" }] }, "shop")).toBeUndefined();
        expect(liveStreamsIn({ projects: [{ name: "shop", liveStreams: {} }] }, "other")).toBeUndefined();
        expect(liveStreamsIn({}, "shop")).toBeUndefined();
        expect(liveStreamsIn({ projects: [null, ["shop"]] }, "shop")).toBeUndefined();
        const empty = liveStreamsIn({ projects: [{ name: "shop", liveStreams: { open: "x" } }] }, "shop");
        expect(empty?.open).toBe(0);
        expect(empty?.byEntrypoint.size).toBe(0);
    });

    test("the description and the closed message", () => {
        expect(liveDescription(undefined)).toBe("live");
        expect(liveDescription(4)).toBe("live, 4 open");
        expect(closedMessage(0)).toBe("Closed 0 live streams.");
        expect(closedMessage(1)).toBe("Closed 1 live stream.");
        expect(closedMessage(2)).toBe("Closed 2 live streams.");
    });
});
