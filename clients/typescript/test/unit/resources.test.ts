import { describe, expect, test } from "vitest";
import {
    GeoPoint,
    isConfigResource,
    isSecretResource,
    isServiceResource,
    LocalDateTime,
    MappingError,
    Project,
    ResourceKind,
    UnavailableError,
    type ResourceInfo,
} from "../../src/index.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { responses } from "../support/protocol-fixtures.js";
import { error, RecordingChannel, recordingContext } from "../support/recording-channel.js";

function setup(reply: (request: JsonObject) => JsonObject = () => ({})) {
    const channel = new RecordingChannel();
    channel.replies = (request) => ({ type: request.type ?? null, status: "OK", ...reply(request) });
    return { channel, resources: new Project(recordingContext(channel), "shop").resources() };
}

function fixtureFrame(name: string): JsonObject {
    const fixture = responses().find((candidate) => candidate.name === name);
    return fixture?.body.frame as JsonObject;
}

const COMMON = {
    description: undefined,
    enabled: true,
    version: 0,
    createdAt: 0,
    updatedAt: 0,
    updatedBy: undefined,
    disabledReason: undefined,
};

describe("resource saves", () => {
    test("a save answers the version of the fixture reply", async () => {
        const { resources } = setup(() => fixtureFrame("ok.save_resource"));
        expect(await resources.save({ name: "flags", kind: ResourceKind.CONFIG, value: true })).toEqual({
            version: 1,
        });
    });

    test("a save sends only the fields given and answers version 0 when the reply has none", async () => {
        const { resources, channel } = setup();
        expect(await resources.save({ name: "flags", kind: "config", value: null })).toEqual({ version: 0 });
        expect(channel.last()).toEqual({
            type: "SAVE_RESOURCE",
            projectName: "shop",
            name: "flags",
            kind: "config",
            value: null,
        });
        await resources.save({ name: "stripeKey", kind: "secret", description: "rotated", enabled: false });
        expect(channel.last()).toEqual({
            type: "SAVE_RESOURCE",
            projectName: "shop",
            name: "stripeKey",
            kind: "secret",
            description: "rotated",
            enabled: false,
        });
        await resources.save({ name: "pgPool", kind: "service", source: "export const one = 1;" });
        expect(channel.last()).toEqual({
            type: "SAVE_RESOURCE",
            projectName: "shop",
            name: "pgPool",
            kind: "service",
            source: "export const one = 1;",
        });
        await resources.save({ name: "pgPool", kind: "service", source: "", options: { callTimeoutMs: 10 } });
        expect(channel.last().options).toEqual({ callTimeoutMs: 10 });
        await resources.save({ name: "pgPool", kind: "service", source: "", options: {} });
        expect(channel.last().options).toEqual({});
        expect(channel.operations).toEqual(Array(5).fill("SAVE_RESOURCE"));
    });

    test("a value carries custom values in their wire form", async () => {
        const { resources, channel } = setup();
        await resources.save({
            name: "office",
            kind: "config",
            value: { at: GeoPoint.of(1, 2), opened: LocalDateTime.of(2024, 1, 1, 10, 0) },
        });
        expect(channel.last().value).toEqual({ at: "#geo(1,2)", opened: "#datetime(2024-01-01T10:00)" });
        await resources.save({ name: "token", kind: "secret", value: { user: "u", password: "p" } });
        expect(channel.last().value).toEqual({ user: "u", password: "p" });
    });

    test("a value with no JSON form is refused before sending", async () => {
        const { resources, channel } = setup();
        const save = resources.save({ name: "flags", kind: "config", value: "#geo(1,2)" });
        await expect(save).rejects.toBeInstanceOf(MappingError);
        await expect(save).rejects.toThrow("field 'value' looks like a custom value");
        expect(channel.requests).toEqual([]);
    });
});

