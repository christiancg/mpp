import type { ClientSettings } from "mpp-client";

export interface ConnectionProfile {
    readonly name: string;
    readonly host: string;
    readonly port: number;
    readonly username: string | undefined;
    readonly tls: boolean;
    readonly caFile: string | undefined;
    readonly insecure: boolean;
}

export interface ParsedProfiles {
    readonly profiles: readonly ConnectionProfile[];
    readonly problems: readonly string[];
}

export const DEFAULT_PORT = 8989;
const MAX_PORT = 65_535;
const POOL_SIZE = 4;

function optionalText(value: unknown): string | undefined {
    return typeof value === "string" && value.trim() !== "" ? value.trim() : undefined;
}

function profileOf(raw: unknown, index: number): ConnectionProfile | string {
    if (typeof raw !== "object" || raw === null) {
        return `connection ${index + 1} is not an object`;
    }
    const fields = raw as Record<string, unknown>;
    const name = optionalText(fields.name);
    if (name === undefined) {
        return `connection ${index + 1} has no name`;
    }
    const host = optionalText(fields.host);
    if (host === undefined) {
        return `connection "${name}" has no host`;
    }
    const port = fields.port === undefined ? DEFAULT_PORT : fields.port;
    if (typeof port !== "number" || !Number.isInteger(port) || port < 1 || port > MAX_PORT) {
        return `connection "${name}" has an invalid port: ${JSON.stringify(port)}`;
    }
    return {
        name,
        host,
        port,
        username: optionalText(fields.username),
        tls: fields.tls === true,
        caFile: optionalText(fields.caFile),
        insecure: fields.insecure === true,
    };
}

export function parseProfiles(raw: unknown): ParsedProfiles {
    const listed = Array.isArray(raw) ? (raw as unknown[]) : [];
    const profiles: ConnectionProfile[] = [];
    const problems: string[] = raw === undefined || Array.isArray(raw) ? [] : ["mpp.connections must be an array"];
    listed.forEach((item, index) => {
        const parsed = profileOf(item, index);
        if (typeof parsed === "string") {
            problems.push(parsed);
        } else if (profiles.some((profile) => profile.name === parsed.name)) {
            problems.push(`connection "${parsed.name}" is defined twice`);
        } else {
            profiles.push(parsed);
        }
    });
    return { profiles, problems };
}

export function settingsFor(
    profile: ConnectionProfile,
    password: string | undefined,
    ca: string | undefined,
    requestTimeoutMs: number,
): ClientSettings {
    const settings: ClientSettings = {
        hosts: [{ host: profile.host, port: profile.port }],
        poolSize: POOL_SIZE,
        requestTimeoutMs,
    };
    const credentials =
        profile.username === undefined ? {} : { credentials: { username: profile.username, password: password ?? "" } };
    const tls = profile.tls
        ? { tls: { insecure: profile.insecure, servername: profile.host, ...(ca === undefined ? {} : { ca }) } }
        : {};
    return { ...settings, ...credentials, ...tls };
}

export function changedProfiles(before: readonly ConnectionProfile[], after: readonly ConnectionProfile[]): string[] {
    const now = new Map(after.map((profile) => [profile.name, JSON.stringify(profile)]));
    return before.filter((profile) => now.get(profile.name) !== JSON.stringify(profile)).map((profile) => profile.name);
}

export function portProblem(text: string): string | undefined {
    const port = Number(text.trim());
    return /^\d+$/.test(text.trim()) && port >= 1 && port <= MAX_PORT
        ? undefined
        : `the port must be a whole number from 1 to ${MAX_PORT}`;
}

export function nameProblem(text: string, existing: readonly ConnectionProfile[]): string | undefined {
    const name = text.trim();
    if (name === "") {
        return "the connection needs a name";
    }
    return existing.some((profile) => profile.name === name)
        ? `there is already a connection named "${name}"`
        : undefined;
}

export function hostProblem(text: string): string | undefined {
    return text.trim() === "" ? "the connection needs a host" : undefined;
}
