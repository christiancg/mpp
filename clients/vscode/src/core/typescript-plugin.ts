import { join } from "node:path";
import type ts from "typescript";
import { TYPES_FOLDER } from "./js-project.js";

type TypeScript = typeof ts;

const TOP_LEVEL_RETURN = 1108;
const SCRIPT_SUFFIX = ".js";

interface RegionDiagnostics {
    readonly diagnostics: ts.Diagnostic[];
    readonly spans: ts.TextSpan[];
}

interface RegionLanguageService extends ts.LanguageService {
    getRegionSemanticDiagnostics?(fileName: string, ranges: ts.TextRange[]): RegionDiagnostics | undefined;
}

export function withoutTopLevelReturn<D extends { readonly code: number }>(diagnostics: readonly D[]): D[] {
    return diagnostics.filter((diagnostic) => diagnostic.code !== TOP_LEVEL_RETURN);
}

export function checkReturnedExpressions(typescript: TypeScript, program: ts.Program, fileName: string): void {
    const checker = program.getTypeChecker();
    const opensScope = (node: ts.Node): boolean =>
        typescript.isFunctionLike(node) || typescript.isClassStaticBlockDeclaration(node);
    const resolveCalls = (node: ts.Node): void => {
        if (opensScope(node)) {
            return;
        }
        if (typescript.isCallLikeExpression(node)) {
            checker.getResolvedSignature(node);
        }
        typescript.forEachChild(node, resolveCalls);
    };
    const visit = (node: ts.Node): void => {
        if (opensScope(node)) {
            return;
        }
        if (typescript.isReturnStatement(node) && node.expression !== undefined) {
            resolveCalls(node.expression);
            checker.getTypeAtLocation(node.expression);
            return;
        }
        typescript.forEachChild(node, visit);
    };
    const source = program.getSourceFile(fileName);
    if (source !== undefined) {
        visit(source);
    }
}

export function init({ typescript }: { typescript: TypeScript }): ts.server.PluginModule {
    return { create: (info) => decorate(typescript, info) };
}

function decorate(typescript: TypeScript, info: ts.server.PluginCreateInfo): RegionLanguageService {
    const service: RegionLanguageService = info.languageService;
    const types = join(info.project.getCurrentDirectory(), TYPES_FOLDER);
    const prepared = (fileName: string): boolean => {
        if (!fileName.endsWith(SCRIPT_SUFFIX) || !info.serverHost.directoryExists(types)) {
            return false;
        }
        const program = service.getProgram();
        if (program !== undefined) {
            checkReturnedExpressions(typescript, program, fileName);
        }
        return true;
    };
    return {
        ...service,
        getSemanticDiagnostics(fileName) {
            const mirrored = prepared(fileName);
            const found = service.getSemanticDiagnostics(fileName);
            return mirrored ? withoutTopLevelReturn(found) : found;
        },
        getSuggestionDiagnostics(fileName) {
            prepared(fileName);
            return service.getSuggestionDiagnostics(fileName);
        },
        getRegionSemanticDiagnostics(fileName, ranges) {
            const mirrored = prepared(fileName);
            const found = service.getRegionSemanticDiagnostics?.(fileName, ranges);
            return found !== undefined && mirrored
                ? { ...found, diagnostics: withoutTopLevelReturn(found.diagnostics) }
                : found;
        },
    };
}
