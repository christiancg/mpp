import type { MidOperation } from "../query/types.js";

const BUILT = new WeakSet<object>();

export function midOperation(operation: MidOperation): MidOperation {
    BUILT.add(operation);
    return Object.freeze(operation);
}

export function isMidOperation(value: unknown): value is MidOperation {
    return typeof value === "object" && value !== null && BUILT.has(value);
}
