import type { AnalyzeResult } from "mpp-client";
import { prettyJson } from "./codecs.js";

export function explainText(result: AnalyzeResult): string {
    return prettyJson({ analysis: result.analysis, results: result.results });
}
