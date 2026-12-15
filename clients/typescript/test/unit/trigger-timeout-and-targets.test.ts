import { describe, expect, test } from "vitest";
import { MiddlewarePhase, MiddlewareTarget, Project, TriggerEvent } from "../../src/index.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { responses } from "../support/protocol-fixtures.js";
import { RecordingChannel, recordingContext } from "../support/recording-channel.js";

function frame(name: string): JsonObject {
    const fixture = responses().find((candidate) => candidate.name === name);
    if (fixture === undefined) {
        throw new Error(`no fixture ${name}`);
    }
    return fixture.body.frame as JsonObject;
}

function setup(reply: (request: JsonObject) => JsonObject) {
    const channel = new RecordingChannel();
    channel.replies = (request) => ({ type: request.type ?? null, status: "OK", ...reply(request) });
    const shop = new Project(recordingContext(channel), "shop");
    return { channel, shop, orders: shop.collection("orders") };
}

const adminOnly = { name: "adminOnly", phase: MiddlewarePhase.INGRESS, procedureName: "requireSession" } as const;

describe("trigger timeouts", () => {
    test("a trigger sends its timeoutMs only when set", async () => {
        const { channel, orders } = setup(() => ({}));
        const notify = { name: "notify", procedureName: "sendReceipt", events: [TriggerEvent.CREATED] };
        await orders.triggers().save({ ...notify, timeoutMs: 15000 });
        expect(channel.requests.at(-1)?.timeoutMs).toBe(15000);
        await orders.triggers().save(notify);
        expect(channel.requests.at(-1)).not.toHaveProperty("timeoutMs");
    });

    test("a listed trigger decodes its timeoutMs", async () => {
        const { orders } = setup(() => frame("ok.list_triggers_timeout"));
        expect((await orders.triggers().list())[0]?.timeoutMs).toBe(15000);
        const plain = setup(() => frame("ok.list_triggers"));
        expect((await plain.orders.triggers().list())[0]?.timeoutMs).toBe(0);
    });
});

describe("middleware targets", () => {
    test("targets are sent in the match and in an exclude rule", async () => {
        const { channel, shop } = setup(() => ({}));
        await shop.middlewares().save({
            ...adminOnly,
            match: {
                targets: [MiddlewareTarget.ENTRYPOINT, MiddlewareTarget.UNROUTED],
                exclude: [{ targets: [MiddlewareTarget.FILE] }],
            },
        });
        expect(channel.requests.at(-1)?.match).toEqual({
            targets: ["ENTRYPOINT", "UNROUTED"],
            exclude: [{ targets: ["FILE"] }],
        });
    });

    test("unset targets are left out", async () => {
        const { channel, shop } = setup(() => ({}));
        await shop.middlewares().save({
            ...adminOnly,
            match: { pathPrefix: "/admin", exclude: [{ entrypoints: ["login"] }] },
        });
        expect(channel.requests.at(-1)?.match).toEqual({ pathPrefix: "/admin", exclude: [{ entrypoints: ["login"] }] });
    });

    test("a listed middleware decodes its targets", async () => {
        const { shop } = setup(() => frame("ok.list_middlewares_targets"));
        const [listed] = await shop.middlewares().list();
        expect(listed?.match).toEqual({
            targets: ["FILE"],
            pathPrefix: "/admin",
            exclude: [{ targets: ["FILE", "UNROUTED"], pathPrefix: "/admin/public" }],
        });
    });
});
