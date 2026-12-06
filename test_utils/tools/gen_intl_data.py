#!/usr/bin/env python3
"""Regenerate src/main/resources/simplejs/intl/.

SimpleJS's Intl formats numbers, dates, collation and lists with the JDK's own CLDR data, but the JDK has no public
API for three things ECMA-402 needs: plural rules (Intl.PluralRules, and the plural-dependent patterns below), the
relative-time patterns behind Intl.RelativeTimeFormat, and the unit patterns behind NumberFormat's `style: "unit"`.
Those ship with the engine as resources, taken from the same CLDR release the build JDK bundles (see
CLDR_VERSION; the JDK names its version in legal/jdk.localedata/cldr.md), so a plural category and the JDK's own
month names come from one CLDR.

A locale's entry is written only where it differs from its parent locale (CLDR parentLocales, then truncation), and
the loader walks the same chain, then falls back from a narrow to a short to a long pattern, so a regional locale
inherits from its language. `core.txt` holds the plural rules,
the parent table, the CLDR language/script/region/variant/subdivision aliases and BCP 47 `-u-` value aliases used
to canonicalize a tag, the likely subtags that map a JDK locale such as `zh-TW` onto CLDR's `zh-Hant-TW`, each
region's allowed hour cycles, and the digits of every numeric numbering system; every other file holds one language's locales, so a run loads only the languages it formats.

Usage:
    python3 test_utils/tools/gen_intl_data.py            # download + rewrite the resource
    python3 test_utils/tools/gen_intl_data.py --check    # exit non-zero if the resource is stale
"""

from __future__ import annotations

import argparse
import io
import json
import pathlib
import sys
import tarfile
import urllib.request
from typing import Any

CLDR_VERSION = "48.2.0"
PACKAGES = ("cldr-core", "cldr-units-full", "cldr-dates-full", "cldr-numbers-full", "cldr-bcp47")

SANCTIONED_UNITS = (
    "acre", "bit", "byte", "celsius", "centimeter", "day", "degree", "fahrenheit", "fluid-ounce", "foot", "gallon",
    "gigabit", "gigabyte", "gram", "hectare", "hour", "inch", "kilobit", "kilobyte", "kilogram", "kilometer", "liter",
    "megabit", "megabyte", "meter", "microsecond", "mile", "mile-scandinavian", "milliliter", "millimeter",
    "millisecond", "minute", "month", "nanosecond", "ounce", "percent", "petabyte", "pound", "second", "stone",
    "terabit", "terabyte", "week", "yard", "year",
)
RELATIVE_UNITS = ("year", "quarter", "month", "week", "day", "hour", "minute", "second")
WIDTHS = ("long", "short", "narrow")
WIDER = {"narrow": "short", "short": "long"}
ROOT = "und"

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
RESOURCES = REPO_ROOT / "src" / "main" / "resources" / "simplejs" / "intl"


def fetch(package: str) -> dict[str, bytes]:
    url = f"https://registry.npmjs.org/{package}/-/{package}-{CLDR_VERSION}.tgz"
    with urllib.request.urlopen(url, timeout=300) as response:
        payload = response.read()
    files = {}
    with tarfile.open(fileobj=io.BytesIO(payload), mode="r:gz") as archive:
        for member in archive.getmembers():
            if member.isfile() and member.name.endswith(".json"):
                handle = archive.extractfile(member)
                if handle is not None:
                    files[member.name.removeprefix("package/")] = handle.read()
    return files


def load(files: dict[str, bytes], name: str) -> dict[str, Any]:
    return json.loads(files[name].decode("utf-8"))


def rule_text(raw: str) -> str:
    return raw.split("@", 1)[0].strip()


def plural_lines(core: dict[str, bytes]) -> list[str]:
    lines = []
    for kind, file_name, key in (("cardinal", "supplemental/plurals.json", "plurals-type-cardinal"),
                                 ("ordinal", "supplemental/ordinals.json", "plurals-type-ordinal")):
        rules = load(core, file_name)["supplemental"][key]
        for locale in sorted(rules):
            for count_key, raw in rules[locale].items():
                category = count_key.removeprefix("pluralRule-count-")
                text = rule_text(raw)
                if category != "other" and text:
                    lines.append(f"plural\t{kind}\t{locale}\t{category}\t{text}")
    ranges: dict[str, dict[str, str]] = load(core, "supplemental/pluralRanges.json")["supplemental"]["plurals"]
    for locales in sorted(ranges):
        for pair, result in ranges[locales].items():
            start, end = pair.removeprefix("pluralRange-start-").split("-end-")
            for locale in locales.split():
                lines.append(f"range\t{locale}\t{start}\t{end}\t{result}")
    return lines


