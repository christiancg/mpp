import { describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { bytesOf, decodeResource } from "../../src/core/codecs.js";
import {
    collectionNameProblem,
    fileNameProblem,
    filePathIn,
    indexFieldsOf,
    indexFieldsProblem,
    indexKindOf,
    movedPaths,
    movePathProblem,
    resourceTemplates,
} from "../../src/core/creation.js";
import { ItemKind } from "../../src/core/layout.js";
import { FakeProject } from "./support/fake-project.js";

function gatewayOf(remote: FakeProject): ClientGateway {
    return new ClientGateway(remote.asProject(), remote.asSharedModules());
}

describe("resource templates", () => {
    test("a config is one definition with an empty object value, which a push saves as is", async () => {
        const files = resourceTemplates("flags", "config");
        expect(files.map(([item]) => item)).toEqual([{ kind: ItemKind.RESOURCE, name: "flags" }]);
        const [entry] = files;
        if (entry === undefined) {
            throw new Error("no definition");
        }
        const [item, content] = entry;
        expect(decodeResource(item, content)).toMatchObject({ name: "flags", kind: "config", value: {} });
        const remote = new FakeProject();
        await gatewayOf(remote).write(item, bytesOf(content), undefined, undefined);
        expect(remote.resources$.saved.at(-1)).toEqual({ name: "flags", kind: "config", value: {}, ifVersion: 0 });
    });

    test("a service is a definition plus a source, and a push of either creates the service", async () => {
        const files = resourceTemplates("pool", "service");
        expect(files.map(([item]) => item)).toEqual([
            { kind: ItemKind.RESOURCE, name: "pool" },
            { kind: ItemKind.SERVICE_SOURCE, name: "pool" },
        ]);
        const [definition, source] = files.map(([, content]) => content);
        expect(decodeResource({ kind: ItemKind.RESOURCE, name: "pool" }, definition ?? "")).toEqual({
            name: "pool",
            kind: "service",
        });
        expect(source).toContain("export function ping()");
        const remote = new FakeProject();
        await gatewayOf(remote).write(
            { kind: ItemKind.SERVICE_SOURCE, name: "pool" },
            bytesOf(source ?? ""),
            undefined,
            undefined,
            bytesOf(definition ?? ""),
        );
        expect(remote.resources$.saved.at(-1)).toEqual({ name: "pool", kind: "service", source, ifVersion: 0 });
    });
});

describe("collection names", () => {
    test.each([
        ["ab", "3 to 64 letters, digits, _ and -"],
        ["a".repeat(65), "3 to 64 letters, digits, _ and -"],
        ["or ders", "3 to 64 letters, digits, _ and -"],
        ["ORDERS", "orders already exists"],
        ["items", undefined],
        ["a_b-9", undefined],
    ])("%s", (name, problem) => {
        expect(collectionNameProblem(name, ["orders", "Notes"])).toBe(problem);
    });
});

describe("file names", () => {
    test.each([
        ["", "1 to 255 characters"],
        ["a".repeat(256), "1 to 255 characters"],
        ["a/b", 'printable ASCII without / \\ : * ? " < > | % #'],
        ["a#b", 'printable ASCII without / \\ : * ? " < > | % #'],
        ["tab\there", 'printable ASCII without / \\ : * ? " < > | % #'],
        ["café.txt", 'printable ASCII without / \\ : * ? " < > | % #'],
        ["..", "cannot start or end with a space, or end with a dot"],
        ["name.", "cannot start or end with a space, or end with a dot"],
        [" lead", "cannot start or end with a space, or end with a dot"],
        ["trail ", "cannot start or end with a space, or end with a dot"],
        ["nul.txt", "a Windows device name is refused"],
        ["COM1", "a Windows device name is refused"],
        [".well-known", undefined],
        ["index.html", undefined],
        ["a".repeat(255), undefined],
    ])("%j", (name, problem) => {
        expect(fileNameProblem(name)).toBe(problem);
    });
});

describe("file paths", () => {
    test("the root folder and a nested folder both give an absolute path", () => {
        expect(filePathIn("/", "a.txt")).toBe("/a.txt");
        expect(filePathIn("", "a.txt")).toBe("/a.txt");
        expect(filePathIn("/img/icons", "a.png")).toBe("/img/icons/a.png");
        expect(filePathIn("img/", "a.png")).toBe("/img/a.png");
    });
});

describe("index fields", () => {
    test.each([
        ["status", "index", undefined],
        [" status ", "text", undefined],
        ["tenantId, email", "compound", undefined],
        ["a,b,c,d", "unique", undefined],
        ["email", "unique", undefined],
        ["a,b", "index", "exactly one field"],
        ["a,b", "text", "exactly one field"],
        ["a", "compound", "2 to 4 fields, separated by commas"],
        ["a,b,c,d,e", "compound", "2 to 4 fields, separated by commas"],
        ["a,b,c,d,e", "unique", "1 to 4 fields, separated by commas"],
        ["", "index", "a field name can't be blank"],
        ["a,,b", "compound", "a field name can't be blank"],
        ["_id", "unique", "_id is always indexed"],
        ["a,A", "compound", "a field is named twice"],
        [`${"a".repeat(64)},${"b".repeat(64)}`, "compound", "at most 128 characters in all"],
        [`${"a".repeat(63)},${"b".repeat(64)}`, "compound", undefined],
    ] as const)("%j as %s: %s", (text, kind, problem) => {
        expect(indexFieldsProblem(text, kind)).toBe(problem);
    });

    test("the fields are split on commas and trimmed", () => {
        expect(indexFieldsOf(" a , b")).toEqual(["a", "b"]);
    });

    test.each([
        [{ fieldName: "a", unique: false, text: false }, "index"],
        [{ fieldName: "a,b", unique: false, text: false }, "compound index"],
        [{ fieldName: "a", unique: true, text: false }, "unique index"],
        [{ fieldName: "a,b", unique: true, text: false }, "unique compound index"],
        [{ fieldName: "body", unique: false, text: true }, "text index"],
    ])("%j is a %s", (index, kind) => {
        expect(indexKindOf(index)).toBe(kind);
    });
});

describe("moving files", () => {
    test("a file pulls its old and new path", () => {
        expect(movedPaths(["files/a.txt", "procedures/p.js"], "/a.txt", "/b/a.txt")).toEqual(
            new Set(["files/a.txt", "files/b/a.txt"]),
        );
    });

    test("a folder pulls every tracked file under it, old and new", () => {
        const tracked = ["files/img/a.png", "files/img/sub/b.png", "files/imgs/c.png", "files/img"];
        expect(movedPaths(tracked, "/img", "/assets")).toEqual(
            new Set([
                "files/img",
                "files/assets",
                "files/img/a.png",
                "files/assets/a.png",
                "files/img/sub/b.png",
                "files/assets/sub/b.png",
            ]),
        );
    });

    test.each([
        ["/docs/readme.md", undefined],
        ["/a", undefined],
        ["docs/readme.md", "a path from the project's root, such as /docs/readme.md"],
        ["/", "a path from the project's root, such as /docs/readme.md"],
        ["/docs//a", "an empty name: 1 to 255 characters"],
        ["/docs/", "an empty name: 1 to 255 characters"],
        ["/a/b?.txt", 'b?.txt: printable ASCII without / \\ : * ? " < > | % #'],
        ["/CON", "CON: a Windows device name is refused"],
    ])("%j: %s", (path, problem) => {
        expect(movePathProblem(path)).toBe(problem);
    });
});
