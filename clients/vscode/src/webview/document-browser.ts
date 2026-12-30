import {
    CONDITION_OPERATORS,
    LIVE_UPDATE_ID,
    type BrowseForm,
    type BrowserReply,
    type BrowserRequest,
    type BrowserState,
    type Condition,
    type ConditionOperator,
    type ReplyEnvelope,
    type Table,
} from "../core/browser-messages.js";

interface VsCodeApi {
    postMessage(message: unknown): void;
}

declare function acquireVsCodeApi(): VsCodeApi;

type Child = Node | string;

const host = acquireVsCodeApi();
const state = JSON.parse(document.body.dataset.state ?? "{}") as BrowserState;
const pending = new Map<number, (reply: BrowserReply) => void>();
let sequence = 0;

function send(request: BrowserRequest): Promise<BrowserReply> {
    sequence += 1;
    const id = sequence;
    return new Promise((resolve) => {
        pending.set(id, resolve);
        host.postMessage({ id, request });
    });
}

window.addEventListener("message", (event: MessageEvent<ReplyEnvelope>) => {
    if (event.data.id === LIVE_UPDATE_ID) {
        show(event.data.reply);
        return;
    }
    const resolve = pending.get(event.data.id);
    if (resolve !== undefined) {
        pending.delete(event.data.id);
        resolve(event.data.reply);
    }
});

function el<K extends keyof HTMLElementTagNameMap>(
    tag: K,
    attributes: Readonly<Record<string, string>> = {},
    ...children: Child[]
): HTMLElementTagNameMap[K] {
    const created = document.createElement(tag);
    Object.entries(attributes).forEach(([name, value]) => {
        created.setAttribute(name, value);
    });
    created.append(...children);
    return created;
}

function button(label: string, onClick: () => void, className = ""): HTMLButtonElement {
    const created = el("button", className === "" ? {} : { class: className }, label);
    created.addEventListener("click", onClick);
    return created;
}

function select<V extends string>(options: readonly V[], value: V, label: (option: V) => string): HTMLSelectElement {
    const created = el("select");
    options.forEach((option) => {
        const entry = el("option", { value: option }, label(option));
        entry.selected = option === value;
        created.append(entry);
    });
    return created;
}

const columns = el("datalist", { id: "columns" });
const conditionRows = el("div");
const match = select(["all", "any"] as const, state.form.match, (option) => `match ${option}`);
const sortField = el("input", { list: "columns", placeholder: "sort field", value: state.form.sort?.field ?? "" });
const sortOrder = select(["ASC", "DESC"] as const, state.form.sort?.order ?? "ASC", (option) => option);
const pageSize = el("input", { type: "number", min: "1", max: "1000", value: String(state.form.pageSize) });
const fields = el("input", { placeholder: '{"status": "shipped"}', size: "30" });
const pipelineText = el("textarea", { rows: "8", placeholder: '[{"type": "GROUP_BY", "field": "status"}]' });
const status = el("div", { class: "status" });
const errorLine = el("div", { class: "error" });
const results = el("div", { class: "results" });
const previous = button("Previous", () => void browse(Math.max(0, skip - currentPageSize())), "secondary");
const next = button("Next", () => void browse(skip + currentPageSize()), "secondary");
const viewToggle = button("JSON", toggleView, "secondary");
const explanation = el("pre", { class: "explanation hidden" });
const live = el("input", { type: "checkbox", id: "live" });
live.addEventListener("change", () => void act({ kind: "live", ...readForm(), on: live.checked }));
let skip = 0;
let view: "table" | "json" = "table";
let shown: { table: Table | undefined; json: string; rowActions: boolean } | undefined;

function currentPageSize(): number {
    return Number(pageSize.value);
}

function conditionRow(condition: Condition): HTMLElement {
    const row = el("div", { class: "row condition" });
    const fieldBox = el("input", { list: "columns", placeholder: "field", value: condition.field });
    const operator = select(CONDITION_OPERATORS, condition.operator, (option) => option);
    const value = el("input", { placeholder: "value (JSON or text)", value: condition.value, size: "30" });
    value.addEventListener("keydown", (event) => {
        if (event.key === "Enter") {
            void browse(0);
        }
    });
    row.append(
        fieldBox,
        operator,
        value,
        button(
            "×",
            () => {
                row.remove();
            },
            "secondary",
        ),
    );
    return row;
}

function addCondition(condition: Condition = { field: "", operator: "=", value: "" }): void {
    conditionRows.append(conditionRow(condition));
}

function readForm(): BrowseForm {
    const conditions = [...conditionRows.querySelectorAll(".condition")].map((row) => {
        const [fieldBox, value] = row.querySelectorAll("input");
        const operator = row.querySelector("select");
        return {
            field: fieldBox?.value ?? "",
            operator: (operator?.value ?? "=") as ConditionOperator,
            value: value?.value ?? "",
        };
    });
    const sortName = sortField.value.trim();
    return {
        conditions,
        match: match.value === "any" ? "any" : "all",
        sort: sortName === "" ? undefined : { field: sortName, order: sortOrder.value === "DESC" ? "DESC" : "ASC" },
        pageSize: currentPageSize(),
    };
}

function rowActions(id: string): HTMLElement {
    return el(
        "td",
        { class: "actions" },
        button("Open", () => void act({ kind: "open", id }), "secondary"),
        button("Edit", () => void act({ kind: "edit", id }), "secondary"),
        button("Delete", () => void act({ kind: "delete", id }), "secondary"),
    );
}

