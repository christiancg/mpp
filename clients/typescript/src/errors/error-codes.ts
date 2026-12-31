import type { Status } from "../protocol/status.js";
import { CATALOGUE } from "./error-catalogue.js";

export interface ErrorCodeDetails {
    readonly name: string;
    readonly code: string;
    readonly status: Status;
    readonly retryable: boolean;
    readonly message: string | null;
}

type CatalogueEntry = (typeof CATALOGUE)[number];

export const ErrorCode = Object.freeze(Object.fromEntries(CATALOGUE.map(([name, code]) => [name, code]))) as {
    readonly [Entry in CatalogueEntry as Entry[0]]: Entry[1];
};

export type ErrorCode = CatalogueEntry[1];

export const ERROR_CODES: readonly ErrorCodeDetails[] = Object.freeze(
    CATALOGUE.map(([name, code, status, retryable, message]) =>
        Object.freeze({ name, code, status, retryable, message }),
    ),
);

const BY_CODE = new Map(ERROR_CODES.map((details) => [details.code, details]));

export const RETRYABLE_CODES: ReadonlySet<string> = new Set(
    ERROR_CODES.filter((details) => details.retryable).map((details) => details.code),
);

export function errorCodeDetails(code: string | undefined): ErrorCodeDetails | undefined {
    return code === undefined ? undefined : BY_CODE.get(code);
}
