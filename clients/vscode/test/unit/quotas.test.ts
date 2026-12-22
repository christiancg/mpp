import { describe, expect, test } from "vitest";
import {
    editableAmount,
    formatAmount,
    isProjectName,
    parseQuotaValue,
    quotaDescription,
    quotaHint,
    quotasIn,
    quotaTooltip,
    type QuotaRow,
    zeroIsUnlimited,
} from "../../src/core/quotas.js";

function row(overrides: Partial<QuotaRow> & Pick<QuotaRow, "name">): QuotaRow {
    return { limit: 16, unlimited: false, overridden: false, used: undefined, ...overrides };
}

describe("quotas", () => {
    test("the project's quotas are read in the protocol's order and odd rows are skipped", () => {
        const stats = {
            projects: [
                { name: "other", quotas: { services: { limit: 1 } } },
                {
                    name: "shop",
                    quotas: {
                        dataBytes: { limit: 0, unlimited: true, overridden: false, used: 2048 },
                        collections: { limit: 3, unlimited: false, overridden: true, used: 1 },
                        procedures: { limit: "many" },
                        schedules: null,
                        bogus: { limit: 1 },
                    },
                },
            ],
        };
        expect(quotasIn(stats, "shop")).toEqual([
            { name: "collections", limit: 3, unlimited: false, overridden: true, used: 1 },
            { name: "dataBytes", limit: 0, unlimited: true, overridden: false, used: 2048 },
        ]);
    });

    test("a project without quotas, an unknown project and odd shapes give nothing", () => {
        expect(quotasIn({ projects: [{ name: "shop" }] }, "shop")).toBeUndefined();
        expect(quotasIn({ projects: [{ name: "shop", quotas: {} }] }, "other")).toBeUndefined();
        expect(quotasIn({}, "shop")).toBeUndefined();
        expect(quotasIn({ projects: [null, ["shop"]] }, "shop")).toBeUndefined();
        expect(quotasIn({ projects: [{ name: "shop", quotas: {} }] }, "shop")).toEqual([]);
    });

    test("counts read with separators and bytes with binary units", () => {
        expect(formatAmount("serviceInstructionsPerSecond", 50_000_000)).toBe("50,000,000");
        expect(formatAmount("dataBytes", 512)).toBe("512 B");
        expect(formatAmount("dataBytes", 1536)).toBe("1.5 KiB");
        expect(formatAmount("fileBytes", 1024 ** 3)).toBe("1 GiB");
        expect(formatAmount("serviceMemoryBytes", 1024 ** 6)).toBe("1048576 TiB");
    });

    test("a row describes its use, its limit and whether it is an override", () => {
        expect(quotaDescription(row({ name: "collections", used: 3 }))).toBe("3 of 16");
        expect(quotaDescription(row({ name: "collections", overridden: true }))).toBe("16, override");
        expect(quotaDescription(row({ name: "dataBytes", limit: 0, unlimited: true, used: 2048 }))).toBe(
            "2 KiB of unlimited",
        );
        expect(quotaTooltip(row({ name: "dataBytes", limit: 1024, used: 10, overridden: true }))).toEqual([
            "- **limit**: 1 KiB (1024)",
            "- **used**: 10 B",
            "- **source**: this project's override",
        ]);
        expect(quotaTooltip(row({ name: "liveStreams", limit: 0, unlimited: true }))).toEqual([
            "- **limit**: unlimited",
            "- **used**: not readable",
            "- **source**: the server default",
        ]);
    });

    test("the edit box starts from the current limit, with a unit for bytes", () => {
        expect(editableAmount(row({ name: "services", limit: 4 }))).toBe("4");
        expect(editableAmount(row({ name: "dataBytes", limit: 2 * 1024 ** 3 }))).toBe("2GiB");
        expect(editableAmount(row({ name: "dataBytes", limit: 1536 }))).toBe("1.5KiB");
        expect(editableAmount(row({ name: "dataBytes", limit: 0, unlimited: true }))).toBe("0");
        expect(editableAmount(row({ name: "fileBytes", limit: 512 }))).toBe("512");
    });

    test("amounts parse as whole numbers, with units only for byte quotas", () => {
        expect(parseQuotaValue("services", " 8 ")).toEqual({ value: 8 });
        expect(parseQuotaValue("services", "0")).toEqual({ value: 0 });
        expect(parseQuotaValue("dataBytes", "512MiB")).toEqual({ value: 512 * 1024 ** 2 });
        expect(parseQuotaValue("dataBytes", "2 gb")).toEqual({ value: 2 * 1024 ** 3 });
        expect(parseQuotaValue("fileBytes", "1.5KiB")).toEqual({ value: 1536 });
        expect(parseQuotaValue("fileBytes", "10b")).toEqual({ value: 10 });
        expect(parseQuotaValue("services", "8MiB")).toEqual({ problem: "enter a whole number" });
        expect(parseQuotaValue("services", "-1")).toEqual({ problem: "enter a whole number" });
        expect(parseQuotaValue("liveStreams", "")).toEqual({ problem: "enter a whole number; 0 is unlimited" });
        expect(parseQuotaValue("dataBytes", "lots")).toEqual({
            problem: "enter bytes, or with a unit such as 512MiB or 2GiB; 0 is unlimited",
        });
        expect(parseQuotaValue("services", "1.5")).toEqual({
            problem: "the amount must come to a whole number of at most 2^53",
        });
        expect(parseQuotaValue("dataBytes", "99999999TiB")).toEqual({
            problem: "the amount must come to a whole number of at most 2^53",
        });
    });

    test("names, hints and the zero-is-unlimited quotas follow the protocol", () => {
        expect(isProjectName("my-shop_1")).toBe(true);
        expect(isProjectName("ab")).toBe(false);
        expect(isProjectName("my shop")).toBe(false);
        expect(zeroIsUnlimited("concurrentScripts")).toBe(true);
        expect(zeroIsUnlimited("services")).toBe(false);
        expect(quotaHint("serviceMemoryBytes")).toBe("bytes, or with a unit such as 512MiB or 2GiB");
    });
});
