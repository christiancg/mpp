import { describe, expect, test } from "vitest";
import { SharedModules, type SharedModuleDefinition } from "../../src/index.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { responses } from "../support/protocol-fixtures.js";
import { error, RecordingChannel, recordingContext } from "../support/recording-channel.js";

function setup(reply: (request: JsonObject) => JsonObject = () => ({})) {
    const channel = new RecordingChannel();
    channel.replies = (request) => ({ type: request.type ?? null, status: "OK", ...reply(request) });
    return { channel, modules: new SharedModules(recordingContext(channel)) };
}

function fixtureFrame(name: string): JsonObject {
    const fixture = responses().find((candidate) => candidate.name === name);
    return fixture?.body.frame as JsonObject;
}

describe("shared modules", () => {
    test("a save answers the version of the fixture reply", async () => {
        const { modules } = setup(() => fixtureFrame("ok.save_shared_module"));
        expect(await modules.save({ name: "pg", source: "export const one = 1;", allProjects: true })).toEqual({
            version: 1,
        });
    });

    test("a save sends only the fields given, with no project name, and answers version 0 when the reply has none", async () => {
        const { modules, channel } = setup();
        expect(await modules.save({ name: "pg", source: "export const one = 1;", projects: ["shop"] })).toEqual({
            version: 0,
        });
        expect(channel.last()).toEqual({
            type: "SAVE_SHARED_MODULE",
            name: "pg",
            script: "export const one = 1;",
            projects: ["shop"],
        });
    });

    test("a save with an empty projects or with both audiences is refused before sending", async () => {
        const { modules, channel } = setup();
        const empty: SharedModuleDefinition = { name: "pg", source: "", projects: [] };
        const both = { name: "pg", source: "", allProjects: true, projects: ["shop"] } as unknown;
        const neither = { name: "pg", source: "" } as unknown;
        for (const definition of [empty, both, neither]) {
            await expect(modules.save(definition as SharedModuleDefinition)).rejects.toThrow(
                "a shared module takes exactly one of allProjects: true and a non-empty projects",
            );
        }
        expect(channel.requests).toEqual([]);
    });

    test("a list decodes the fixture reply, missing fields as defaults", async () => {
        const frame = fixtureFrame("ok.list_shared_modules");
        const { modules } = setup(() => frame);
        const [postgres] = await modules.list();
        expect(postgres).toEqual({
            name: "postgres",
            description: undefined,
            allProjects: false,
            projects: ["shop"],
            version: 1,
            enabled: true,
            sourceHash: undefined,
            source: undefined,
            createdAt: 0,
            updatedAt: 0,
            updatedBy: undefined,
            raw: (frame.sharedModules as JsonObject[])[0],
        });
    });

    test("a list decodes every optional field and defaults a sparse row", async () => {
        const full = {
            name: "text",
            description: "helpers",
            allProjects: true,
            projects: [],
            version: 3,
            enabled: false,
            sourceHash: "abc",
            source: "export const one = 1;",
            createdAt: 10,
            updatedAt: 20,
            updatedBy: "admin",
        };
        const sparse = { name: "bare" };
        const { modules, channel } = setup(() => ({ sharedModules: [full, sparse, "ignored"] }));
        const [decoded, empty, third] = await modules.list({ project: "shop", includeSource: true });
        expect(channel.last()).toEqual({ type: "LIST_SHARED_MODULES", projectName: "shop", includeSource: true });
        expect(decoded).toEqual({ ...full, raw: full });
        expect(empty).toEqual({
            name: "bare",
            description: undefined,
            allProjects: false,
            projects: [],
            version: 0,
            enabled: true,
            sourceHash: undefined,
            source: undefined,
            createdAt: 0,
            updatedAt: 0,
            updatedBy: undefined,
            raw: sparse,
        });
        expect(third).toBeUndefined();
    });

    test("a list refuses an invalid project name before sending", async () => {
        const { modules, channel } = setup();
        await expect(modules.list({ project: "x" })).rejects.toThrow("invalid project name 'x'");
        expect(channel.requests).toEqual([]);
    });

    test("a delete names the module and an empty list answers nothing", async () => {
        const { modules, channel } = setup();
        await modules.delete("pg");
        expect(channel.last()).toEqual({ type: "DELETE_SHARED_MODULE", name: "pg" });
        expect(await modules.list()).toEqual([]);
        expect(channel.last()).toEqual({ type: "LIST_SHARED_MODULES" });
        expect(channel.operations).toEqual(["DELETE_SHARED_MODULE", "LIST_SHARED_MODULES"]);
    });

    test("a refusal surfaces as the server's error code", async () => {
        const channel = new RecordingChannel();
        channel.replies = (request) => error(request, "ERROR", "403-6");
        const modules = new SharedModules(recordingContext(channel));
        await expect(modules.list({ project: "shop", includeSource: true })).rejects.toMatchObject({
            rawCode: "403-6",
        });
    });
});
