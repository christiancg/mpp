import { describe, expect, test } from "vitest";
import { bytesText, nodeStatsLines, projectStatsLines } from "../../src/core/stats.js";

const SHOP = {
    name: "shop",
    collectionCount: 2,
    indexCount: 4,
    pageCount: 3,
    documentCount: 1201,
    sizeBytes: 2560,
    collections: [
        {
            name: "orders",
            indexCount: 3,
            indexes: ["status", "status,code", "sku"],
            uniqueIndexes: ["sku"],
            textIndexes: ["note"],
            pageCount: 2,
            documentCount: 1200,
            sizeBytes: 2048,
        },
        { name: "tags", indexCount: 0, indexes: [], pageCount: 1, documentCount: 1, sizeBytes: 512 },
    ],
    files: { entryCount: 1, sizeBytes: 12 },
    liveStreams: { open: 2, entrypoints: [{ name: "orderStatus", open: 2 }] },
};

const NODE = {
    memory: {
        heapUsedBytes: 26_230_680,
        heapMaxBytes: 6_442_450_944,
        userCacheBytes: 1536,
        cacheMaxBytes: 2_576_980_377,
        cachingDisabled: false,
        cacheUnlimited: false,
    },
    inDoubtTransactions: { count: 0, ids: [] },
    triggers: { enabled: true, fired: 128, failed: 1, dropped: 0, queued: 2 },
    schedules: { enabled: true, registered: 2, fired: 10, failed: 0, skipped: 1 },
    scripts: { running: 2, capacity: 64, refused: 0, waited: 7 },
    background: { indexQueued: 3, maintenanceQueued: 0 },
    liveStreams: { open: 40, capacity: 10_000, refused: 0 },
    totals: { userCount: 4, projectCount: 1, collectionCount: 2, indexCount: 4, documentCount: 1201, sizeBytes: 2560 },
};

describe("byte sizes", () => {
    test.each([
        [0, "0 B"],
        [1023, "1023 B"],
        [1024, "1.0 KiB"],
        [1536, "1.5 KiB"],
        [26_230_680, "25.0 MiB"],
        [6_442_450_944, "6.0 GiB"],
        [5 * 1024 ** 5, "5120.0 TiB"],
    ])("%d bytes read %s", (bytes, text) => {
        expect(bytesText(bytes)).toBe(text);
    });
});

describe("project stats", () => {
    test("a project reads its totals, files, live streams and one line per collection", () => {
        expect(projectStatsLines({ projects: [{ name: "other" }, SHOP] }, "shop")).toEqual([
            "2 collections, 4 indexes, 3 pages, 1,201 documents, 2.5 KiB",
            "Files: 1 entry, 12 B",
            "Live streams: 2 open (orderStatus 2)",
            "orders: 1,200 documents, 2 pages, 2.0 KiB, indexes status, status,code, sku (unique), note (text)",
            "tags: 1 document, 1 page, 512 B, no indexes",
        ]);
    });

    test("sections the caller may not see are left out, and singular counts read singular", () => {
        const bare = { name: "solo", collectionCount: 1, indexCount: 1, pageCount: 1, documentCount: 1, sizeBytes: 1 };
        expect(projectStatsLines({ projects: [bare] }, "solo")).toEqual([
            "1 collection, 1 index, 1 page, 1 document, 1 B",
        ]);
        expect(
            projectStatsLines(
                { projects: [{ ...bare, files: { entryCount: 3, sizeBytes: 0 }, liveStreams: { open: 0 } }] },
                "solo",
            ),
        ).toEqual(["1 collection, 1 index, 1 page, 1 document, 1 B", "Files: 3 entries, 0 B", "Live streams: 0 open"]);
    });

    test("a project missing from the reply has no stats", () => {
        expect(projectStatsLines({ projects: [SHOP] }, "SHOP")).toBeUndefined();
        expect(projectStatsLines({}, "shop")).toBeUndefined();
        expect(projectStatsLines({ projects: ["shop", null] }, "shop")).toBeUndefined();
    });
});

describe("node stats", () => {
    test("an admin reads every node-wide section", () => {
        expect(nodeStatsLines(NODE)).toEqual([
            "Totals: 4 users, 1 project, 2 collections, 4 indexes, 1,201 documents, 2.5 KiB",
            "Memory: heap 25.0 MiB of 6.0 GiB, cache 1.5 KiB of 2.4 GiB",
            "Triggers: 128 fired, 1 failed, 0 dropped, 2 queued",
            "Schedules: 2 registered, 10 fired, 0 failed, 1 skipped",
            "Scripts: 2 of 64 running, 0 refused, 7 waited",
            "Live streams: 40 of 10,000 open, 0 refused",
            "Background: 3 index updates, 0 maintenance tasks waiting",
            "In-doubt transactions: 0",
        ]);
    });

    test("anyone else reads only the totals of what they can see, without the user count", () => {
        const visible = { projectCount: 1, collectionCount: 2, indexCount: 4, documentCount: 1201, sizeBytes: 2560 };
        expect(nodeStatsLines({ totals: visible, projects: [SHOP] })).toEqual([
            "Totals: 1 project, 2 collections, 4 indexes, 1,201 documents, 2.5 KiB",
        ]);
    });

    test("switched-off caches, triggers and schedules say so", () => {
        const lines = nodeStatsLines({
            memory: { ...NODE.memory, cachingDisabled: true },
            triggers: { enabled: false },
            schedules: { enabled: false },
        });
        expect(lines).toEqual(["Memory: heap 25.0 MiB of 6.0 GiB, cache off", "Triggers: off", "Schedules: off"]);
        expect(nodeStatsLines({ memory: { ...NODE.memory, cacheUnlimited: true } })).toEqual([
            "Memory: heap 25.0 MiB of 6.0 GiB, cache 1.5 KiB of unlimited",
        ]);
        expect(nodeStatsLines({})).toEqual([]);
    });
});
