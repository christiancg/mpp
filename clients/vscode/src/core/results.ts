import type { ScriptResult } from "mpp-client";
import { toPlain } from "./codecs.js";
import type { ProbeResult } from "./http-probe.js";

const LANGUAGE_BY_MEDIA_TYPE: readonly (readonly [RegExp, string])[] = [
    [/json/, "json"],
    [/html/, "html"],
    [/xml/, "xml"],
    [/css/, "css"],
    [/javascript/, "javascript"],
    [/markdown/, "markdown"],
];

export function describeValue(value: unknown): string {
    if (value === undefined) {
        return "undefined";
    }
    return JSON.stringify(toPlain(value), undefined, 2);
}

export function formatScriptResult(title: string, result: ScriptResult, durationMs: number): string {
    const lines = [`${title} (${durationMs} ms${result.runId === undefined ? "" : `, run ${result.runId}`})`];
    lines.push("value:", describeValue(result.value));
    if (result.logs.length > 0) {
        lines.push("logs:", ...result.logs.map((line) => `  ${line}`));
    }
    if (result.logsTruncated) {
        lines.push("  (logs truncated by the server)");
    }
    return lines.join("\n");
}

export function languageOf(contentType: string | undefined): string {
    const lowered = (contentType ?? "").toLowerCase();
    return LANGUAGE_BY_MEDIA_TYPE.find(([pattern]) => pattern.test(lowered))?.[1] ?? "plaintext";
}

export function formatProbeResult(method: string, url: string, result: ProbeResult): string {
    const headerLines = Object.entries(result.headers).flatMap(([name, values]) =>
        values.map((value) => `${name}: ${value}`),
    );
    const body = Buffer.from(result.body).toString("utf8");
    const truncation = result.truncated ? ["", `(body truncated to ${result.body.length} bytes)`] : [];
    return [
        `${method} ${url}`,
        `${result.status} ${result.statusText} (${result.durationMs} ms)`,
        ...headerLines,
        "",
        body,
        ...truncation,
    ].join("\n");
}
