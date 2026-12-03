import * as vscode from "vscode";

const RESPONSE_SCHEME = "mpp-response";

export class Output implements vscode.Disposable, vscode.TextDocumentContentProvider {
    readonly channel = vscode.window.createOutputChannel("MPP", { log: true });
    readonly #responses = new Map<string, string>();
    readonly #registration = vscode.workspace.registerTextDocumentContentProvider(RESPONSE_SCHEME, this);
    #sequence = 0;

    show(text: string): void {
        this.channel.appendLine(text);
        this.channel.show(true);
    }

    info(text: string): void {
        this.channel.info(text);
    }

    fail(context: string, failure: unknown): void {
        const message = failure instanceof Error ? failure.message : String(failure);
        this.channel.error(`${context}: ${message}`);
        void vscode.window.showErrorMessage(`${context}: ${message}`, "Show Output").then((choice) => {
            if (choice !== undefined) {
                this.channel.show(true);
            }
        });
    }

    async openReadOnly(title: string, text: string, language: string): Promise<void> {
        this.#sequence += 1;
        const uri = vscode.Uri.from({ scheme: RESPONSE_SCHEME, path: `/${this.#sequence}/${title}` });
        this.#responses.set(uri.toString(), text);
        const document = await vscode.workspace.openTextDocument(uri);
        await vscode.languages.setTextDocumentLanguage(document, language);
        await vscode.window.showTextDocument(document, { preview: true, viewColumn: vscode.ViewColumn.Beside });
    }

    provideTextDocumentContent(uri: vscode.Uri): string {
        return this.#responses.get(uri.toString()) ?? "";
    }

    dispose(): void {
        this.#registration.dispose();
        this.channel.dispose();
    }
}

export async function guarded(output: Output, context: string, action: () => Promise<void>): Promise<void> {
    try {
        await action();
    } catch (failure) {
        output.fail(context, failure);
    }
}