describe("resource listings", () => {
    test("a list decodes the fixture reply, nulls as missing", async () => {
        const frame = fixtureFrame("ok.list_resources");
        const rows = frame.resources as JsonObject[];
        const { resources } = setup(() => frame);
        const [secret, service, ...others] = await resources.list();
        expect(others).toEqual([]);
        const stamps = { createdAt: 1765000000000, updatedAt: 1765000000000, updatedBy: "alice" };
        expect(secret).toEqual({
            ...COMMON,
            ...stamps,
            name: "stripeKey",
            kind: "secret",
            version: 1,
            hasValue: true,
            raw: rows[0],
        });
        expect(service).toEqual({
            ...COMMON,
            ...stamps,
            name: "pgPool",
            kind: "service",
            description: "Postgres pool",
            version: 2,
            options: { callTimeoutMs: 5000 },
            exports: ["query"],
            definer: "alice",
            source: undefined,
            instance: { state: "stopped", startedAt: undefined, pendingCalls: 0, lastError: undefined },
            raw: rows[1],
        });
    });

    test("a list decodes every field of each kind and defaults sparse rows", async () => {
        const config = {
            name: "flags",
            kind: "config",
            description: "Feature flags",
            enabled: false,
            version: 3,
            createdAt: 10,
            updatedAt: 20,
            updatedBy: "bob",
            disabledReason: "why not",
            value: { beta: true, opened: "#datetime(2024-01-01T10:00)" },
        };
        const service = {
            name: "pgPool",
            kind: "service",
            options: { idleTimeoutMs: 1, callTimeoutMs: 2, maxPendingCalls: 3 },
            exports: ["query", "close"],
            definer: "alice",
            source: "export function query() {}",
            instance: { state: "failed", startedAt: 30, pendingCalls: 4, lastError: "boom" },
        };
        const rows = [
            config,
            service,
            { name: "bareConfig", kind: "config" },
            { name: "bareSecret", kind: "secret" },
            { name: "bareService", kind: "service", options: "odd", instance: [] },
            { name: "kindless" },
            "ignored",
        ];
        const { resources, channel } = setup(() => ({ resources: rows }));
        const listed: ResourceInfo[] = await resources.list({ names: ["flags", "pgPool"], includeValues: true });
        expect(channel.last()).toEqual({
            type: "LIST_RESOURCES",
            projectName: "shop",
            names: ["flags", "pgPool"],
            includeValues: true,
        });
        const [fullConfig, fullService, bareConfig, bareSecret, bareService, kindless, ...others] = listed;
        expect(others).toEqual([]);
        expect(kindless).toEqual({ ...COMMON, name: "kindless", kind: "", raw: rows[5] });
        expect(fullConfig).toEqual({
            ...config,
            value: { beta: true, opened: LocalDateTime.of(2024, 1, 1, 10, 0) },
            raw: { ...config, value: { beta: true, opened: LocalDateTime.of(2024, 1, 1, 10, 0) } },
        });
        expect(fullService).toEqual({ ...COMMON, ...service, raw: service });
        expect(bareConfig).toEqual({ ...COMMON, name: "bareConfig", kind: "config", value: undefined, raw: rows[2] });
        expect(bareSecret).toEqual({ ...COMMON, name: "bareSecret", kind: "secret", hasValue: false, raw: rows[3] });
        expect(bareService).toEqual({
            ...COMMON,
            name: "bareService",
            kind: "service",
            options: {},
            exports: [],
            definer: undefined,
            source: undefined,
            instance: undefined,
            raw: rows[4],
        });
    });

    test("a row of a kind this client does not know keeps its kind and common fields", async () => {
        const future = {
            name: "limiter",
            kind: "rateLimiter",
            description: "per user",
            enabled: false,
            version: 5,
            createdAt: 10,
            updatedAt: 20,
            updatedBy: "bob",
            disabledReason: "definer deleted",
            perMinute: 60,
        };
        const { resources } = setup(() => ({ resources: [future] }));
        const [limiter, ...others]: ResourceInfo[] = await resources.list();
        expect(others).toEqual([]);
        expect(limiter).toEqual({
            name: "limiter",
            kind: "rateLimiter",
            description: "per user",
            enabled: false,
            version: 5,
            createdAt: 10,
            updatedAt: 20,
            updatedBy: "bob",
            disabledReason: "definer deleted",
            raw: future,
        });
        expect(limiter?.raw.perMinute).toBe(60);
    });

    test("the guards tell each known kind apart and answer false for every other kind", async () => {
        const frame = fixtureFrame("ok.list_resources");
        const rows = [
            { name: "flags", kind: "config", value: 1 },
            ...(frame.resources as JsonObject[]),
            { name: "x", kind: "cache" },
        ];
        const { resources } = setup(() => ({ resources: rows }));
        const listed = await resources.list();
        const guards = [isConfigResource, isSecretResource, isServiceResource];
        expect(listed.map((resource) => guards.map((guard) => guard(resource)))).toEqual([
            [true, false, false],
            [false, true, false],
            [false, false, true],
            [false, false, false],
        ]);
        const described = listed.map((resource) => {
            if (isConfigResource(resource)) {
                return `${resource.name}=${JSON.stringify(resource.value)}`;
            }
            if (isSecretResource(resource)) {
                return `${resource.name} sealed ${resource.hasValue}`;
            }
            if (isServiceResource(resource)) {
                return `${resource.name} ${resource.instance?.state ?? "unknown"} ${resource.exports.join(",")}`;
            }
            return `${resource.name} is a ${resource.kind}`;
        });
        expect(described).toEqual(["flags=1", "stripeKey sealed true", "pgPool stopped query", "x is a cache"]);
    });
});

describe("resource deletes and refusals", () => {
    test("a delete names the resource and an empty list answers nothing", async () => {
        const { resources, channel } = setup();
        await resources.delete("pgPool");
        expect(channel.last()).toEqual({ type: "DELETE_RESOURCE", projectName: "shop", name: "pgPool" });
        expect(await resources.list()).toEqual([]);
        expect(channel.last()).toEqual({ type: "LIST_RESOURCES", projectName: "shop" });
        expect(channel.operations).toEqual(["DELETE_RESOURCE", "LIST_RESOURCES"]);
    });

    test("a refusal surfaces as the server's error code, and a full node as unavailable", async () => {
        const channel = new RecordingChannel();
        channel.replies = (request) =>
            request.type === "DELETE_RESOURCE"
                ? error(request, "NOT_FOUND", "404-16")
                : error(request, "ERROR", "503-24");
        const resources = new Project(recordingContext(channel), "shop").resources();
        await expect(resources.delete("gone")).rejects.toMatchObject({ rawCode: "404-16" });
        await expect(resources.list()).rejects.toBeInstanceOf(UnavailableError);
    });
});
