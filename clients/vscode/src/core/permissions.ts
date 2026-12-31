import {
    DataPermission,
    ForbiddenError,
    GlobalPermission,
    ScriptPermission,
    type MppClient,
    type Permissions,
    type UserInfo,
} from "mpp-client";
import { prettyJson } from "./codecs.js";

export const PERMISSION_KEYS = [
    "admin",
    "globalPermissions",
    "projectPermissions",
    "collectionPermissions",
    "scriptPermissions",
] as const;
const GLOBALS: readonly string[] = Object.values(GlobalPermission);
const DATA: readonly string[] = Object.values(DataPermission);
const SCRIPT: readonly string[] = Object.values(ScriptPermission);

export class PermissionsError extends Error {
    constructor(problem: string) {
        super(`permissions: ${problem}`);
        this.name = "PermissionsError";
    }
}

export async function isAdmin(client: MppClient): Promise<boolean> {
    try {
        await client.admin().users().list();
        return true;
    } catch (failure) {
        if (failure instanceof ForbiddenError) {
            return false;
        }
        throw failure;
    }
}

function grantsOf(document: Readonly<Record<string, unknown>>): Record<string, string> {
    return Object.fromEntries(
        Object.entries(document)
            .filter((entry): entry is [string, string] => typeof entry[1] === "string")
            .sort(([left], [right]) => left.localeCompare(right)),
    );
}

export function permissionsText(user: UserInfo): string {
    return prettyJson({
        admin: user.admin,
        globalPermissions: [...user.globalPermissions].sort(),
        projectPermissions: grantsOf(user.projectPermissions),
        collectionPermissions: grantsOf(user.collectionPermissions),
        scriptPermissions: grantsOf(user.scriptPermissions),
    });
}

function isObject(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function grantMap<V extends string>(
    value: unknown,
    key: string,
    allowed: readonly string[],
    checkKey: (name: string) => void = () => undefined,
): Record<string, V> {
    if (value === undefined) {
        return {};
    }
    if (!isObject(value)) {
        throw new PermissionsError(`"${key}" is an object of names to ${allowed.join(" or ")}`);
    }
    for (const [name, grant] of Object.entries(value)) {
        checkKey(name);
        if (typeof grant !== "string" || !allowed.includes(grant)) {
            throw new PermissionsError(`"${key}.${name}" is ${JSON.stringify(grant)}, not ${allowed.join(" or ")}`);
        }
    }
    return value as Record<string, V>;
}

function globalList(value: unknown): GlobalPermission[] {
    if (value === undefined) {
        return [];
    }
    if (!Array.isArray(value)) {
        throw new PermissionsError(`"globalPermissions" is an array of ${GLOBALS.join(" or ")}`);
    }
    for (const entry of value) {
        if (typeof entry !== "string" || !GLOBALS.includes(entry)) {
            throw new PermissionsError(
                `"globalPermissions" holds ${JSON.stringify(entry)}, not ${GLOBALS.join(" or ")}`,
            );
        }
    }
    return value as GlobalPermission[];
}

function collectionKey(name: string): void {
    const parts = name.split("|");
    if (parts.length !== 2 || parts.some((part) => part === "")) {
        throw new PermissionsError(`"collectionPermissions.${name}" is keyed project|collection`);
    }
}

export function permissionsOf(text: string): Permissions {
    let parsed: unknown;
    try {
        parsed = JSON.parse(text);
    } catch (failure) {
        throw new PermissionsError(`not valid JSON (${(failure as Error).message})`);
    }
    if (!isObject(parsed)) {
        throw new PermissionsError("the document is a JSON object");
    }
    const unknown = Object.keys(parsed).filter((key) => !(PERMISSION_KEYS as readonly string[]).includes(key));
    if (unknown.length > 0) {
        throw new PermissionsError(
            `unknown ${unknown.map((key) => `"${key}"`).join(", ")}; use ${PERMISSION_KEYS.join(", ")}`,
        );
    }
    const admin = parsed.admin ?? false;
    if (typeof admin !== "boolean") {
        throw new PermissionsError('"admin" is true or false');
    }
    return {
        admin,
        globalPermissions: globalList(parsed.globalPermissions),
        projectPermissions: grantMap<DataPermission>(parsed.projectPermissions, "projectPermissions", DATA),
        collectionPermissions: grantMap<DataPermission>(
            parsed.collectionPermissions,
            "collectionPermissions",
            DATA,
            collectionKey,
        ),
        scriptPermissions: grantMap<ScriptPermission>(parsed.scriptPermissions, "scriptPermissions", SCRIPT),
    };
}
