import { request as httpRequest, type IncomingMessage } from "node:http";
import { request as httpsRequest } from "node:https";

export interface HttpListener {
    readonly port: number;
    readonly tls: boolean;
}

export interface ProbeRequest {
    readonly baseUrl: string;
    readonly method: string;
    readonly path: string;
    readonly headers?: Readonly<Record<string, string>>;
    readonly body?: string;
    readonly timeoutMs?: number;
    readonly ca?: string;
    readonly insecure?: boolean;
}

export interface ProbeResult {
    readonly status: number;
    readonly statusText: string;
    readonly headers: Readonly<Record<string, readonly string[]>>;
    readonly body: Uint8Array;
    readonly truncated: boolean;
    readonly durationMs: number;
}

export class HttpListenerOffError extends Error {
    constructor() {
        super("the server's HTTP listener is off (httpPort is 0), so entrypoints and static mounts cannot be reached");
        this.name = "HttpListenerOffError";
    }
}

export const MAX_DISPLAYED_BODY_BYTES = 1024 * 1024;
const DEFAULT_TIMEOUT_MS = 30_000;
const PARAMETER = /\{([^}]+)}/g;

export function listenerOf(serverInfo: Readonly<Record<string, unknown>>): HttpListener {
    const http = serverInfo.http;
    if (typeof http !== "object" || http === null) {
        throw new HttpListenerOffError();
    }
    const { port, tlsEnabled } = http as Record<string, unknown>;
    if (typeof port !== "number" || port <= 0) {
        throw new HttpListenerOffError();
    }
    return { port, tls: tlsEnabled === true };
}

export function baseUrlOf(host: string, listener: HttpListener): string {
    const bracketed = host.includes(":") ? `[${host}]` : host;
    return `${listener.tls ? "https" : "http"}://${bracketed}:${listener.port}`;
}

export function parametersOf(template: string): string[] {
    return [...template.matchAll(PARAMETER)].map((match) => match[1] ?? "");
}

export function fillPath(template: string, values: Readonly<Record<string, string>>): string {
    return template.replaceAll(PARAMETER, (_, name: string) => encodeURIComponent(values[name] ?? ""));
}

function headersOf(response: IncomingMessage): Record<string, string[]> {
    const headers: Record<string, string[]> = {};
    const raw = response.rawHeaders;
    for (let index = 0; index + 1 < raw.length; index += 2) {
        const name = (raw[index] ?? "").toLowerCase();
        (headers[name] ??= []).push(raw[index + 1] ?? "");
    }
    return headers;
}

function collect(response: IncomingMessage, started: number): Promise<ProbeResult> {
    return new Promise((resolve, reject) => {
        const chunks: Buffer[] = [];
        let size = 0;
        let truncated = false;
        const finish = (): void => {
            resolve({
                status: response.statusCode ?? 0,
                statusText: response.statusMessage ?? "",
                headers: headersOf(response),
                body: new Uint8Array(Buffer.concat(chunks).subarray(0, MAX_DISPLAYED_BODY_BYTES)),
                truncated,
                durationMs: Date.now() - started,
            });
        };
        response.on("data", (chunk: Buffer) => {
            chunks.push(chunk);
            size += chunk.length;
            if (size > MAX_DISPLAYED_BODY_BYTES) {
                truncated = true;
                response.destroy();
                finish();
            }
        });
        response.on("end", finish);
        response.on("error", (failure) => {
            if (!truncated) {
                reject(failure);
            }
        });
    });
}

export function send(probe: ProbeRequest): Promise<ProbeResult> {
    const url = new URL(probe.path, probe.baseUrl);
    const secure = url.protocol === "https:";
    const body = probe.body === undefined ? undefined : Buffer.from(probe.body, "utf8");
    const headers = { ...probe.headers, ...(body === undefined ? {} : { "content-length": String(body.length) }) };
    const started = Date.now();
    return new Promise((resolve, reject) => {
        const options = {
            method: probe.method,
            headers,
            timeout: probe.timeoutMs ?? DEFAULT_TIMEOUT_MS,
            ...(secure
                ? { rejectUnauthorized: probe.insecure !== true, ...(probe.ca === undefined ? {} : { ca: probe.ca }) }
                : {}),
        };
        const outgoing = (secure ? httpsRequest : httpRequest)(url, options, (response) => {
            collect(response, started).then(resolve, reject);
        });
        outgoing.on("timeout", () => {
            outgoing.destroy(new Error(`no response from ${url.origin} within ${options.timeout} ms`));
        });
        outgoing.on("error", reject);
        outgoing.end(body);
    });
}
