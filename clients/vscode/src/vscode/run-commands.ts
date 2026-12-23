import { TriggerEvent, type Document } from "mpp-client";
import * as vscode from "vscode";
import { ClientGateway } from "../core/catalogue.js";
import { decodeDefinition, fromPlain, prettyJson } from "../core/codecs.js";
import { baseUrlOf, fillPath, listenerOf, parametersOf, send } from "../core/http-probe.js";
import { ItemKind, type MirrorItem } from "../core/layout.js";
import { explainText } from "../core/explain.js";
import { serverInfoLines } from "../core/server-info.js";
import { queryFile, type QueryFile } from "../core/query.js";
import { formatProbeResult, formatScriptResult, languageOf } from "../core/results.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Mirrors } from "./mirrors.js";
import type { Output } from "./output.js";
import { targetOf, textOfTarget, type Target } from "./targets.js";

const BODY_METHODS = new Set(["POST", "PUT", "PATCH", "QUERY"]);

export class RunCommands {
    readonly #connections: ConnectionStore;
    readonly #mirrors: Mirrors;
    readonly #output: Output;
    readonly #memory: vscode.Memento;

    constructor(connections: ConnectionStore, mirrors: Mirrors, output: Output, memory: vscode.Memento) {
        this.#connections = connections;
        this.#mirrors = mirrors;
        this.#output = output;
        this.#memory = memory;
    }

