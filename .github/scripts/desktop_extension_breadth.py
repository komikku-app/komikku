#!/usr/bin/env python3
"""KMK: summary of the link check over the whole Keiyoushi catalogue (docs/kmp-desktop/ATLAS_INSTRUCTIONS.md, ANSWER 010),
run by the `extension-breadth` job of .github/workflows/build_desktop.yml.

    desktop_extension_breadth.py <linkCheck report> <index commit> > summary.md

Reads the text report of `:desktop:extension-runtime:linkCheck` (one `== <apk>: ...` block per extension) and writes
Markdown: the three levels of INSTRUCTION 021 when the report has them (`--create-sources --build-clients`: how many
extensions convert, create their sources and build the HTTP client of every source), how many extensions resolve
fully, which `android.*` (and other missing) classes the catalogue references and how many extensions each blocks,
the most common missing members, and the extensions that could not be checked.
"""
import re
import sys
from collections import Counter

ANDROID_PREFIXES = ("android.", "androidx.", "dalvik.", "com.google.android.")
LISTED = 60

HEADER = re.compile(r"^== (?P<name>.+?): (?:(?P<classes>\d+) classes checked|failed: (?P<error>.*))$")
SECTION = re.compile(r"^Missing (?P<kind>classes|methods|fields) \(\d+\):$")
ENTRY = re.compile(r"^  (?P<ref>\S+)  <- ")
SOURCES_CREATED = re.compile(r"^[1-9]\d* created$")
CLIENTS_BUILT = re.compile(r"^(?P<built>\d+) of (?P<total>\d+) built$")
MARKDOWN_SPECIAL = re.compile(r"([\\`*_\[\]<>|#])")
UNTRANSLATED = re.compile(r"^\((?P<count>\d+) method\(s\) of (?P<name>.+?) could not be translated by dex2jar\)$")


def md(text):
    """[text] from extension code (exception messages, source names) as plain Markdown text."""
    return MARKDOWN_SPECIAL.sub(r"\\\1", text)


def parse(lines):
    """Per extension: {'classes': set, 'members': set, 'error': str or None, 'untranslated': int,
    'sources': str or None, 'clients': str or None, 'network': str or None}."""
    extensions = {}
    untranslated = {}
    current = None
    kind = None
    for line in lines:
        line = line.rstrip("\n")
        match = UNTRANSLATED.match(line)
        if match:
            untranslated[match["name"]] = int(match["count"])
            continue
        match = HEADER.match(line)
        if match:
            current = {
                "classes": set(), "members": set(), "error": match["error"], "untranslated": 0,
                "sources": None, "clients": None, "network": None,
            }
            extensions[match["name"]] = current
            kind = None
            continue
        if current is not None and line.startswith("Sources: "):
            current["sources"] = line[len("Sources: "):]
            kind = None
            continue
        if current is not None and line.startswith("Clients: "):
            current["clients"] = line[len("Clients: "):]
            kind = None
            continue
        if current is not None and line.startswith("Network: "):
            current["network"] = line[len("Network: "):]
            kind = None
            continue
        match = SECTION.match(line)
        if match and current is not None:
            kind = match["kind"]
            continue
        match = ENTRY.match(line)
        if match and current is not None and kind:
            ref = match["ref"]
            if kind == "classes":
                current["classes"].add(ref)
            else:
                current["members"].add(ref)
                if kind == "methods" and "(" in ref:
                    # owner.name(descriptor): the owner is a class the extension needs as well
                    current["classes"].add(ref.split("(", 1)[0].rsplit(".", 1)[0])
    for name, count in untranslated.items():
        if name in extensions:
            extensions[name]["untranslated"] = count
    return extensions


def creates_sources(ext):
    return ext["sources"] is not None and SOURCES_CREATED.match(ext["sources"]) is not None


def builds_clients(ext):
    match = CLIENTS_BUILT.match(ext["clients"] or "")
    return match is not None and match["built"] == match["total"]


def is_android(name):
    return name.startswith(ANDROID_PREFIXES)


def table(title, counter, total):
    rows = [f"### {title}", "", "| Extensions | Share | Reference |", "|---:|---:|---|"]
    for ref, count in counter.most_common(LISTED):
        rows.append(f"| {count} | {100.0 * count / total:.1f} % | `{ref}` |")
    if len(counter) > LISTED:
        rows.append(f"| | | … {len(counter) - LISTED} more in the report |")
    if not counter:
        rows.append("| 0 | | none |")
    return rows + [""]


