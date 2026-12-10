export interface DiscoveredTest {
    readonly path: readonly string[];
    readonly line: number;
    readonly kind: "suite" | "test";
}

const CALLEES: Readonly<Record<string, DiscoveredTest["kind"]>> = {
    describe: "suite",
    suite: "suite",
    test: "test",
    it: "test",
};
const MODIFIERS = new Set(["skip", "only", "todo"]);
const IDENTIFIER_START = /[A-Za-z_$]/;
const IDENTIFIER_PART = /[A-Za-z0-9_$]/;
const KEYWORDS_BEFORE_EXPRESSION = new Set([
    "return",
    "typeof",
    "instanceof",
    "in",
    "of",
    "new",
    "delete",
    "void",
    "throw",
    "case",
    "do",
    "else",
    "yield",
    "await",
]);
const SIMPLE_ESCAPES: Readonly<Record<string, string>> = {
    n: "\n",
    r: "\r",
    t: "\t",
    b: "\b",
    f: "\f",
    v: "\v",
    "0": "\0",
};

interface Open {
    readonly depth: number;
    readonly name: string;
}

type Previous = "none" | "value" | "operator" | "dot";

class Scanner {
    readonly #source: string;
    readonly #found: DiscoveredTest[] = [];
    readonly #open: Open[] = [];
    readonly #templates: number[] = [];
    #position = 0;
    #line = 1;
    #depth = 0;
    #previous: Previous = "none";

    constructor(source: string) {
        this.#source = source;
    }

    scan(): DiscoveredTest[] {
        while (this.#position < this.#source.length) {
            this.#step();
        }
        return this.#found;
    }

