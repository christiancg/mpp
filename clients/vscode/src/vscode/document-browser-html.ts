import { randomBytes } from "node:crypto";
import type { BrowserState } from "../core/browser-messages.js";

export interface PageSources {
    readonly cspSource: string;
    readonly scriptUri: string;
}

function escaped(text: string): string {
    return text.replaceAll("&", "&amp;").replaceAll('"', "&quot;").replaceAll("<", "&lt;").replaceAll(">", "&gt;");
}

const STYLE = `
body { font-family: var(--vscode-font-family); font-size: var(--vscode-font-size); color: var(--vscode-foreground);
  background: var(--vscode-editor-background); padding: 0 12px 12px; }
button { background: var(--vscode-button-background); color: var(--vscode-button-foreground); border: none;
  padding: 3px 10px; cursor: pointer; }
button:hover { background: var(--vscode-button-hoverBackground); }
button.secondary { background: var(--vscode-button-secondaryBackground); color: var(--vscode-button-secondaryForeground); }
button:disabled { opacity: 0.5; cursor: default; }
input, select, textarea { background: var(--vscode-input-background); color: var(--vscode-input-foreground);
  border: 1px solid var(--vscode-input-border, transparent); padding: 2px 4px; font-family: inherit; }
textarea { width: 100%; box-sizing: border-box; font-family: var(--vscode-editor-font-family); }
.tabs { display: flex; gap: 4px; margin: 8px 0; }
.tabs button.active { outline: 1px solid var(--vscode-focusBorder); }
.row { display: flex; gap: 6px; align-items: center; margin: 4px 0; flex-wrap: wrap; }
.status { color: var(--vscode-descriptionForeground); margin: 6px 0; }
.error { color: var(--vscode-errorForeground); white-space: pre-wrap; }
.notice { color: var(--vscode-notificationsInfoIcon-foreground); }
.results { overflow: auto; max-height: 70vh; }
table { border-collapse: collapse; width: max-content; }
th, td { border: 1px solid var(--vscode-panel-border); padding: 2px 6px; text-align: left; vertical-align: top;
  max-width: 360px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
th { position: sticky; top: 0; background: var(--vscode-editor-background); }
td.actions { white-space: nowrap; }
td.actions button { padding: 0 6px; margin-right: 2px; }
pre { font-family: var(--vscode-editor-font-family); white-space: pre-wrap; }
.hidden { display: none; }
`;

export function browserHtml(sources: PageSources, state: BrowserState): string {
    const nonce = randomBytes(16).toString("base64");
    const policy = [
        "default-src 'none'",
        `script-src 'nonce-${nonce}'`,
        `style-src ${sources.cspSource} 'unsafe-inline'`,
    ].join("; ");
    return `<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta http-equiv="Content-Security-Policy" content="${policy}">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>${escaped(state.title)}</title>
<style>${STYLE}</style>
</head>
<body data-state="${escaped(JSON.stringify(state))}">
<div id="app"></div>
<script nonce="${nonce}" src="${escaped(sources.scriptUri)}"></script>
</body>
</html>`;
}
