import type { ResourceReference } from "./resource-references.js";

export interface KnownResource {
    readonly kind: string;
    readonly enabled: boolean;
}

export const ResourceProblemCode = { NOT_PULLED: "resource-not-pulled", WILL_THROW: "resource-will-throw" } as const;
export type ResourceProblemCode = (typeof ResourceProblemCode)[keyof typeof ResourceProblemCode];

export interface ResourceProblem {
    readonly reference: ResourceReference;
    readonly code: ResourceProblemCode;
    readonly message: string;
}

const SERVICE = "SERVICE";

function willThrow(reference: ResourceReference, message: string): ResourceProblem {
    return { reference, code: ResourceProblemCode.WILL_THROW, message };
}

function notAService(reference: ResourceReference, kind: string, where: string): ResourceProblem {
    return willThrow(
        reference,
        `'${reference.name}' is a ${kind.toLowerCase()} ${where}, not a service, so resources.instantiate throws when the script runs`,
    );
}

function problemWithServer(
    reference: ResourceReference,
    known: KnownResource | undefined,
    project: string,
): ResourceProblem | undefined {
    const where = `on ${project}`;
    if (known === undefined) {
        return willThrow(
            reference,
            `No resource '${reference.name}' ${where}, so resources.${reference.call} throws when the script runs`,
        );
    }
    if (!known.enabled) {
        return willThrow(
            reference,
            `'${reference.name}' is disabled ${where}, so resources.${reference.call} throws when the script runs`,
        );
    }
    if (reference.call === "instantiate" && known.kind !== SERVICE) {
        return notAService(reference, known.kind, where);
    }
    return {
        reference,
        code: ResourceProblemCode.NOT_PULLED,
        message: `'${reference.name}' is ${where} but not in this mirror: pull to type it`,
    };
}

export function resourceProblems(
    references: readonly ResourceReference[],
    mirrored: ReadonlyMap<string, string>,
    server: ReadonlyMap<string, KnownResource> | undefined,
    project: string,
): ResourceProblem[] {
    return references.flatMap((reference): ResourceProblem[] => {
        const kind = mirrored.get(reference.name);
        if (kind !== undefined) {
            return reference.call === "instantiate" && kind !== SERVICE
                ? [notAService(reference, kind, "in this mirror")]
                : [];
        }
        const problem =
            server === undefined ? undefined : problemWithServer(reference, server.get(reference.name), project);
        return problem === undefined ? [] : [problem];
    });
}
