import { describe, expect, test } from "vitest";
import { ErrorCode, field, FieldOperator, type Filter, Project, TextMatch } from "../../../src/index.js";
import { RecordingChannel, recordingContext } from "../../support/recording-channel.js";

async function sentFilter(filter: Filter) {
    const channel = new RecordingChannel();
    const collection = new Project(recordingContext(channel), "shop").collection("orders");
    channel.replies = () => ({ status: "OK", results: [] });
    await collection.query().filter(filter).toArray();
    return channel.last().pipeline;
}

describe("regex", () => {
    test("sends the pattern and its flags", async () => {
        expect(await sentFilter(field("email").regex("^ann\\.", "i"))).toEqual([
            { type: "FILTER", operator: { fieldOperatorType: "REGEX", field: "email", value: "^ann\\.", flags: "i" } },
        ]);
    });

    test("leaves flags out when none are given", async () => {
        expect(await sentFilter(field("email").regex("^ann"))).toEqual([
            { type: "FILTER", operator: { fieldOperatorType: "REGEX", field: "email", value: "^ann" } },
        ]);
        expect(field("email").regex("^ann", "")).toEqual({
            kind: "field",
            operator: FieldOperator.REGEX,
            field: "email",
            value: "^ann",
        });
    });

    test("takes a RegExp's source and its i, m and s flags", () => {
        expect(field("name").regex(/^a.b$/imsu)).toEqual({
            kind: "field",
            operator: FieldOperator.REGEX,
            field: "name",
            value: "^a.b$",
            flags: "ims",
        });
        expect(field("name").regex(/x/)).toEqual({
            kind: "field",
            operator: FieldOperator.REGEX,
            field: "name",
            value: "x",
        });
    });

    test("refuses what the server would", () => {
        expect(() => field("name").regex(/x/g)).toThrow(/only the i, m and s flags.*got g/);
        expect(() => field("name").regex(/x/dy)).toThrow(/got dy/);
        expect(() => field("name").regex(new RegExp("x", "v"))).toThrow(/got v/);
        expect(() => field("name").regex(/x/i, "m")).toThrow(/takes its flags from the RegExp/);
        expect(() => field("name").regex(5 as never)).toThrow(/pattern must be a string/);
        expect(() => field("name").regex("x", 1 as never)).toThrow(/flags must be a string/);
    });

    test("is frozen", () => {
        expect(Object.isFrozen(field("name").regex("x", "i"))).toBe(true);
    });
});

describe("text", () => {
    test("sends match and prefix when given", async () => {
        expect(await sentFilter(field("title").text("red shoe", { match: TextMatch.ALL, prefix: true }))).toEqual([
            {
                type: "FILTER",
                operator: { fieldOperatorType: "TEXT", field: "title", value: "red shoe", match: "ALL", prefix: true },
            },
        ]);
        expect(await sentFilter(field("title").text("red shoe", { match: TextMatch.PHRASE, prefix: false }))).toEqual([
            {
                type: "FILTER",
                operator: {
                    fieldOperatorType: "TEXT",
                    field: "title",
                    value: "red shoe",
                    match: "PHRASE",
                    prefix: false,
                },
            },
        ]);
    });

    test("leaves match and prefix out when not given", async () => {
        expect(await sentFilter(field("title").text("shoe"))).toEqual([
            { type: "FILTER", operator: { fieldOperatorType: "TEXT", field: "title", value: "shoe" } },
        ]);
        expect(field("title").text("shoe", { match: TextMatch.ANY })).toEqual({
            kind: "field",
            operator: FieldOperator.TEXT,
            field: "title",
            value: "shoe",
            match: "ANY",
        });
    });

    test("refuses what the server would", () => {
        expect(() => field("title").text(undefined as never)).toThrow(/query must be a string/);
        expect(() => field("title").text("x", { match: "SOME" as TextMatch })).toThrow(/TextMatch.ALL/);
        expect(() => field("title").text("x", { prefix: "yes" as never })).toThrow(/prefix must be a boolean/);
    });

    test("is frozen", () => {
        expect(Object.isFrozen(field("title").text("x"))).toBe(true);
    });
});

describe("text search error codes", () => {
    test("are mirrored", () => {
        expect(ErrorCode.INVALID_TEXT_SEARCH).toBe("400-61");
        expect(ErrorCode.REGEX_STEP_BUDGET_EXCEEDED).toBe("400-62");
    });
});
