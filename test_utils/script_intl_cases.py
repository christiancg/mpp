import base_utils as bu
from base_utils import check_result, section

NNBSP = " "
NBSP = " "


def run(conn: bu.Conn, project: str, script: str) -> dict:
    return conn.send({"type": "RUN_SCRIPT", "projectName": project, "script": script})


def test_intl(conn: bu.Conn, project: str):
    section("Intl: numbers, dates, plurals, relative time, lists and collation")
    check_result("defaults follow scriptLocale (en-US) and scriptTimeZone (UTC)", run(conn, project, """
        const resolved = new Intl.DateTimeFormat().resolvedOptions();
        return [resolved.locale, resolved.timeZone, new Date(0).toLocaleString(), (1234.5).toLocaleString()];
        """), ["en-US", "UTC", f"1/1/1970, 12:00:00{NNBSP}AM", "1,234.5"])
    check_result("NumberFormat currency, compact, unit and parts", run(conn, project, """
        return [
            new Intl.NumberFormat("de-DE", { style: "currency", currency: "EUR" }).format(1234.5),
            new Intl.NumberFormat("en", { notation: "compact", compactDisplay: "long" }).format(1234567),
            new Intl.NumberFormat("en", { style: "unit", unit: "kilometer-per-hour", unitDisplay: "long" }).format(50),
            new Intl.NumberFormat("en", { style: "currency", currency: "USD" }).formatToParts(-1.5).map(p => p.type),
            new Intl.NumberFormat("en").format(12345678901234567890n)];
        """), [f"1.234,50{NBSP}€", "1.2 million", "50 kilometers per hour",
               ["minusSign", "currency", "integer", "decimal", "fraction"], "12,345,678,901,234,567,890"])
    check_result("DateTimeFormat styles, components, time zones and ranges", run(conn, project, """
        const when = Date.UTC(2026, 11, 6, 15, 4, 5);
        return [
            new Intl.DateTimeFormat("de-DE", { dateStyle: "full", timeStyle: "short", timeZone: "Europe/Berlin" })
                .format(when),
            new Intl.DateTimeFormat("es", { month: "long", year: "numeric" }).format(when),
            new Intl.DateTimeFormat("en-US", { hour: "numeric", minute: "2-digit", timeZone: "Asia/Tokyo",
                timeZoneName: "short" }).format(when),
            new Intl.DateTimeFormat("en-US", { year: "numeric", month: "short", day: "numeric" })
                .formatRange(Date.UTC(2019, 0, 3), Date.UTC(2019, 0, 5)),
            Temporal.PlainDate.from("2026-12-06").toLocaleString("en-GB")];
        """), ["Sonntag, 6. Dezember 2026, 16:04", "diciembre de 2026", f"12:04{NNBSP}AM JST", "Jan 3 – 5, 2019",
               "06/12/2026"])
    check_result("PluralRules, RelativeTimeFormat and ListFormat", run(conn, project, """
        return [
            new Intl.PluralRules("ru").select(3), new Intl.PluralRules("en", { type: "ordinal" }).select(22),
            new Intl.RelativeTimeFormat("en", { numeric: "auto" }).format(-1, "day"),
            new Intl.RelativeTimeFormat("es").format(3, "hours"),
            new Intl.ListFormat("en").format(["a", "b", "c"]),
            new Intl.ListFormat("es", { type: "disjunction" }).format(["x", "y"])];
        """), ["few", "two", "yesterday", "dentro de 3 horas", "a, b, and c", "x o y"])
    check_result("Collator sorts numerically and per locale, and localeCompare uses it", run(conn, project, """
        return [
            ["item10", "item9", "Item1"].sort(new Intl.Collator("en", { numeric: true }).compare),
            ["z", "ä", "a"].sort(new Intl.Collator("sv").compare),
            "a".localeCompare("á", "en", { sensitivity: "base" })];
        """), [["Item1", "item9", "item10"], ["a", "z", "ä"], 0])
    check_result("invalid tags and options are RangeErrors a script can catch", run(conn, project, """
        const errors = [];
        for (const make of [() => new Intl.NumberFormat("en_US"), () => new Intl.DateTimeFormat("en", { timeZone: "Mars/Base" }),
                            () => new Intl.NumberFormat("en", { style: "currency" })]) {
            try { make(); errors.push("none"); } catch (e) { errors.push(e.name); }
        }
        return errors;
        """), ["RangeError", "RangeError", "TypeError"])
    check_result("supportedLocalesOf and getCanonicalLocales", run(conn, project, """
        return [Intl.NumberFormat.supportedLocalesOf(["fr-CA", "qq-ZZ"]), Intl.getCanonicalLocales(["EN-us", "iw"])];
        """), [["fr-CA"], ["en-US", "he"]])
