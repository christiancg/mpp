import { describe, expect, test } from "vitest";
import { MappingError, Project, type ProjectQuotaChanges, type ProjectQuotas } from "../../src/index.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { responses } from "../support/protocol-fixtures.js";
import { RecordingChannel, recordingContext } from "../support/recording-channel.js";

function setup(reply: (request: JsonObject) => JsonObject) {
    const channel = new RecordingChannel();
    channel.replies = (request) => ({ type: request.type ?? null, status: "OK", ...reply(request) });
    return { channel, shop: new Project(recordingContext(channel), "shop") };
}

describe("project quotas", () => {
    test("create sends quotas only when some are named", async () => {
        const { shop, channel } = setup(() => ({}));
        await shop.create();
        await shop.create({});
        await shop.create({ services: undefined } as unknown as ProjectQuotas);
        expect(channel.requests.map((request) => request.quotas)).toEqual([undefined, undefined, undefined]);
        expect(channel.requests.at(-1)).toEqual({ type: "CREATE_PROJECT", projectName: "shop" });
        await shop.create({ collections: 0, fileBytes: 5 });
        expect(channel.requests.at(-1)).toEqual({
            type: "CREATE_PROJECT",
            projectName: "shop",
            quotas: { collections: 0, fileBytes: 5 },
        });
    });

    test("setQuotas sends overrides and resets, and decodes the effective quotas", async () => {
        const fixture = responses().find((candidate) => candidate.name === "ok.set_project_quotas");
        const frame = fixture?.body.frame as JsonObject;
        const { shop, channel } = setup(() => frame);
        expect(
            await shop.setQuotas({
                services: 8,
                dataBytes: null,
                liveStreams: undefined,
            } as unknown as ProjectQuotaChanges),
        ).toEqual({
            services: { limit: 8, unlimited: false, overridden: true },
            dataBytes: { limit: 0, unlimited: true, overridden: false },
        });
        expect(channel.requests.at(-1)).toEqual({
            type: "SET_PROJECT_QUOTAS",
            projectName: "shop",
            quotas: { services: 8, dataBytes: null },
        });
    });

    test("a reply without quotas or with malformed entries decodes what it can", async () => {
        const { shop } = setup((request) =>
            request.quotas === undefined ? {} : { quotas: { services: 3, collections: {}, procedures: null } },
        );
        expect(await shop.setQuotas({ services: 1 })).toEqual({
            collections: { limit: 0, unlimited: false, overridden: false },
        });
        const bare = setup(() => ({}));
        expect(await bare.shop.setQuotas({ services: 1 })).toEqual({});
    });

    test("a quota that is not a finite number is refused before sending", async () => {
        const { shop, channel } = setup(() => ({}));
        await expect(shop.setQuotas({ dataBytes: Number.POSITIVE_INFINITY })).rejects.toBeInstanceOf(MappingError);
        await expect(shop.create({ dataBytes: 2 ** 60 })).rejects.toThrow(/quotas\.dataBytes/);
        expect(channel.requests).toEqual([]);
    });
});