def alias_lines(core: dict[str, bytes]) -> list[str]:
    aliases: dict[str, dict[str, dict[str, str]]] = load(core, "supplemental/aliases.json")["supplemental"][
        "metadata"]["alias"]
    lines = []
    for kind, key in (("language", "languageAlias"), ("script", "scriptAlias"), ("region", "territoryAlias"),
                      ("variant", "variantAlias")):
        for name, entry in sorted(aliases[key].items()):
            lines.append(f"alias\t{kind}\t{name}\t{entry['_replacement']}")
    return lines


def subdivision_lines(core: dict[str, bytes]) -> list[str]:
    aliases = load(core, "supplemental/aliases.json")["supplemental"]["metadata"]["alias"]["subdivisionAlias"]
    return [f"alias\tsubdivision\t{name}\t{entry['_replacement'].split()[0]}"
            for name, entry in sorted(aliases.items())]


def value_alias_lines(bcp47: dict[str, bytes]) -> list[str]:
    lines = []
    for file_name in ("bcp47/calendar.json", "bcp47/collation.json", "bcp47/measure.json", "bcp47/timezone.json"):
        keywords: dict[str, Any] = load(bcp47, file_name)["keyword"]["u"]
        for key, values in sorted(keywords.items()):
            if not isinstance(values, dict):
                continue
            for value, entry in sorted(values.items()):
                if not isinstance(entry, dict):
                    continue
                for alias in entry.get("_alias", "").split():
                    if key == "tz":
                        if "/" not in alias and alias.lower() != value:
                            lines.append(f"ualias\t{key}\t{alias.lower()}\t{value}")
                    elif alias != value and not entry.get("_preferred"):
                        lines.append(f"ualias\t{key}\t{alias}\t{value}")
                if entry.get("_preferred") and entry["_preferred"] != value:
                    lines.append(f"ualias\t{key}\t{value}\t{entry['_preferred']}")
    return lines


def transform_alias_lines(bcp47: dict[str, bytes]) -> list[str]:
    lines = []
    transforms: dict[str, dict[str, Any]] = load(bcp47, "bcp47/transform.json")["keyword"]["t"]
    for key, values in sorted(transforms.items()):
        for value, entry in sorted(values.items()):
            if isinstance(entry, dict):
                lines.extend(f"talias\t{key}\t{alias}\t{value}" for alias in entry.get("_alias", "").split()
                             if alias != value)
    return lines


def zone_lines(bcp47: dict[str, bytes]) -> list[str]:
    lines = []
    for entry in load(bcp47, "bcp47/timezone.json")["keyword"]["u"]["tz"].values():
        if not isinstance(entry, dict) or entry.get("_deprecated") or not entry.get("_alias"):
            continue
        names = entry["_alias"].split()
        canonical = "UTC" if names[0] == "Etc/UTC" else names[0]
        lines.extend(f"zone\t{name}\t{canonical}" for name in names)
    return sorted(set(lines))


def likely_lines(core: dict[str, bytes], languages: set[str]) -> list[str]:
    likely: dict[str, str] = load(core, "supplemental/likelySubtags.json")["supplemental"]["likelySubtags"]
    lines = []
    for source, target in sorted(likely.items()):
        parts = source.split("-")
        if parts[0] == "und" and len(parts) == 2 and len(parts[1]) == 4:
            lines.append(f"likely\t{source}\t{target}")
            continue
        if parts[0] not in languages or len(parts) > 2 or len(parts) == 2 and len(parts[1]) == 4:
            continue
        if len(parts) == 2 and likely.get(parts[0], "").split("-")[1:2] == target.split("-")[1:2]:
            continue
        lines.append(f"likely\t{source}\t{target}")
    return lines


def hour_lines(core: dict[str, bytes]) -> list[str]:
    data = load(core, "supplemental/timeData.json")["supplemental"]["timeData"]
    return [f"hours\t{region}\t{entry['_allowed']}" for region, entry in sorted(data.items())]


