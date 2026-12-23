import { describe, expect, test } from "vitest";
import {
    COLLECTION_SCHEMA,
    COLLECTION_SCHEMA_META,
    MIRROR_SCHEMA_GLOBS,
    schemaFor,
} from "../../src/core/json-schemas.js";
import {
    associationsFor,
    rootsIn,
    schemaContentOf,
    schemaUrl,
    targetOfSchemaUrl,
    withAssociations,
} from "../../src/core/schema-settings.js";

const FOREIGN = { fileMatch: ["/elsewhere/*.json"], url: "https://example.test/schema.json" };

describe("the per-mirror schema settings", () => {
    test("a schema URL names its target and reads back", () => {
        expect(schemaUrl("trigger")).toBe("mpp-schema:/trigger.schema.json");
        expect(targetOfSchemaUrl(schemaUrl("trigger"))).toBe("trigger");
        expect(targetOfSchemaUrl(schemaUrl(COLLECTION_SCHEMA))).toBe(COLLECTION_SCHEMA);
        expect(targetOfSchemaUrl("mpp-schema:/nothing.schema.json")).toBeUndefined();
    });

    test("a kind serves its schema and a collection schema points at the JSON Schema meta-schema", () => {
        expect(schemaContentOf("schedule")).toEqual(schemaFor("schedule"));
        expect(schemaContentOf(COLLECTION_SCHEMA)).toEqual({ $ref: COLLECTION_SCHEMA_META });
    });

    test("one association per mirror glob, each listing every root once, sorted", () => {
        const associations = associationsFor(["/work/shop", "/work/billing", "/work/shop"]);
        expect(associations).toHaveLength(Object.keys(MIRROR_SCHEMA_GLOBS).length);
        expect(associations[0]).toEqual({
            fileMatch: ["/work/billing/entrypoints/*.json", "/work/shop/entrypoints/*.json"],
            url: "mpp-schema:/entrypoint.schema.json",
        });
        expect(associationsFor([])).toEqual([]);
    });

    test("the roots read back from the associations, ignoring anything the extension did not write", () => {
        const entries = [FOREIGN, ...associationsFor(["/work/shop", "/c:/mirrors/billing"]), "junk", null];
        expect(rootsIn(entries)).toEqual(["/c:/mirrors/billing", "/work/shop"]);
        expect(rootsIn([{ fileMatch: ["/work/shop/odd/*.json"], url: schemaUrl("trigger") }])).toEqual([]);
        expect(rootsIn([{ fileMatch: "nope", url: schemaUrl("trigger") }])).toEqual([]);
        expect(rootsIn([{ fileMatch: ["/entrypoints/*.json"], url: schemaUrl("entrypoint") }])).toEqual([]);
    });

    test("updating keeps every foreign entry and replaces the extension's own", () => {
        const before = [FOREIGN, ...associationsFor(["/work/old"])];
        expect(withAssociations(before, ["/work/new"])).toEqual([FOREIGN, ...associationsFor(["/work/new"])]);
        expect(withAssociations(before, [])).toEqual([FOREIGN]);
    });
});
