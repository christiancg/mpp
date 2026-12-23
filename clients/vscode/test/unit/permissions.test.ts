import { ForbiddenError, MppError, type MppClient, type UserInfo } from "mpp-client";
import { describe, expect, test } from "vitest";
import { isAdmin, permissionsOf, permissionsText, PermissionsError } from "../../src/core/permissions.js";

const BOB: UserInfo = {
    username: "bob",
    admin: false,
    globalPermissions: ["CREATE_PROJECT"],
    projectPermissions: { shop: "READ_WRITE", billing: "READ", odd: 3 },
    collectionPermissions: { "shop|orders": "READ" },
    scriptPermissions: { shop: "RUN" },
    ownedProjects: ["shop"],
    raw: {},
};

function clientListing(listing: () => Promise<unknown>): MppClient {
    return { admin: () => ({ users: () => ({ list: listing }) }) } as unknown as MppClient;
}

describe("the permissions document", () => {
    test("a user's grants read back as the document CHANGE_PERMISSIONS takes, names sorted", () => {
        const text = permissionsText(BOB);
        expect(JSON.parse(text)).toEqual({
            admin: false,
            global: ["CREATE_PROJECT"],
            projects: { billing: "READ", shop: "READ_WRITE" },
            collections: { "shop|orders": "READ" },
            scripts: { shop: "RUN" },
        });
        expect(Object.keys((JSON.parse(text) as { projects: object }).projects)).toEqual(["billing", "shop"]);
        expect(permissionsOf(text)).toEqual({
            admin: false,
            global: ["CREATE_PROJECT"],
            projects: { billing: "READ", shop: "READ_WRITE" },
            collections: { "shop|orders": "READ" },
            scripts: { shop: "RUN" },
        });
    });

    test("missing keys mean no grant", () => {
        expect(permissionsOf("{}")).toEqual({ admin: false, global: [], projects: {}, collections: {}, scripts: {} });
        expect(permissionsOf('{"admin": true}').admin).toBe(true);
    });

    test.each([
        ["{", "not valid JSON"],
        ["[]", "the document is a JSON object"],
        ['{"owner": true, "x": 1}', 'unknown "owner", "x"; use admin, global, projects, collections, scripts'],
        ['{"admin": "yes"}', '"admin" is true or false'],
        ['{"global": "CREATE_PROJECT"}', '"global" is an array of CREATE_PROJECT or DROP_PROJECT'],
        ['{"global": ["ROOT"]}', '"global" holds "ROOT", not CREATE_PROJECT or DROP_PROJECT'],
        ['{"projects": []}', '"projects" is an object of names to READ or READ_WRITE'],
        ['{"projects": {"shop": "WRITE"}}', '"projects.shop" is "WRITE", not READ or READ_WRITE'],
        ['{"collections": {"orders": "READ"}}', '"collections.orders" is keyed project|collection'],
        ['{"collections": {"shop|": "READ"}}', '"collections.shop|" is keyed project|collection'],
        ['{"scripts": {"shop": "ALL"}}', '"scripts.shop" is "ALL", not NONE or RUN or MANAGE'],
    ])("%s is refused", (text, problem) => {
        const attempt = (): unknown => permissionsOf(text);
        expect(attempt).toThrow(PermissionsError);
        expect(attempt).toThrow(`permissions: ${problem}`);
    });
});

describe("isAdmin", () => {
    test("is true when the users can be listed and false when it is forbidden", async () => {
        expect(await isAdmin(clientListing(() => Promise.resolve([])))).toBe(true);
        expect(
            await isAdmin(clientListing(() => Promise.reject(new ForbiddenError("admin only", { code: "403-1" })))),
        ).toBe(false);
    });

    test("any other failure is not taken for an answer", async () => {
        await expect(isAdmin(clientListing(() => Promise.reject(new MppError("lost"))))).rejects.toThrow("lost");
    });
});