def main():
    if len(sys.argv) != 3:
        sys.exit("usage: desktop_extension_breadth.py <linkCheck report> <index commit>")
    with open(sys.argv[1], encoding="utf-8") as report:
        extensions = parse(report)
    total = len(extensions)
    if total == 0:
        sys.exit("no extension in the report")
    failed = sorted(name for name, ext in extensions.items() if ext["error"] is not None)
    checked = {name: ext for name, ext in extensions.items() if ext["error"] is None}
    clean = [name for name, ext in checked.items() if not ext["classes"] and not ext["members"]]
    android_only = [
        name for name, ext in checked.items()
        if (ext["classes"] or ext["members"])
        and all(is_android(ref) for ref in ext["classes"])
        and all(is_android(ref) for ref in ext["members"])
    ]
    host_gaps = [
        name for name, ext in checked.items()
        if any(not is_android(ref) for ref in ext["classes"] | ext["members"])
    ]
    untranslated = sorted(name for name, ext in checked.items() if ext["untranslated"])

    android_classes = Counter()
    other_classes = Counter()
    members = Counter()
    for ext in checked.values():
        for ref in ext["classes"]:
            (android_classes if is_android(ref) else other_classes)[ref] += 1
        members.update(ext["members"])

    levels = []
    if any(ext["sources"] is not None for ext in checked.values()):
        created = [name for name, ext in checked.items() if creates_sources(ext)]
        levels = ["| Converts (dex2jar) | {} |".format(len(checked)), "| Creates its sources | {} |".format(len(created))]
        if any(ext["clients"] is not None for ext in checked.values()):
            built = [name for name in created if builds_clients(checked[name])]
            levels.append("| Builds the HTTP client of every source | {} |".format(len(built)))

    with_sources = any(ext["sources"] is not None for ext in checked.values())
    with_clients = any(ext["clients"] is not None for ext in checked.values())
    if with_sources:
        what = "sources are created and their HTTP clients built" if with_clients else "sources are created"
        instantiated = (
            f"; each extension's {what} in a job without secrets. The check makes no request; requests made by "
            "extension code are refused (`Network:` lines in the report)."
        )
    else:
        instantiated = "."
    out = [
        "## Link check of the Keiyoushi catalogue",
        "",
        f"Index: `keiyoushi/extensions` repo branch at `{sys.argv[2]}`. Conversion (dex2jar) and reference resolution",
        "against the packaged app's jars and the runner's JDK" + instantiated,
        "\"Resolves\" means every class, method and field the extension references exists on the desktop, not that",
        "its sources work.",
        "",
        "| Extensions | Count |",
        "|---|---:|",
        f"| In the report | {total} |",
        *levels,
        f"| Every reference resolves | {len(clean)} |",
        f"| Missing only `android.*` / `androidx.*` / `dalvik.*` symbols | {len(android_only)} |",
        f"| Missing symbols of other libraries (host gaps) | {len(host_gaps)} |",
        f"| With methods dex2jar could not translate | {len(untranslated)} |",
        f"| Could not be checked | {len(failed)} |",
        "",
    ]
    out += table(
        "Android classes the desktop lacks, or lacks members of, by the number of extensions that reference them",
        android_classes,
        total,
    )
    out += table("Classes of other libraries the desktop lacks, or lacks members of (host gaps)", other_classes, total)
    out += table("Most common missing members", members, total)
    not_created = sorted(name for name, ext in checked.items() if ext["sources"] is not None and not creates_sources(ext))
    if not_created:
        out += ["### Sources not created", ""]
        out += [f"- `{name}`: {md(checked[name]['sources'])}" for name in not_created[:LISTED]]
        if len(not_created) > LISTED:
            out.append(f"- … {len(not_created) - LISTED} more in the report")
        out.append("")
    not_built = sorted(
        name for name, ext in checked.items() if ext["clients"] is not None and not builds_clients(ext)
    )
    if not_built:
        out += ["### HTTP client not built", ""]
        out += [f"- `{name}`: {md(checked[name]['clients'])}" for name in not_built[:LISTED]]
        if len(not_built) > LISTED:
            out.append(f"- … {len(not_built) - LISTED} more in the report")
        out.append("")
    online = sorted(name for name, ext in checked.items() if ext["network"] is not None)
    if online:
        out += [f"### Requests refused while sources were created or clients built ({len(online)})", ""]
        out += [f"- `{name}`: {md(checked[name]['network'])}" for name in online[:LISTED]]
        if len(online) > LISTED:
            out.append(f"- … {len(online) - LISTED} more in the report")
        out.append("")
    if failed:
        out += ["### Could not be checked", ""]
        out += [f"- `{name}`: {md(extensions[name]['error'])}" for name in failed[:LISTED]]
        if len(failed) > LISTED:
            out.append(f"- … {len(failed) - LISTED} more in the report")
        out.append("")
    print("\n".join(out))


if __name__ == "__main__":
    main()