    async callProcedure(argument: unknown): Promise<void> {
        const target = await this.#target(argument, ItemKind.PROCEDURE);
        if (target?.item === undefined) {
            return;
        }
        const name = target.item.name;
        const key = `mpp.args/${target.connection}/${target.project}/${name}`;
        const typed = await vscode.window.showInputBox({
            prompt: `Arguments for ${name} (a JSON object)`,
            value: this.#memory.get<string>(key, "{}"),
            validateInput: (value) =>
                RunCommands.#argumentsOf(value) === undefined ? "must be a JSON object" : undefined,
        });
        const args = typed === undefined ? undefined : RunCommands.#argumentsOf(typed);
        if (typed === undefined || args === undefined) {
            return;
        }
        await this.#memory.update(key, typed);
        const started = Date.now();
        const result = await this.#connections.use(target.connection, (client) =>
            client.project(target.project).procedures().call(name, args),
        );
        this.#output.show(formatScriptResult(`${target.project}: ${name}`, result, Date.now() - started));
    }

    async runScript(argument: unknown): Promise<void> {
        const editor = vscode.window.activeTextEditor;
        const target = await targetOf(argument, this.#mirrors, this.#connections);
        if (editor === undefined || target === undefined) {
            return;
        }
        const selected = editor.document.getText(editor.selection);
        const script = selected.trim() === "" ? editor.document.getText() : selected;
        const started = Date.now();
        const result = await this.#connections.use(target.connection, (client) =>
            client.project(target.project).runScript(script),
        );
        this.#output.show(formatScriptResult(`${target.project}: script`, result, Date.now() - started));
    }

    async runQuery(argument: unknown): Promise<void> {
        const query = await this.#queryOf(argument);
        if (query === undefined) {
            return;
        }
        const rows = await this.#connections.use(query.connection, (client) =>
            client
                .project(query.project)
                .collection(query.file.collection)
                .query()
                .raw(...query.file.steps)
                .toDocuments(),
        );
        await this.#output.openReadOnly(`${query.file.collection}.json`, prettyJson(rows), "json");
    }

    async explainQuery(argument: unknown): Promise<void> {
        const query = await this.#queryOf(argument);
        if (query === undefined) {
            return;
        }
        const result = await this.#connections.use(query.connection, (client) =>
            client
                .project(query.project)
                .collection(query.file.collection)
                .query()
                .raw(...query.file.steps)
                .analyze(),
        );
        await this.#output.openReadOnly(`${query.file.collection}.explain.json`, explainText(result), "json");
    }

    async #queryOf(argument: unknown): Promise<(Target & { readonly file: QueryFile }) | undefined> {
        const editor = vscode.window.activeTextEditor;
        const target = await targetOf(argument, this.#mirrors, this.#connections);
        if (editor === undefined || target === undefined) {
            return undefined;
        }
        return { ...target, file: queryFile(editor.document.getText()) };
    }

    async showServerInfo(node: { readonly connection: string }): Promise<void> {
        const info = await this.#connections.serverInfo(node.connection);
        this.#output.show([`${node.connection}:`, ...serverInfoLines(info.raw).map((line) => `  ${line}`)].join("\n"));
    }

    async testTrigger(argument: unknown): Promise<void> {
        const target = await this.#target(argument, ItemKind.TRIGGER);
        const item = target?.item;
        if (target === undefined || item?.collection === undefined) {
            return;
        }
        const triggers = await this.#connections.use(target.connection, (client) =>
            client
                .project(target.project)
                .collection(item.collection ?? "")
                .triggers()
                .list(),
        );
        const events = triggers.find((trigger) => trigger.name === item.name)?.events;
        if (events === undefined) {
            throw new Error(`${item.collection} has no trigger ${item.name} on the server yet: push it first`);
        }
        const event = await vscode.window.showQuickPick([...events], {
            placeHolder: `Test ${item.name} on which event?`,
        });
        const chosen = Object.values(TriggerEvent).find((candidate) => candidate === event);
        if (chosen === undefined) {
            return;
        }
        const key = `mpp.sample/${target.connection}/${target.project}/${item.collection}/${item.name}`;
        const typed = await vscode.window.showInputBox({
            prompt: `A sample ${item.collection} document for ${item.name} (a JSON object)`,
            value: this.#memory.get<string>(key, "{}"),
            validateInput: (value) =>
                RunCommands.#argumentsOf(value) === undefined ? "must be a JSON object" : undefined,
        });
        const sample = typed === undefined ? undefined : RunCommands.#argumentsOf(typed);
        if (typed === undefined || sample === undefined) {
            return;
        }
        await this.#memory.update(key, typed);
        const result = await this.#connections.use(target.connection, (client) =>
            client
                .project(target.project)
                .collection(item.collection ?? "")
                .triggers()
                .test(item.name, chosen, sample),
        );
        await this.#output.openReadOnly(`${item.name} ${chosen}.json`, prettyJson(result), "json");
    }

    async sendRequest(argument: unknown): Promise<void> {
        const target = await this.#target(argument, ItemKind.ENTRYPOINT);
        if (target?.item === undefined) {
            return;
        }
        const definition = await this.#definition(target, target.item);
        const method = String(definition.method);
        const template = `/${target.project}${String(definition.path)}`;
        const values: Record<string, string> = {};
        for (const parameter of parametersOf(template)) {
            const value = await vscode.window.showInputBox({ prompt: `Value of {${parameter}}` });
            if (value === undefined) {
                return;
            }
            values[parameter] = value;
        }
        const body = BODY_METHODS.has(method)
            ? await vscode.window.showInputBox({ prompt: `${method} body (JSON)`, value: "{}" })
            : undefined;
        if (BODY_METHODS.has(method) && body === undefined) {
            return;
        }
        const baseUrl = await this.#baseUrl(target.connection);
        const path = fillPath(template, values);
        const ca = await this.#connections.caOf(target.connection);
        const result = await send({
            baseUrl,
            method,
            path,
            ...(body === undefined ? {} : { body, headers: { "content-type": "application/json" } }),
            ...(ca === undefined ? {} : { ca }),
            insecure: this.#connections.profile(target.connection).insecure,
        });
        this.#output.show(formatProbeResult(method, `${baseUrl}${path}`, { ...result, body: new Uint8Array() }));
        await this.#output.openReadOnly(
            `${target.item.name} ${result.status}`,
            Buffer.from(result.body).toString("utf8"),
            languageOf(result.headers["content-type"]?.[0]),
        );
    }

    async openMount(argument: unknown): Promise<void> {
        const target = await this.#target(argument, ItemKind.MOUNT);
        if (target?.item === undefined) {
            return;
        }
        const definition = await this.#definition(target, target.item);
        const url = `${await this.#baseUrl(target.connection)}/${target.project}${String(definition.pathPrefix)}`;
        await vscode.env.openExternal(vscode.Uri.parse(url));
    }

    async #target(argument: unknown, kind: ItemKind): Promise<Target | undefined> {
        const target = await targetOf(argument, this.#mirrors, this.#connections);
        if (target !== undefined && target.item?.kind !== kind) {
            throw new Error(`this is not a ${kind}`);
        }
        return target;
    }

    async #definition(target: Target, item: MirrorItem): Promise<Record<string, unknown>> {
        const text = await textOfTarget(target, () =>
            this.#connections.use(target.connection, (client) => ClientGateway.of(client, target.project).read(item)),
        );
        if (item.kind !== ItemKind.ENTRYPOINT && item.kind !== ItemKind.MOUNT) {
            throw new Error(`${item.name} is not an entrypoint or a mount`);
        }
        return decodeDefinition(item.kind, item, text);
    }

    async #baseUrl(connection: string): Promise<string> {
        const info = await this.#connections.serverInfo(connection);
        return baseUrlOf(this.#connections.profile(connection).host, listenerOf(info.raw));
    }

    static #argumentsOf(text: string): Document | undefined {
        try {
            const parsed: unknown = JSON.parse(text);
            return typeof parsed === "object" && parsed !== null && !Array.isArray(parsed)
                ? (fromPlain(parsed) as Document)
                : undefined;
        } catch {
            return undefined;
        }
    }
}
