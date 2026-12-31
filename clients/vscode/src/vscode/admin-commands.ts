import type { MppClient } from "mpp-client";
import * as vscode from "vscode";
import { collectionNameProblem } from "../core/creation.js";
import { indexesIn } from "../core/indexes.js";
import { ItemKind, nameProblem, pathOf } from "../core/layout.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Mirror, Mirrors } from "./mirrors.js";
import type { Output } from "./output.js";
import { permissionUri } from "./permission-documents.js";
import type { TreeNode } from "./server-tree.js";
import { pickCollection, pickProject } from "./targets.js";

export type UserTarget = Extract<TreeNode, { type: "user" }>;
export type ConnectionTarget = Extract<TreeNode, { type: "connection" | "users" }>;

interface ProjectTarget {
    readonly connection: string;
    readonly project: string;
}

interface CollectionTarget extends ProjectTarget {
    readonly collection: string;
}

const MIN_PASSWORD = 8;
const ALL_FIELDS = "All indexed fields";
const PRIMARY_KEY = "Primary key";
const SHARED_TEMPLATE = `export function greet(name) {
    return \`hello \${name}\`;
}
`;

async function askNewPassword(whose: string): Promise<string | undefined> {
    const password = await vscode.window.showInputBox({
        prompt: `New password for ${whose}`,
        password: true,
        ignoreFocusOut: true,
        validateInput: (value) => (value.length < MIN_PASSWORD ? `at least ${MIN_PASSWORD} characters` : undefined),
    });
    if (password === undefined) {
        return undefined;
    }
    const again = await vscode.window.showInputBox({
        prompt: `The same password again`,
        password: true,
        ignoreFocusOut: true,
        validateInput: (value) => (value === password ? undefined : "the passwords differ"),
    });
    return again === password ? password : undefined;
}

async function confirmByName(what: string, name: string, consequence: string): Promise<boolean> {
    const typed = await vscode.window.showInputBox({
        title: `Drop ${what} ${name}`,
        prompt: `${consequence} Type ${name} to confirm.`,
        ignoreFocusOut: true,
        validateInput: (value) => (value === name ? undefined : `type ${name} exactly`),
    });
    return typed === name;
}

async function pickConnection(connections: ConnectionStore): Promise<string | undefined> {
    return vscode.window.showQuickPick(
        connections.profiles().map((profile) => profile.name),
        { placeHolder: "Which connection?" },
    );
}

export class AdminCommands {
    readonly #connections: ConnectionStore;
    readonly #mirrors: Mirrors;
    readonly #output: Output;

    constructor(connections: ConnectionStore, mirrors: Mirrors, output: Output) {
        this.#connections = connections;
        this.#mirrors = mirrors;
        this.#output = output;
    }