    #step(): void {
        const char = this.#source.charAt(this.#position);
        const next = this.#source.charAt(this.#position + 1);
        if (char === "/" && next === "/") {
            this.#skipLineComment();
        } else if (char === "/" && next === "*") {
            this.#skipBlockComment();
        } else if (char === '"' || char === "'") {
            this.#readString(char);
            this.#previous = "value";
        } else if (char === "`") {
            this.#position++;
            this.#readTemplate();
        } else if (char === "/") {
            this.#slash();
        } else if (IDENTIFIER_START.test(char)) {
            this.#word();
        } else {
            this.#punctuation(char);
        }
    }

    #punctuation(char: string): void {
        this.#position++;
        if (char === "\n") {
            this.#line++;
            return;
        }
        if (char.trim() === "") {
            return;
        }
        if (char === "(" || char === "[" || char === "{") {
            this.#depth++;
            this.#previous = "operator";
            return;
        }
        if (char === "}" && this.#templates.at(-1) === this.#depth) {
            this.#templates.pop();
            this.#close();
            this.#readTemplate();
            return;
        }
        if (char === ")" || char === "]" || char === "}") {
            this.#close();
            this.#previous = char === "}" ? "operator" : "value";
            return;
        }
        this.#previous = char === "." ? "dot" : /[0-9]/.test(char) ? "value" : "operator";
    }

    #close(): void {
        this.#depth = Math.max(0, this.#depth - 1);
        while (this.#open.length > 0 && (this.#open.at(-1)?.depth ?? 0) > this.#depth) {
            this.#open.pop();
        }
    }

    #slash(): void {
        if (this.#previous === "value") {
            this.#position++;
            this.#previous = "operator";
            return;
        }
        this.#position++;
        let inClass = false;
        while (this.#position < this.#source.length) {
            const char = this.#source.charAt(this.#position++);
            if (char === "\\") {
                this.#position++;
            } else if (char === "\n") {
                this.#line++;
                break;
            } else if (char === "[") {
                inClass = true;
            } else if (char === "]") {
                inClass = false;
            } else if (char === "/" && !inClass) {
                break;
            }
        }
        while (IDENTIFIER_PART.test(this.#source.charAt(this.#position))) {
            this.#position++;
        }
        this.#previous = "value";
    }

    #word(): void {
        const word = this.#identifier();
        const afterDot = this.#previous === "dot";
        this.#previous = KEYWORDS_BEFORE_EXPRESSION.has(word) ? "operator" : "value";
        const kind = CALLEES[word];
        if (kind === undefined || afterDot) {
            return;
        }
        const line = this.#line;
        const call = this.#callOf();
        if (call === undefined) {
            return;
        }
        const path = [...this.#open.map((open) => open.name), call];
        this.#found.push({ path, line, kind });
        this.#open.push({ depth: this.#depth, name: call });
    }

    #callOf(): string | undefined {
        const resume = { position: this.#position, line: this.#line };
        this.#skipTrivia();
        if (this.#source.charAt(this.#position) === ".") {
            this.#position++;
            this.#skipTrivia();
            if (!MODIFIERS.has(this.#identifier())) {
                this.#rewind(resume);
                return undefined;
            }
            this.#skipTrivia();
        }
        if (this.#source.charAt(this.#position) !== "(") {
            this.#rewind(resume);
            return undefined;
        }
        this.#position++;
        this.#depth++;
        this.#previous = "operator";
        this.#skipTrivia();
        const quote = this.#source.charAt(this.#position);
        const name =
            quote === '"' || quote === "'"
                ? this.#readString(quote)
                : quote === "`"
                  ? this.#plainTemplate()
                  : undefined;
        if (name === undefined) {
            return undefined;
        }
        this.#previous = "value";
        this.#skipTrivia();
        const after = this.#source.charAt(this.#position);
        return after === "," || after === ")" ? name : undefined;
    }

    #rewind(resume: { position: number; line: number }): void {
        this.#position = resume.position;
        this.#line = resume.line;
    }

    #identifier(): string {
        const start = this.#position;
        while (IDENTIFIER_PART.test(this.#source.charAt(this.#position))) {
            this.#position++;
        }
        return this.#source.slice(start, this.#position);
    }

    #skipTrivia(): void {
        for (;;) {
            const char = this.#source.charAt(this.#position);
            const next = this.#source.charAt(this.#position + 1);
            if (char === "/" && next === "/") {
                this.#skipLineComment();
            } else if (char === "/" && next === "*") {
                this.#skipBlockComment();
            } else if (char !== "" && char.trim() === "") {
                if (char === "\n") {
                    this.#line++;
                }
                this.#position++;
            } else {
                return;
            }
        }
    }

    #skipLineComment(): void {
        const end = this.#source.indexOf("\n", this.#position);
        this.#position = end === -1 ? this.#source.length : end;
    }

    #skipBlockComment(): void {
        const end = this.#source.indexOf("*/", this.#position + 2);
        const stop = end === -1 ? this.#source.length : end + 2;
        this.#line += this.#countLines(this.#position, stop);
        this.#position = stop;
    }

    #readString(quote: string): string {
        this.#position++;
        let value = "";
        while (this.#position < this.#source.length) {
            const char = this.#source.charAt(this.#position++);
            if (char === quote) {
                return value;
            }
            if (char === "\n") {
                this.#line++;
                return value;
            }
            value += char === "\\" ? this.#escape() : char;
        }
        return value;
    }

    #plainTemplate(): string | undefined {
        const start = this.#position;
        const end = this.#source.indexOf("`", start + 1);
        const body = end === -1 ? undefined : this.#source.slice(start + 1, end);
        if (body === undefined || body.includes("${") || body.includes("\\")) {
            return undefined;
        }
        this.#line += this.#countLines(start, end);
        this.#position = end + 1;
        return body;
    }

    #readTemplate(): void {
        while (this.#position < this.#source.length) {
            const char = this.#source.charAt(this.#position++);
            if (char === "\\") {
                if (this.#source.charAt(this.#position) === "\n") {
                    this.#line++;
                }
                this.#position++;
            } else if (char === "\n") {
                this.#line++;
            } else if (char === "`") {
                this.#previous = "value";
                return;
            } else if (char === "$" && this.#source.charAt(this.#position) === "{") {
                this.#position++;
                this.#depth++;
                this.#templates.push(this.#depth);
                this.#previous = "operator";
                return;
            }
        }
    }

    #escape(): string {
        const char = this.#source.charAt(this.#position++);
        if (char === "u" || char === "x") {
            const braced = char === "u" && this.#source.charAt(this.#position) === "{";
            const end = braced ? this.#source.indexOf("}", this.#position) : this.#position + (char === "u" ? 4 : 2);
            const digits = this.#source.slice(this.#position + (braced ? 1 : 0), end);
            const code = Number.parseInt(digits, 16);
            if (end > this.#position && /^[0-9A-Fa-f]+$/.test(digits) && code <= 0x10ffff) {
                this.#position = end + (braced ? 1 : 0);
                return String.fromCodePoint(code);
            }
            return char;
        }
        if (char === "\r" || char === "\n") {
            this.#line++;
            if (char === "\r" && this.#source.charAt(this.#position) === "\n") {
                this.#position++;
            }
            return "";
        }
        return SIMPLE_ESCAPES[char] ?? char;
    }

    #countLines(from: number, to: number): number {
        let count = 0;
        for (let index = from; index < to; index++) {
            if (this.#source.charAt(index) === "\n") {
                count++;
            }
        }
        return count;
    }
}

export function discoverTests(source: string): DiscoveredTest[] {
    return new Scanner(source).scan();
}