def digit_lines(core: dict[str, bytes]) -> list[str]:
    systems = load(core, "supplemental/numberingSystems.json")["supplemental"]["numberingSystems"]
    return [f"digits\t{name}\t{system['_digits']}" for name, system in sorted(systems.items())
            if system.get("_type") == "numeric"]


def parents(core: dict[str, bytes]) -> dict[str, str]:
    table = load(core, "supplemental/parentLocales.json")["supplemental"]["parentLocales"]["parentLocale"]
    return {child: ROOT if parent == "root" else parent for child, parent in table.items()}


def parent_of(locale: str, explicit: dict[str, str]) -> str | None:
    if locale in explicit:
        return explicit[locale]
    if "-" in locale:
        return locale.rsplit("-", 1)[0]
    return None if locale == ROOT else ROOT


def relative_entries(fields: dict[str, Any]) -> dict[str, str]:
    entries = {}
    for unit in RELATIVE_UNITS:
        for width in WIDTHS:
            name = unit if width == "long" else f"{unit}-{width}"
            data: dict[str, Any] = fields.get(name) or {}
            for key, value in data.items():
                if key.startswith("relative-type-"):
                    entries[f"{unit}\t{width}\t{key.removeprefix('relative-type-')}"] = value
                elif key.startswith("relativeTime-type-"):
                    direction = key.removeprefix("relativeTime-type-")
                    for count_key, pattern in value.items():
                        category = count_key.removeprefix("relativeTimePattern-count-")
                        entries[f"{unit}\t{width}\t{direction}-{category}"] = pattern
    return entries


def unit_entries(units: dict) -> dict[str, str]:
    entries = {}
    for width in WIDTHS:
        table = units.get(width, {})
        compound = table.get("per", {}).get("compoundUnitPattern")
        if compound:
            entries[f"per\t{width}\tcompound"] = compound
        for key, data in table.items():
            category_name = key.split("-", 1)
            if len(category_name) != 2:
                continue
            unit = category_name[1]
            if unit not in SANCTIONED_UNITS and not is_sanctioned_compound(unit):
                continue
            if key.startswith("concentr-") and unit != "percent":
                continue
            for field, value in data.items():
                if field.startswith("unitPattern-count-"):
                    entries[f"{unit}\t{width}\t{field.removeprefix('unitPattern-count-')}"] = value
                elif field == "perUnitPattern":
                    entries[f"{unit}\t{width}\tper"] = value
    return entries


def is_sanctioned_compound(unit: str) -> bool:
    parts = unit.split("-per-")
    return len(parts) == 2 and parts[0] in SANCTIONED_UNITS and parts[1] in SANCTIONED_UNITS


def grouping_sizes(pattern: str) -> dict[str, str]:
    integer = pattern.split(";")[0].split(".")[0].lstrip("#").rstrip()
    integer = "".join(ch for ch in integer if ch in "#0,")
    groups = integer.split(",")
    if len(groups) < 2:
        return {"primary": "0", "secondary": "0"}
    primary = len(groups[-1])
    secondary = len(groups[-2]) if len(groups) > 2 else primary
    return {"primary": str(primary), "secondary": str(secondary)}


def locale_tables(dates: dict[str, bytes], units: dict[str, bytes], numbers: dict[str, bytes]) -> dict:
    tables: dict[str, dict[str, dict[str, str]]] = {}
    for name, payload in dates.items():
        if name.endswith("/dateFields.json"):
            locale = name.split("/")[1]
            fields = json.loads(payload)["main"][locale]["dates"]["fields"]
            tables.setdefault(locale, {})["rel"] = relative_entries(fields)
    for name, payload in units.items():
        if name.endswith("/units.json") and name.startswith("main/"):
            locale = name.split("/")[1]
            tables.setdefault(locale, {})["unit"] = unit_entries(json.loads(payload)["main"][locale]["units"])
    for name, payload in numbers.items():
        if name.endswith("/numbers.json"):
            locale = name.split("/")[1]
            numbers_data = json.loads(payload)["main"][locale]["numbers"]
            group = {}
            minimum = numbers_data.get("minimumGroupingDigits")
            if minimum is not None:
                group["minimum"] = str(minimum)
            misc = numbers_data.get("miscPatterns-numberSystem-latn", {})
            for pattern_name in ("range", "approximately"):
                if misc.get(pattern_name):
                    tables.setdefault(locale, {}).setdefault("misc", {})[pattern_name] = misc[pattern_name]
            standard = numbers_data.get("decimalFormats-numberSystem-latn", {}).get("standard")
            if standard:
                group.update(grouping_sizes(standard))
            if group:
                tables.setdefault(locale, {}).setdefault("group", {}).update(group)
    return tables


