import { ConflictError, ForbiddenError, MppError, NotFoundError, type Document, type ResourceInfo } from "mpp-client";
import { resource } from "mpp-client/internal/descriptors.js";

const STOPPED = { state: "STOPPED", startedAt: null, pendingCallCount: 0, lastError: null };

export class FakeResources {
    readonly rows = new Map<string, Document>();
    readonly secrets = new Map<string, unknown>();
    readonly saved: Document[] = [];
    readonly calls: string[] = [];
    valuesForbidden = false;
    forbidden = false;
    failNextList: Error | undefined;

    put(name: string, kind: string, fields: Document = {}, version = 1): void {
        const { value, ...rest } = fields;
        const row: Document = { name, kind, enabled: true, version, updatedBy: "admin", ...rest };
        if (kind === "SECRET") {
            this.secrets.set(name, value);
            row.hasValue = true;
        } else if (kind === "CONFIG") {
            row.value = value ?? null;
        } else if (kind === "SERVICE") {
            row.options ??= {};
            row.exports ??= ["query"];
            row.definer ??= "admin";
            row.instance ??= STOPPED;
        }
        this.rows.set(name, row);
    }

    list(options: { names?: readonly string[]; includeValues?: boolean } = {}): Promise<ResourceInfo[]> {
        this.calls.push(`LIST_RESOURCES ${options.names?.join(",") ?? "*"} ${String(options.includeValues)}`);
        const failure = this.failNextList;
        this.failNextList = undefined;
        if (failure !== undefined) {
            return Promise.reject(failure);
        }
        if (this.forbidden) {
            return Promise.reject(new ForbiddenError("not allowed", { rawCode: "403-1" }));
        }
        if (options.includeValues === true && this.valuesForbidden) {
            return Promise.reject(new ForbiddenError("reading values needs MANAGE", { rawCode: "403-6" }));
        }
        const rows = [...this.rows.values()].filter(
            (row) => options.names === undefined || options.names.includes(row.name as string),
        );
        return Promise.resolve(
            rows.map((row) => {
                const listed: Document = { ...row };
                if (options.includeValues !== true) {
                    delete listed.value;
                    delete listed.source;
                }
                return resource(listed);
            }),
        );
    }

    save(definition: Document): Promise<{ version: number }> {
        this.saved.push(definition);
        const name = definition.name as string;
        const current = this.rows.get(name);
        const version = typeof current?.version === "number" ? current.version : 0;
        if (typeof definition.ifVersion === "number" && definition.ifVersion !== version) {
            return Promise.reject(new ConflictError("modified by someone else", { rawCode: "409-8" }));
        }
        if (current !== undefined && current.kind !== definition.kind) {
            return Promise.reject(new MppError("the kind of a resource cannot change", { rawCode: "400-58" }));
        }
        if (definition.kind === "SECRET" && definition.value === undefined && current === undefined) {
            return Promise.reject(new MppError("a secret needs a value when it is created", { rawCode: "400-58" }));
        }
        const { value } = definition;
        const fields: Document = { ...definition };
        delete fields.ifVersion;
        delete fields.value;
        const kept = definition.kind === "SECRET" && value === undefined ? this.secrets.get(name) : value;
        this.put(
            name,
            definition.kind as string,
            { ...fields, value: (kept ?? null) as Document[string] },
            version + 1,
        );
        return Promise.resolve({ version: version + 1 });
    }

    delete(name: string): Promise<void> {
        if (!this.rows.delete(name)) {
            return Promise.reject(new NotFoundError("Resource not found", { rawCode: "404-16" }));
        }
        this.secrets.delete(name);
        return Promise.resolve();
    }
}
