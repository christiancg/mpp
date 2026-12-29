export const SOURCES = {
    pricing: "export function double(x) {\n    const y = x * 2;\n    return y;\n}\n",
    quote:
        'import { double } from "procedures/pricing";\nimport args from "args";\nconst start = args.n;\n' +
        "const value = double(start);\nreturn value + 1;\n",
    remoteLib: "export function triple(x) {\n    const t = x * 3;\n    return t;\n}\n",
    usesRemote: 'import { triple } from "procedures/remote_lib";\nconst r = triple(2);\nreturn r;\n',
    loop: "let total = 0;\nfor (let i = 0; i < 5; i++) {\n    total += i;\n}\nreturn total;\n",
    greet: 'import args from "args";\nconst who = args.name ?? "world";\nreturn "hi " + who;\n',
    thrower: "const value = 1;\nthrow new TypeError('bad value ' + value);\n",
    spin: "let n = 0;\nwhile (n >= 0) {\n    n++;\n}\nreturn n;\n",
    shapes:
        'const nested = { a: { b: [1, 2, { c: "deep" }] } };\n' +
        "const many = Array.from({ length: 150 }, (_, i) => i);\n" +
        'const map = new Map([["k", { v: 1 }]]);\nconst set = new Set(["x", "y"]);\nreturn many.length;\n',
    entry: 'import args from "args";\nconst id = args.pathParams.id;\nreturn { status: 200, body: { id } };\n',
    guard:
        "export default function (document, context) {\n    const total = document.qty * 2;\n" +
        "    return { ...document, total };\n}\n",
    after: 'import args from "args";\nconst seen = args.id;\nconsole.log("after " + seen);\n',
    transfer:
        'import db from "db";\nimport args from "args";\nconst amount = args.amount;\n' +
        'return db.transaction(() => {\n    db.save(db.name, "orders", { _id: "t1", amount });\n    return amount;\n});\n',
    calc: 'import args from "args";\nconst v = args.n;\nconst doubled = v * 2;\nreturn doubled + v;\n',
} as const;

export type SourceName = keyof typeof SOURCES;

export const PROCEDURE_NAMES: Readonly<Record<SourceName, string>> = {
    pricing: "pricing",
    quote: "quote",
    remoteLib: "remote_lib",
    usesRemote: "uses_remote",
    loop: "loop",
    greet: "greet",
    thrower: "thrower",
    spin: "spin",
    shapes: "shapes",
    entry: "entry",
    guard: "guard",
    after: "after",
    transfer: "transfer",
    calc: "calc",
};
