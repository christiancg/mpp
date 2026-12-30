import { applyEdits } from "jsonc-parser";
import { describe, expect, test } from "vitest";
import { prettyJson } from "../../src/core/codecs.js";
import {
    addEdit,
    LIST_FIELDS,
    listField,
    type ListLocation,
    listsIn,
    missingValues,
    removeEdit,
} from "../../src/core/json-lists.js";
import type { GuidedKind } from "../../src/core/json-schemas.js";
import { permissionsOf } from "../../src/core/permissions.js";

const PERMISSIONS = prettyJson({
    admin: false,
    globalPermissions: ["CREATE_PROJECT"],
    projectPermissions: { shop: "READ" },
    collectionPermissions: {},
    scriptPermissions: { billing: "RUN", shop: "MANAGE" },
});

function location(kind: GuidedKind, text: string, id: string): ListLocation {
    const found = listsIn(kind, text).find((candidate) => candidate.field.id === id);
    if (found === undefined) {
        throw new Error(`${id} is not in the document`);
    }
    return found;
}

function added(kind: GuidedKind, text: string, id: string, entry: Parameters<typeof addEdit>[2]): string {
    return applyEdits(text, addEdit(text, location(kind, text, id), entry));
}

function removed(kind: GuidedKind, text: string, id: string, value: string): string {
    return applyEdits(text, removeEdit(text, location(kind, text, id), value));
}

describe("finding the closed lists", () => {
    test("every list of a canonical permissions document, with the offsets of its key and entries", () => {
        const lists = listsIn("permissions", PERMISSIONS);
        expect(lists.map((list) => list.field.id)).toEqual([
            "permissions.globalPermissions",
            "permissions.projectPermissions",
            "permissions.collectionPermissions",
            "permissions.scriptPermissions",
        ]);
        for (const list of lists) {
            expect(PERMISSIONS.slice(list.keyOffset)).toMatch(new RegExp(`^"${list.field.path.at(-1) ?? ""}"`));
            for (const entry of list.entries) {
                expect(PERMISSIONS.slice(entry.offset)).toMatch(new RegExp(`^"${entry.value.replace("|", "\\|")}"`));
            }
        }
        expect(lists.map((list) => list.entries.map((entry) => entry.value))).toEqual([
            ["CREATE_PROJECT"],
            ["shop"],
            [],
            ["billing", "shop"],
        ]);
    });

    test("hand-formatted text: one line, tabs and extra spacing", () => {
        const text = '{\t"procedureName" :  "p",   "events":[ "CREATED" ,"DELETED"],\t"timing":"AFTER" }';
        const [events] = listsIn("trigger", text);
        expect(events?.field.id).toBe("trigger.events");
        expect(events?.keyOffset).toBe(text.indexOf('"events"'));
        expect(events?.entries).toEqual([
            { value: "CREATED", offset: text.indexOf('"CREATED"'), index: 0 },
            { value: "DELETED", offset: text.indexOf('"DELETED"'), index: 1 },
        ]);
    });

    test("a middleware's lists sit under match, and are not there when match or the key is absent", () => {
        const withMatch = prettyJson({ phase: "INGRESS", procedureName: "p", match: { methods: ["GET"] } });
        expect(listsIn("middleware", withMatch).map((list) => list.field.id)).toEqual(["middleware.methods"]);
        expect(listsIn("middleware", prettyJson({ phase: "INGRESS", procedureName: "p" }))).toEqual([]);
    });

    test("text that does not parse, a missing key or a key of the wrong type gives no list and does not throw", () => {
        expect(listsIn("trigger", '{"events": ["CREATED",')).toEqual([]);
        expect(listsIn("trigger", '{"events": ["CREATED"],}')).toEqual([]);
        expect(listsIn("trigger", "")).toEqual([]);
        expect(listsIn("trigger", "[]")).toEqual([]);
        expect(listsIn("trigger", '{"procedureName": "p"}')).toEqual([]);
        expect(listsIn("trigger", '{"events": "CREATED"}')).toEqual([]);
        expect(listsIn("permissions", '{"projectPermissions": ["shop"]}')).toEqual([]);
    });

    test("entries of the wrong type are skipped but keep their place", () => {
        const [events] = listsIn("trigger", '{"events": [3, "UPDATED"]}');
        expect(events?.size).toBe(2);
        expect(events?.entries).toEqual([expect.objectContaining({ value: "UPDATED", index: 1 })]);
    });

    test("a kind with no closed list has none", () => {
        expect(listsIn("schedule", prettyJson({ procedureName: "p", cron: "* * * * *" }))).toEqual([]);
    });

    test("listField finds a field by id", () => {
        expect(listField("trigger.events")?.values).toEqual(["CREATED", "UPDATED", "DELETED"]);
        expect(listField("trigger.colour")).toBeUndefined();
        expect(new Set(LIST_FIELDS.map((field) => field.id)).size).toBe(LIST_FIELDS.length);
    });
});

