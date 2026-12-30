import type { Document } from "mpp-client";

const SECOND_MS = 1000;
const MINUTE_S = 60;
const HOUR_S = 3600;
const DAY_S = 86_400;

function isRecord(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

export function uptimeText(ms: number): string {
    const seconds = Math.floor(ms / SECOND_MS);
    const days = Math.floor(seconds / DAY_S);
    const hours = Math.floor((seconds % DAY_S) / HOUR_S);
    const minutes = Math.floor((seconds % HOUR_S) / MINUTE_S);
    if (days > 0) {
        return `${days}d ${hours}h`;
    }
    if (hours > 0) {
        return `${hours}h ${minutes}m`;
    }
    return minutes > 0 ? `${minutes}m ${seconds % MINUTE_S}s` : `${seconds}s`;
}

function shown(value: unknown): string | undefined {
    return typeof value === "string" || typeof value === "number" || typeof value === "boolean"
        ? String(value)
        : undefined;
}

function line(label: string, value: unknown): string[] {
    const text = shown(value);
    return text === undefined ? [] : [`${label}: ${text}`];
}

function httpLines(http: unknown): string[] {
    if (!isRecord(http)) {
        return ["HTTP: off"];
    }
    return [`HTTP: port ${shown(http.port) ?? "?"}${http.tlsEnabled === true ? " (TLS)" : ""}`];
}

function nodeLines(node: unknown): string[] {
    if (!isRecord(node)) {
        return [];
    }
    const cluster =
        node.clusterEnabled === true
            ? [
                  `Cluster: node ${shown(node.nodeId) ?? "?"}, ${shown(node.aliveMemberCount) ?? "?"} of ${shown(node.expectedSize) ?? "?"} members alive`,
              ]
            : ["Cluster: off"];
    return [...cluster, ...line("Synced writes", node.syncWrites), ...line("TLS", node.tlsEnabled)];
}

export function serverInfoLines(raw: Document): string[] {
    const uptime = typeof raw.uptimeMs === "number" ? [`Uptime: ${uptimeText(raw.uptimeMs)}`] : [];
    const authenticated = raw.version !== undefined;
    return [
        ...line("State", raw.state),
        ...line("Version", raw.version),
        ...line("Protocol", raw.protocolVersion),
        ...line("Storage format", raw.storageFormatVersion),
        ...uptime,
        ...(authenticated ? httpLines(raw.http) : []),
        ...nodeLines(raw.node),
    ];
}
