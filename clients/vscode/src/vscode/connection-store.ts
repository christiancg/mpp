import { readFile } from "node:fs/promises";
import { isAbsolute, join } from "node:path";
import { AuthenticationError, MppClient, type ServerInfo } from "mpp-client";
import * as vscode from "vscode";
import {
    changedProfiles,
    DEFAULT_PORT,
    hostProblem,
    nameProblem,
    parseProfiles,
    portProblem,
    settingsFor,
    type ConnectionProfile,
} from "../core/connections.js";
import { Sessions } from "../core/sessions.js";

const SECTION = "mpp";
const PASSWORD_KEY = "mpp.password.";

export class ConnectionStore implements vscode.Disposable {
    readonly #secrets: vscode.SecretStorage;
    readonly #opened = new vscode.EventEmitter<string>();
    readonly onDidOpen = this.#opened.event;
    readonly #sessions = new Sessions<MppClient>(
        (name) => this.#connect(name),
        (name) => {
            this.#opened.fire(name);
        },
    );
    readonly #changed = new vscode.EventEmitter<void>();
    readonly onDidChange = this.#changed.event;
    readonly #configurationListener: vscode.Disposable;
    #known: readonly ConnectionProfile[];

    constructor(secrets: vscode.SecretStorage) {
        this.#secrets = secrets;
        this.#known = this.profiles();
        this.#configurationListener = vscode.workspace.onDidChangeConfiguration((change) => {
            if (change.affectsConfiguration(`${SECTION}.connections`)) {
                const current = this.profiles();
                const changed = changedProfiles(this.#known, current);
                this.#known = current;
                void Promise.all(changed.map((name) => this.#sessions.drop(name))).then(() => {
                    this.#changed.fire();
                });
            }
        });
    }

    static flag(key: string, fallback: boolean): boolean {
        return vscode.workspace.getConfiguration(SECTION).get<boolean>(key, fallback);
    }

    static number(key: string, fallback: number): number {
        return vscode.workspace.getConfiguration(SECTION).get<number>(key, fallback);
    }

    profiles(): readonly ConnectionProfile[] {
        return parseProfiles(vscode.workspace.getConfiguration(SECTION).get("connections")).profiles;
    }

    problems(): readonly string[] {
        return parseProfiles(vscode.workspace.getConfiguration(SECTION).get("connections")).problems;
    }

    profile(name: string): ConnectionProfile {
        const found = this.profiles().find((profile) => profile.name === name);
        if (found === undefined) {
            throw new Error(`there is no MPP connection named "${name}" in the mpp.connections setting`);
        }
        return found;
    }

    isOpen(name: string): boolean {
        return this.#sessions.isOpen(name);
    }

    async use<V>(name: string, action: (client: MppClient) => Promise<V>): Promise<V> {
        try {
            return await this.#sessions.use(name, action);
        } catch (failure) {
            if (failure instanceof AuthenticationError) {
                await this.#secrets.delete(PASSWORD_KEY + name);
            }
            throw failure;
        }
    }

    async open(name: string, requestTimeoutMs?: number): Promise<MppClient> {
        try {
            return await this.#connect(name, requestTimeoutMs);
        } catch (failure) {
            if (failure instanceof AuthenticationError) {
                await this.#secrets.delete(PASSWORD_KEY + name);
            }
            throw failure;
        }
    }

    serverInfo(name: string): Promise<ServerInfo> {
        return this.use(name, (client) => client.serverInfo());
    }

    async add(): Promise<string | undefined> {
        const known = this.profiles();
        const name = await vscode.window.showInputBox({
            prompt: "A name for the connection",
            value: "local",
            validateInput: (text) => nameProblem(text, known),
        });
        const host =
            name === undefined
                ? undefined
                : await vscode.window.showInputBox({ prompt: "Host", value: "localhost", validateInput: hostProblem });
        const port =
            host === undefined
                ? undefined
                : await vscode.window.showInputBox({
                      prompt: "Port",
                      value: String(DEFAULT_PORT),
                      validateInput: portProblem,
                  });
        const username =
            port === undefined ? undefined : await vscode.window.showInputBox({ prompt: "Username", value: "admin" });
        if (name === undefined || host === undefined || port === undefined || username === undefined) {
            return undefined;
        }
        await this.#askPassword(name.trim());
        const configuration = vscode.workspace.getConfiguration(SECTION);
        const existing = configuration.get<unknown[]>("connections", []);
        const entry = { name: name.trim(), host: host.trim(), port: Number(port.trim()), username, tls: false };
        await configuration.update("connections", [...existing, entry], vscode.ConfigurationTarget.Global);
        return name;
    }

    async rememberPassword(name: string, password: string): Promise<void> {
        await this.#secrets.store(PASSWORD_KEY + name, password);
        await this.#sessions.drop(name);
    }

    async forgetPassword(name: string): Promise<void> {
        await this.#secrets.delete(PASSWORD_KEY + name);
        await this.#sessions.drop(name);
        this.#changed.fire();
    }

    async reset(name: string): Promise<void> {
        await this.#sessions.drop(name);
        this.#changed.fire();
    }

    dispose(): void {
        this.#configurationListener.dispose();
        this.#changed.dispose();
        this.#opened.dispose();
        void this.#sessions.closeAll();
    }

    async #askPassword(name: string): Promise<string | undefined> {
        const password = await vscode.window.showInputBox({
            prompt: `Password for the MPP connection "${name}"`,
            password: true,
            ignoreFocusOut: true,
            validateInput: (text) => (text === "" ? "the password can't be empty" : undefined),
        });
        if (password !== undefined && password !== "") {
            await this.#secrets.store(PASSWORD_KEY + name, password);
        }
        return password;
    }

    async #connect(name: string, requestTimeoutMs?: number): Promise<MppClient> {
        const profile = this.profile(name);
        let password: string | undefined;
        if (profile.username !== undefined) {
            password = (await this.#secrets.get(PASSWORD_KEY + name)) ?? (await this.#askPassword(name));
            if (password === undefined) {
                throw new Error(`no password given for the MPP connection "${name}"`);
            }
        }
        const ca =
            profile.caFile === undefined ? undefined : await readFile(ConnectionStore.#resolve(profile.caFile), "utf8");
        const timeout = requestTimeoutMs ?? ConnectionStore.number("requestTimeoutMs", 60_000);
        return MppClient.connect(settingsFor(profile, password, ca, timeout));
    }

    static #resolve(path: string): string {
        const folder = vscode.workspace.workspaceFolders?.[0];
        return isAbsolute(path) || folder === undefined ? path : join(folder.uri.fsPath, path);
    }

    async caOf(name: string): Promise<string | undefined> {
        const caFile = this.profile(name).caFile;
        return caFile === undefined ? undefined : readFile(ConnectionStore.#resolve(caFile), "utf8");
    }
}