    async newUser(node: ConnectionTarget | undefined): Promise<boolean> {
        const connection = node?.connection ?? (await pickConnection(this.#connections));
        if (connection === undefined) {
            return false;
        }
        const username = await vscode.window.showInputBox({
            prompt: `Name of the new user on ${connection}`,
            ignoreFocusOut: true,
            validateInput: nameProblem,
        });
        const password = username === undefined ? undefined : await askNewPassword(username);
        const role =
            password === undefined
                ? undefined
                : await vscode.window.showQuickPick(["User", "Admin"], {
                      placeHolder: "A user starts with no permissions; edit them afterwards",
                  });
        if (username === undefined || password === undefined || role === undefined) {
            return false;
        }
        await this.#use(connection, (client) =>
            client
                .admin()
                .users()
                .create(username, password, role === "Admin" ? { admin: true } : undefined),
        );
        this.#output.info(`created the ${role.toLowerCase()} ${username} on ${connection}`);
        return true;
    }

    async deleteUser(node: UserTarget): Promise<boolean> {
        const confirmed = await vscode.window.showWarningMessage(
            `Delete the user ${node.username} from ${node.connection}?`,
            { modal: true, detail: "Their connections are signed out and their grants are gone." },
            "Delete",
        );
        if (confirmed !== "Delete") {
            return false;
        }
        await this.#use(node.connection, (client) => client.admin().users().delete(node.username));
        this.#output.info(`deleted the user ${node.username} from ${node.connection}`);
        return true;
    }

    async setPassword(node: UserTarget): Promise<boolean> {
        const password = await askNewPassword(node.username);
        if (password === undefined) {
            return false;
        }
        await this.#use(node.connection, (client) => client.admin().users().setPassword(node.username, password));
        this.#output.info(`set the password of ${node.username} on ${node.connection}`);
        return true;
    }

    async changeMyPassword(node: ConnectionTarget | undefined): Promise<boolean> {
        const connection = node?.connection ?? (await pickConnection(this.#connections));
        if (connection === undefined) {
            return false;
        }
        const username = this.#connections.profile(connection).username;
        if (username === undefined) {
            throw new Error(`the connection ${connection} has no username`);
        }
        const current = await vscode.window.showInputBox({
            prompt: `Current password of ${username} on ${connection}`,
            password: true,
            ignoreFocusOut: true,
        });
        const password = current === undefined ? undefined : await askNewPassword(username);
        if (current === undefined || password === undefined) {
            return false;
        }
        await this.#use(connection, (client) => client.changePassword(current, password));
        await this.#connections.rememberPassword(connection, password);
        this.#output.info(`changed the password of ${username} on ${connection}`);
        void vscode.window.showInformationMessage(`Changed the password of ${username} on ${connection}.`);
        return true;
    }

    async editPermissions(node: UserTarget): Promise<void> {
        const document = await vscode.workspace.openTextDocument(permissionUri(node.connection, node.username));
        await vscode.languages.setTextDocumentLanguage(document, "json");
        await vscode.window.showTextDocument(document);
    }

    async setOwners(node: ProjectTarget | undefined): Promise<boolean> {
        const target = node ?? (await pickProject(this.#connections));
        if (target === undefined) {
            return false;
        }
        const users = await this.#use(target.connection, (client) => client.admin().users().list());
        const picked = await vscode.window.showQuickPick(
            users.map((user) => ({
                label: user.username,
                description: user.admin ? "admin" : "",
                picked: user.ownedProjects.includes(target.project),
            })),
            { canPickMany: true, placeHolder: `Owners of ${target.project}` },
        );
        if (picked === undefined) {
            return false;
        }
        const owners = picked.map((entry) => entry.label);
        await this.#use(target.connection, (client) => client.project(target.project).setOwners(owners));
        this.#output.info(`set the owners of ${target.project}@${target.connection} to ${owners.join(", ") || "none"}`);
        return true;
    }

    async dropProject(node: ProjectTarget | undefined): Promise<boolean> {
        const target = node ?? (await pickProject(this.#connections));
        if (
            target === undefined ||
            !(await confirmByName(
                "project",
                target.project,
                "Everything in the project is deleted: collections, procedures, shared modules, resources, entrypoints, middlewares, static mounts, schedules and files.",
            ))
        ) {
            return false;
        }
        await this.#use(target.connection, (client) => client.project(target.project).drop());
        const mirror = this.#mirrors.of(target.connection, target.project);
        const left = mirror === undefined ? "" : ` Its mirror at ${mirror.root} is left on disk.`;
        this.#output.info(`dropped the project ${target.project} on ${target.connection}`);
        void vscode.window.showInformationMessage(`Dropped ${target.project}.${left}`);
        return true;
    }

    async dropCollection(node: CollectionTarget | undefined): Promise<boolean> {
        const target = node ?? (await pickCollection(this.#connections));
        if (
            target === undefined ||
            !(await confirmByName(
                "collection",
                target.collection,
                "Its documents, indexes, schema and triggers are deleted.",
            ))
        ) {
            return false;
        }
        await this.#use(target.connection, (client) =>
            client.project(target.project).collection(target.collection).drop(),
        );
        this.#output.info(`dropped the collection ${target.collection} of ${target.project}@${target.connection}`);
        const mirror = this.#mirrors.of(target.connection, target.project);
        if (mirror !== undefined) {
            await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(mirror.root));
        }
        return true;
    }

    async reindex(node: CollectionTarget | undefined): Promise<void> {
        const target = node ?? (await pickCollection(this.#connections));
        if (target === undefined) {
            return;
        }
        const indexed = await this.#use(target.connection, async (client) =>
            (indexesIn(await client.project(target.project).stats(), target.project).get(target.collection) ?? []).map(
                (index) => index.field,
            ),
        );
        const choice = await vscode.window.showQuickPick([ALL_FIELDS, ...new Set(indexed), PRIMARY_KEY], {
            placeHolder: `Rebuild which index of ${target.collection}?`,
        });
        if (choice === undefined) {
            return;
        }
        const started = Date.now();
        const result = await this.#use(target.connection, (client) => {
            const indexes = client.project(target.project).collection(target.collection).indexes();
            if (choice === PRIMARY_KEY) {
                return indexes.reindexPrimaryKey();
            }
            return choice === ALL_FIELDS ? indexes.reindex() : indexes.reindex(choice);
        });
        const rebuilt = result.rebuiltFields.length === 0 ? "none" : result.rebuiltFields.join(", ");
        const primaryKey =
            result.primaryKeyEntryCount === undefined ? "" : `, ${result.primaryKeyEntryCount} primary key entries`;
        this.#output.show(
            `${target.project}: reindexed ${target.collection} (${choice}) in ${Date.now() - started} ms: rebuilt ${rebuilt}${primaryKey}`,
        );
    }

    async newCollection(node: ProjectTarget | undefined): Promise<boolean> {
        const target = node ?? (await pickProject(this.#connections));
        if (target === undefined) {
            return false;
        }
        const taken = await this.#use(target.connection, (client) => client.project(target.project).listCollections());
        const name = await vscode.window.showInputBox({
            prompt: `Name of the new collection in ${target.project}`,
            validateInput: (value) => collectionNameProblem(value, taken),
        });
        if (name === undefined) {
            return false;
        }
        await this.#use(target.connection, (client) => client.project(target.project).collection(name).create());
        this.#output.info(`created the collection ${name} on ${target.project}@${target.connection}`);
        return true;
    }

    async newSharedModule(mirror: Mirror): Promise<void> {
        const { connection, project } = mirror.state;
        const taken = new Set(
            (await this.#use(connection, (client) => client.sharedModules().list())).map((module) => module.name),
        );
        const name = await vscode.window.showInputBox({
            prompt: "Name of the new shared module",
            validateInput: (value) => sharedModuleNameProblem(value, taken),
        });
        const scope =
            name === undefined
                ? undefined
                : await vscode.window.showQuickPick([`Only ${project}`, "Every project"], {
                      placeHolder: `Who can import shared/${name}?`,
                  });
        if (name === undefined || scope === undefined) {
            return;
        }
        const shared = scope === "Every project" ? { allProjects: true as const } : { projects: [project] };
        await this.#use(connection, (client) =>
            client.sharedModules().save({ name, source: SHARED_TEMPLATE, ...shared, ifVersion: 0 }),
        );
        const path = pathOf({ kind: ItemKind.SHARED_MODULE, name });
        await this.#mirrors.pull(mirror, new Set([path]));
        await vscode.window.showTextDocument(this.#mirrors.uriOf(mirror, path));
    }

    #use<V>(connection: string, action: (client: MppClient) => Promise<V>): Promise<V> {
        return this.#connections.use(connection, action);
    }
}

function sharedModuleNameProblem(value: string, taken: ReadonlySet<string>): string | undefined {
    const problem = nameProblem(value);
    if (problem !== undefined) {
        return problem;
    }
    return taken.has(value) ? `shared/${value} already exists: edit it in the mirror instead` : undefined;
}