function tableOf(table: Table, withActions: boolean): HTMLElement {
    const head = el("tr", {}, ...(withActions ? [el("th")] : []), ...table.columns.map((name) => el("th", {}, name)));
    const body = table.cells.map((cells, index) => {
        const id = table.ids[index] ?? "";
        const tds = cells.map((cell) => el("td", { title: cell }, cell));
        return el("tr", {}, ...(withActions ? [rowActions(id)] : []), ...tds);
    });
    return el("table", {}, el("thead", {}, head), el("tbody", {}, ...body));
}

function render(): void {
    results.replaceChildren();
    if (shown === undefined) {
        return;
    }
    if (view === "table" && shown.table !== undefined) {
        results.append(tableOf(shown.table, shown.rowActions));
    } else {
        results.append(el("pre", {}, shown.json));
    }
    viewToggle.textContent = view === "table" ? "JSON" : "Table";
}

function toggleView(): void {
    view = view === "table" ? "json" : "table";
    render();
}

function showColumns(table: Table | undefined): void {
    const known = new Set([...columns.querySelectorAll("option")].map((option) => option.value));
    table?.columns
        .filter((name) => !known.has(name))
        .forEach((name) => {
            columns.append(el("option", { value: name }));
        });
}

function show(reply: BrowserReply): void {
    errorLine.textContent = "";
    switch (reply.kind) {
        case "failure":
            errorLine.textContent = reply.message;
            return;
        case "done":
            return;
        case "explain":
            explanation.textContent = reply.analysis;
            explanation.classList.remove("hidden");
            status.textContent = `explained in ${reply.durationMs} ms`;
            return;
        case "live":
            live.checked = reply.on;
            if (reply.notice !== undefined) {
                status.textContent = reply.notice;
            }
            return;
        case "page": {
            skip = reply.skip;
            const rows = reply.table.ids.length;
            const range = rows === 0 ? "no rows" : `rows ${reply.skip + 1}–${reply.skip + rows}`;
            const notice = reply.notice === undefined ? "" : ` · ${reply.notice}`;
            status.textContent = `${reply.matching.toLocaleString("en-US")} matching, ${range}, ${reply.durationMs} ms${notice}`;
            previous.disabled = reply.skip === 0;
            next.disabled = !reply.hasMore;
            shown = { table: reply.table, json: reply.json, rowActions: true };
            showColumns(reply.table);
            render();
            return;
        }
        case "pipeline":
            status.textContent = `pipeline, ${reply.table?.ids.length ?? 0} rows, ${reply.durationMs} ms`;
            previous.disabled = true;
            next.disabled = true;
            shown = { table: reply.table, json: reply.json, rowActions: false };
            showColumns(reply.table);
            render();
    }
}

async function act(request: BrowserRequest): Promise<void> {
    show(await send(request));
}

function browse(from: number): Promise<void> {
    return act({ kind: "browse", ...readForm(), skip: from });
}

function explain(pipeline: string | undefined): Promise<void> {
    return act({ kind: "explain", ...readForm(), pipeline });
}

function bulk(kind: "deleteMatching" | "updateMatching"): Promise<void> {
    return act({ kind, ...readForm(), fields: fields.value });
}

function filterPanel(): HTMLElement {
    state.form.conditions.forEach((condition) => {
        addCondition(condition);
    });
    if (state.form.conditions.length === 0) {
        addCondition();
    }
    return el(
        "div",
        {},
        conditionRows,
        el(
            "div",
            { class: "row" },
            button(
                "+ Condition",
                () => {
                    addCondition();
                },
                "secondary",
            ),
            match,
            el("span", {}, "sort"),
            sortField,
            sortOrder,
            el("span", {}, "page size"),
            pageSize,
            button("Run", () => void browse(0)),
            button("Explain", () => void explain(undefined), "secondary"),
        ),
        el(
            "div",
            { class: "row" },
            button("Delete Matching", () => void bulk("deleteMatching"), "secondary"),
            fields,
            button("Update Matching", () => void bulk("updateMatching"), "secondary"),
        ),
        el(
            "div",
            { class: "row" },
            button("New Document", () => void act({ kind: "newDocument", ...readForm() }), "secondary"),
            button("Export", () => void act({ kind: "export", ...readForm() }), "secondary"),
            live,
            el("label", { for: "live" }, "Live"),
        ),
    );
}

function pipelinePanel(): HTMLElement {
    return el(
        "div",
        { class: "hidden" },
        pipelineText,
        el(
            "div",
            { class: "row" },
            button("Run Pipeline", () => void act({ kind: "pipeline", text: pipelineText.value })),
            button("Explain", () => void explain(pipelineText.value), "secondary"),
            el("span", { class: "status" }, "needs READ on the collection"),
        ),
    );
}

function start(): void {
    const filters = filterPanel();
    const pipeline = pipelinePanel();
    const filterTab = button(
        "Filter",
        () => {
            switchTo(true);
        },
        "active",
    );
    const pipelineTab = button("Pipeline", () => {
        switchTo(false);
    });
    const paging = el("span", {}, previous, next);
    function switchTo(filtering: boolean): void {
        filters.classList.toggle("hidden", !filtering);
        pipeline.classList.toggle("hidden", filtering);
        paging.classList.toggle("hidden", !filtering);
        filterTab.classList.toggle("active", filtering);
        pipelineTab.classList.toggle("active", !filtering);
        explanation.classList.add("hidden");
        if (!filtering && live.checked) {
            live.checked = false;
            void act({ kind: "live", ...readForm(), on: false });
        }
    }
    previous.disabled = true;
    next.disabled = true;
    document
        .getElementById("app")
        ?.append(
            columns,
            el("div", { class: "tabs" }, filterTab, pipelineTab),
            filters,
            pipeline,
            el("div", { class: "row" }, paging, viewToggle),
            status,
            errorLine,
            results,
            explanation,
        );
    void browse(0);
}

start();
