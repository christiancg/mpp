import { describe, expect, test } from "vitest";
import { Project, TriggerEvent } from "../../src/index.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { RecordingChannel, recordingContext } from "../support/recording-channel.js";

function ordersReplying(reply: (request: JsonObject) => JsonObject) {
    const channel = new RecordingChannel();
    channel.replies = (request) => ({ type: request.type ?? null, status: "OK", ...reply(request) });
    return new Project(recordingContext(channel), "shop").collection("orders");
}

describe("trigger replies", () => {
    test("triggers decode their descriptors and test results", async () => {
        const orders = ordersReplying((request) => {
            switch (request.type) {
                case "SAVE_TRIGGER":
                    return { version: 3, definer: "alice" };
                case "LIST_TRIGGERS":
                    return { triggers: [{ name: "audit", events: ["CREATED"], procedureName: "p", version: 2 }] };
                default:
                    return request.name === "guard"
                        ? {
                              decision: "reject",
                              document: null,
                              reason: "total missing",
                              logs: [],
                              logsTruncated: false,
                              stack: ["default (main:2:33)", "main"],
                          }
                        : {
                              decision: "accept",
                              document: { _id: "o-1" },
                              logs: ["hi"],
                              logsTruncated: true,
                              reason: null,
                              stack: null,
                          };
            }
        });
        expect(
            await orders.triggers().save({ name: "audit", procedureName: "p", events: [TriggerEvent.CREATED] }),
        ).toEqual({ version: 3, definer: "alice" });
        expect(await orders.triggers().list()).toEqual([
            {
                name: "audit",
                collection: undefined,
                events: ["CREATED"],
                procedureName: "p",
                timing: "after",
                mode: "document",
                timeoutMs: 0,
                enabled: true,
                version: 2,
                definer: undefined,
                raw: { name: "audit", events: ["CREATED"], procedureName: "p", version: 2 },
            },
        ]);
        expect(await orders.triggers().test("audit", TriggerEvent.CREATED, { _id: "o-1" })).toEqual({
            decision: "accept",
            document: { _id: "o-1" },
            logs: ["hi"],
            logsTruncated: true,
            reason: undefined,
            stack: [],
        });
        expect(await orders.triggers().test("guard", TriggerEvent.UPDATED, { _id: "o-2" })).toEqual({
            decision: "reject",
            document: undefined,
            logs: [],
            logsTruncated: false,
            reason: "total missing",
            stack: ["default (main:2:33)", "main"],
        });
        await expect(orders.triggers().save({ name: "a", procedureName: "p", events: [] })).rejects.toThrow(
            /at least one event/,
        );
    });

    test("defaults fill in for a sparse trigger reply", async () => {
        const orders = ordersReplying(() => ({}));
        expect(await orders.triggers().save({ name: "a", procedureName: "p", events: [TriggerEvent.DELETED] })).toEqual(
            {
                version: 0,
                definer: "",
            },
        );
        expect(await orders.triggers().test("a", TriggerEvent.DELETED, {})).toEqual({
            decision: "",
            document: undefined,
            logs: [],
            logsTruncated: false,
            reason: undefined,
            stack: [],
        });
    });
});