describe("adding and removing", () => {
    test("adding to an empty, a one-element and a many-element array keeps 4-space JSON", () => {
        const empty = prettyJson({ procedureName: "p", events: [] });
        const one = added("trigger", empty, "trigger.events", "CREATED");
        expect(JSON.parse(one)).toEqual({ procedureName: "p", events: ["CREATED"] });
        const two = added("trigger", one, "trigger.events", "DELETED");
        const three = added("trigger", two, "trigger.events", "UPDATED");
        expect(three).toBe(prettyJson({ procedureName: "p", events: ["CREATED", "DELETED", "UPDATED"] }));
    });

    test("adding a grant to an empty and a filled map", () => {
        const withCollection = added("permissions", PERMISSIONS, "permissions.collectionPermissions", {
            key: "shop|orders",
            level: "READ_WRITE",
        });
        const withProject = added("permissions", withCollection, "permissions.projectPermissions", {
            key: "billing",
            level: "READ",
        });
        expect(permissionsOf(withProject)).toMatchObject({
            projectPermissions: { shop: "READ", billing: "READ" },
            collectionPermissions: { "shop|orders": "READ_WRITE" },
        });
        expect(withProject).toContain('\n        "shop|orders": "READ_WRITE"\n');
    });

    test("removing the first, a middle and the last entry leaves valid JSON", () => {
        const text = prettyJson({ procedureName: "p", events: ["CREATED", "UPDATED", "DELETED"] });
        const events = (value: string): unknown =>
            (JSON.parse(removed("trigger", text, "trigger.events", value)) as { events: unknown }).events;
        expect(events("CREATED")).toEqual(["UPDATED", "DELETED"]);
        expect(events("UPDATED")).toEqual(["CREATED", "DELETED"]);
        expect(events("DELETED")).toEqual(["CREATED", "UPDATED"]);
        const scripts = removed("permissions", PERMISSIONS, "permissions.scriptPermissions", "shop");
        expect(permissionsOf(scripts).scriptPermissions).toEqual({ billing: "RUN" });
        const none = removed("permissions", scripts, "permissions.scriptPermissions", "billing");
        expect(permissionsOf(none).scriptPermissions).toEqual({});
    });

    test("removing a value that is not there changes nothing", () => {
        expect(
            removeEdit(
                PERMISSIONS,
                location("permissions", PERMISSIONS, "permissions.globalPermissions"),
                "DROP_PROJECT",
            ),
        ).toEqual([]);
    });

    test("missingValues leaves out what is present, and is empty once every value is", () => {
        const global = location("permissions", PERMISSIONS, "permissions.globalPermissions");
        expect(missingValues(global)).toEqual(["DROP_PROJECT"]);
        const full = added("permissions", PERMISSIONS, "permissions.globalPermissions", "DROP_PROJECT");
        expect(missingValues(location("permissions", full, "permissions.globalPermissions"))).toEqual([]);
    });

    test("adding a middleware method under an existing match", () => {
        const text = prettyJson({ phase: "INGRESS", procedureName: "p", match: { methods: ["GET"], targets: [] } });
        const withPost = added("middleware", text, "middleware.methods", "POST");
        const withFile = added("middleware", withPost, "middleware.targets", "FILE");
        expect(JSON.parse(withFile)).toMatchObject({ match: { methods: ["GET", "POST"], targets: ["FILE"] } });
    });
});
