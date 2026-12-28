import { describe, expect, test } from "vitest";
import { type KnownResource, ResourceProblemCode, resourceProblems } from "../../src/core/resource-checks.js";
import type { ResourceReference } from "../../src/core/resource-references.js";

const MIRRORED = new Map([
    ["flags", "config"],
    ["pgPool", "service"],
]);
const SERVER: ReadonlyMap<string, KnownResource> = new Map([
    ["flags", { kind: "config", enabled: true }],
    ["pgPool", { kind: "service", enabled: true }],
    ["apiKey", { kind: "secret", enabled: true }],
    ["cache", { kind: "service", enabled: true }],
    ["old", { kind: "config", enabled: false }],
]);

function get(name: string): ResourceReference {
    return { name, call: "get", start: 0, end: name.length };
}

function instantiate(name: string): ResourceReference {
    return { name, call: "instantiate", start: 0, end: name.length };
}

function problemsAgainst(references: ResourceReference[], server: ReadonlyMap<string, KnownResource> | undefined) {
    return resourceProblems(references, MIRRORED, server, "shop").map(({ reference, code, message }) => ({
        name: reference.name,
        code,
        message,
    }));
}

function problems(references: ResourceReference[]) {
    return problemsAgainst(references, SERVER);
}

describe("resource problems", () => {
    test("a mirrored name has none, and neither does a mirrored service's instantiate", () => {
        expect(problems([get("flags"), get("pgPool"), instantiate("pgPool")])).toEqual([]);
    });

    test("a name only on the server asks for a pull, for get and for a service's instantiate", () => {
        expect(problems([get("apiKey"), instantiate("cache")])).toEqual([
            {
                name: "apiKey",
                code: ResourceProblemCode.NOT_PULLED,
                message: "'apiKey' is on shop but not in this mirror: pull to type it",
            },
            {
                name: "cache",
                code: ResourceProblemCode.NOT_PULLED,
                message: "'cache' is on shop but not in this mirror: pull to type it",
            },
        ]);
    });

    test("a missing or disabled name will throw", () => {
        expect(problems([get("nope"), instantiate("old")])).toEqual([
            {
                name: "nope",
                code: ResourceProblemCode.WILL_THROW,
                message: "No resource 'nope' on shop, so resources.get throws when the script runs",
            },
            {
                name: "old",
                code: ResourceProblemCode.WILL_THROW,
                message: "'old' is disabled on shop, so resources.instantiate throws when the script runs",
            },
        ]);
    });

    test("instantiating something that is not a service will throw, mirrored or not", () => {
        expect(problems([instantiate("flags"), instantiate("apiKey")])).toEqual([
            {
                name: "flags",
                code: ResourceProblemCode.WILL_THROW,
                message:
                    "'flags' is a config in this mirror, not a service, so resources.instantiate throws when the script runs",
            },
            {
                name: "apiKey",
                code: ResourceProblemCode.WILL_THROW,
                message:
                    "'apiKey' is a secret on shop, not a service, so resources.instantiate throws when the script runs",
            },
        ]);
    });

    test("without the server's answer, a name the mirror lacks is left alone", () => {
        expect(problemsAgainst([get("nope"), instantiate("cache")], undefined)).toEqual([]);
    });
});
