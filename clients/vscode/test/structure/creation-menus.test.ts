import { readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "vitest";

const ROOT = join(import.meta.dirname, "..", "..");

interface MenuEntry {
    readonly command: string;
    readonly when?: string;
    readonly group?: string;
}

interface Manifest {
    readonly contributes: {
        readonly commands: readonly { command: string; icon?: string }[];
        readonly menus: { readonly "view/item/context": readonly MenuEntry[] };
    };
}

const CREATORS: Readonly<Record<string, string>> = {
    "group.collections": "mpp.newCollection",
    "group.procedures": "mpp.newProcedure",
    "group.shared": "mpp.newSharedModule",
    "group.resources": "mpp.newResource",
    "group.entrypoints": "mpp.newEntrypoint",
    "group.entrypoints.live": "mpp.newEntrypoint",
    "group.middlewares": "mpp.newMiddleware",
    "group.mounts": "mpp.newMount",
    "group.schedules": "mpp.newSchedule",
    "group.files": "mpp.uploadFiles",
    folder: "mpp.uploadFiles",
    triggers: "mpp.newTrigger",
};

const manifest = JSON.parse(readFileSync(join(ROOT, "package.json"), "utf8")) as Manifest;

function shownOn(entry: MenuEntry, contextValue: string): boolean {
    const when = entry.when ?? "";
    if (!when.includes("view == mppServers")) {
        return false;
    }
    const equal = /viewItem == ([\w.]+)/.exec(when);
    if (equal !== null) {
        return equal[1] === contextValue;
    }
    const pattern = /viewItem =~ \/(.+)\//.exec(when);
    return pattern?.[1] !== undefined && new RegExp(pattern[1]).test(contextValue);
}

test.each(Object.entries(CREATORS))("%s offers %s inline and at the top of its context menu", (value, command) => {
    const entries = manifest.contributes.menus["view/item/context"].filter(
        (entry) => entry.command === command && shownOn(entry, value),
    );
    expect(entries.map((entry) => entry.group?.split("@")[0]).sort()).toEqual(["create", "inline"]);
    expect(manifest.contributes.commands.find((entry) => entry.command === command)?.icon).toBeDefined();
});

test("the files group and a folder also offer New File and New Folder in the context menu", () => {
    for (const value of ["group.files", "folder"]) {
        const commands = manifest.contributes.menus["view/item/context"]
            .filter((entry) => entry.group?.startsWith("create@") === true && shownOn(entry, value))
            .map((entry) => entry.command)
            .sort();
        expect(commands).toEqual(["mpp.newFile", "mpp.newFolder", "mpp.uploadFiles"]);
    }
});