def wider_key(kind: str, key: str) -> str | None:
    if kind not in ("rel", "unit"):
        return None
    fields = key.split("\t")
    if fields[1] not in WIDER:
        return None
    fields[1] = WIDER[fields[1]]
    return "\t".join(fields)


def resolved(locale: str, kind: str, key: str, pruned: dict, explicit: dict[str, str]) -> str | None:
    current: str | None = locale
    while current is not None:
        value = pruned.get(current, {}).get(kind, {}).get(key)
        if value is not None:
            return value
        current = parent_of(current, explicit)
    wider = wider_key(kind, key)
    return None if wider is None else resolved(locale, kind, wider, pruned, explicit)


def depth(locale: str, explicit: dict[str, str]) -> int:
    count = 0
    current = parent_of(locale, explicit)
    while current is not None:
        count += 1
        current = parent_of(current, explicit)
    return count


def width_order(key: str) -> tuple:
    fields = key.split("\t")
    rank = WIDTHS.index(fields[1]) if len(fields) > 1 and fields[1] in WIDTHS else 0
    return rank, key


def locale_lines(tables: dict, explicit: dict[str, str]) -> dict[str, list[str]]:
    pruned: dict[str, dict[str, dict[str, str]]] = {}
    for locale in sorted(tables, key=lambda name: (depth(name, explicit), name)):
        for kind in ("group", "misc", "rel", "unit"):
            for key in sorted(tables[locale].get(kind, {}), key=width_order):
                value = tables[locale][kind][key]
                if resolved(locale, kind, key, pruned, explicit) != value:
                    pruned.setdefault(locale, {}).setdefault(kind, {})[key] = value
    files: dict[str, list[str]] = {}
    for locale in sorted(pruned):
        lines = files.setdefault(locale.split("-")[0], [])
        for kind in ("group", "misc", "rel", "unit"):
            for key, value in sorted(pruned[locale].get(kind, {}).items()):
                lines.append(f"{kind}\t{locale}\t{key}\t{value}")
    return files


HEADER = [
    f"# Intl data the JDK does not expose: plural rules, grouping, relative-time and unit patterns. CLDR {CLDR_VERSION}.",
    "# Generated by test_utils/tools/gen_intl_data.py -- do not edit by hand.",
]


def render() -> dict[str, str]:
    core = fetch("cldr-core")
    explicit = parents(core)
    tables = locale_tables(fetch("cldr-dates-full"), fetch("cldr-units-full"), fetch("cldr-numbers-full"))
    parent_lines = [f"parent\t{child}\t{explicit[child]}" for child in sorted(explicit)]
    bcp47 = fetch("cldr-bcp47")
    languages = {locale.split("-")[0] for locale in tables}
    core_lines = (plural_lines(core) + parent_lines + alias_lines(core) + subdivision_lines(core)
                  + value_alias_lines(bcp47) + transform_alias_lines(bcp47) + zone_lines(bcp47) + likely_lines(core, languages) + hour_lines(core) + digit_lines(core))
    rendered = {"core.txt": "\n".join(HEADER + core_lines) + "\n"}
    for language, lines in locale_lines(tables, explicit).items():
        rendered[f"{language}.txt"] = "\n".join(HEADER + lines) + "\n"
    return rendered


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--check", action="store_true", help="fail if the committed resources are stale")
    args = parser.parse_args()
    rendered = render()
    existing = {path.name: path.read_text(encoding="utf-8") for path in RESOURCES.glob("*.txt")}
    if args.check:
        if existing != rendered:
            print(f"{RESOURCES.relative_to(REPO_ROOT)} is stale; rerun without --check", file=sys.stderr)
            return 1
        print(f"{RESOURCES.relative_to(REPO_ROOT)} is up to date")
        return 0
    RESOURCES.mkdir(parents=True, exist_ok=True)
    for name in existing.keys() - rendered.keys():
        (RESOURCES / name).unlink()
    for name, text in rendered.items():
        (RESOURCES / name).write_text(text, encoding="utf-8")
    print(f"wrote {len(rendered)} files to {RESOURCES.relative_to(REPO_ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
