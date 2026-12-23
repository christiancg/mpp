import { strict as assert } from "node:assert";
import * as vscode from "vscode";

type Dialog = "showInputBox" | "showQuickPick" | "showWarningMessage" | "showErrorMessage" | "showInformationMessage";

export interface Seen {
    readonly inputs: vscode.InputBoxOptions[];
    readonly picks: unknown[];
    readonly warnings: string[];
    readonly errors: string[];
    readonly infos: string[];
}

export async function withAnswers(answers: unknown[], body: () => Thenable<unknown>): Promise<Seen> {
    const window = vscode.window as unknown as Record<Dialog, (...args: unknown[]) => Thenable<unknown>>;
    const saved = {
        showInputBox: window.showInputBox,
        showQuickPick: window.showQuickPick,
        showWarningMessage: window.showWarningMessage,
        showErrorMessage: window.showErrorMessage,
        showInformationMessage: window.showInformationMessage,
    };
    const seen: Seen = { inputs: [], picks: [], warnings: [], errors: [], infos: [] };
    const next = () => Promise.resolve(answers.shift());
    window.showInputBox = (options: unknown) => {
        seen.inputs.push(options as vscode.InputBoxOptions);
        return next();
    };
    window.showQuickPick = (items: unknown) => {
        seen.picks.push(items);
        return next();
    };
    window.showWarningMessage = (message: unknown) => {
        seen.warnings.push(String(message));
        return next();
    };
    window.showErrorMessage = (message: unknown) => {
        seen.errors.push(String(message));
        return Promise.resolve(undefined);
    };
    window.showInformationMessage = (message: unknown) => {
        seen.infos.push(String(message));
        return Promise.resolve(undefined);
    };
    try {
        await body();
    } finally {
        Object.assign(window, saved);
    }
    return seen;
}

export function firstInput(seen: Seen): vscode.InputBoxOptions {
    const [box] = seen.inputs;
    assert.ok(box, "an input box was shown");
    return box;
}
