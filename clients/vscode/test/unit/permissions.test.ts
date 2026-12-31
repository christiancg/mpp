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
            globalPermissions: ["CREATE_PROJECT"],
            projectPermissions: { billing: "READ", shop: "READ_WRITE" },
            collectionPermissions: { "shop|orders": "READ" },
            scriptPermissions: { shop: "RUN" },
        });
        expect(Object.keys((JSON.parse(text) as { projectPermissions: object }).projectPermissions)).toEqual([
            "billing",
            "shop",
        ]);
        expect(permissionsOf(text)).toEqual({
            admin: false,
            globalPermissions: ["CREATE_PROJECT"],
            projectPermissions: { billing: "READ", shop: "READ_WRITE" },
            collectionPermissions: { "shop|orders": "READ" },
            scriptPermissions: { shop: "RUN" },
        });
    });

    test("missing keys mean no grant", () => {
        expect(permissionsOf("{}")).toEqual({
            admin: false,
            globalPermissions: [],
            projectPermissions: {},
            collectionPermissions: {},
            scriptPermissions: {},
        });
        expect(permissionsOf('{"admin": true}').admin).toBe(true);
    });

    test.each([
        ["{", "not valid JSON"],
        ["[]", "the document is a JSON object"],
        [
            '{"owner": true, "x": 1}',
            'unknown "owner", "x"; use admin, globalPermissions, projectPermissions, collectionPermissions, scriptPermissions',
        ],
        ['{"admin": "yes"}', '"admin" is true or false'],
        [
            '{"globalPermissions": "CREATE_PROJECT"}',
            '"globalPermissions" is an array of CREATE_PROJECT or DROP_PROJECT',
        ],
        ['{"globalPermissions": ["ROOT"]}', '"globalPermissions" holds "ROOT", not CREATE_PROJECT or DROP_PROJECT'],
        ['{"projectPermissions": []}', '"projectPermissions" is an object of names to READ or READ_WRITE'],
        ['{"projectPermissions": {"shop": "WRITE"}}', '"projectPermissions.shop" is "WRITE", not READ or READ_WRITE'],
        ['{"collectionPermissions": {"orders": "READ"}}', '"collectionPermissions.orders" is keyed project|collection'],
        ['{"collectionPermissions": {"shop|": "READ"}}', '"collectionPermissions.shop|" is keyed project|collection'],
        ['{"scriptPermissions": {"shop": "ALL"}}', '"scriptPermissions.shop" is "ALL", not NONE or RUN or MANAGE'],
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
            await isAdmin(clientListing(() => Promise.reject(new ForbiddenError("admin only", { rawCode: "403-1" })))),
        ).toBe(false);
    });

    test("any other failure is not taken for an answer", async () => {
        await expect(isAdmin(clientListing(() => Promise.reject(new MppError("lost"))))).rejects.toThrow("lost");
    });
});
