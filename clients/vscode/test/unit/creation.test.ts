import { describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { bytesOf, decodeResource } from "../../src/core/codecs.js";
import { collectionNameProblem, fileNameProblem, filePathIn, resourceTemplates } from "../../src/core/creation.js";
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
