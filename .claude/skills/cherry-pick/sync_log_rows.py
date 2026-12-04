#!/usr/bin/env python3
"""Move the cherry-pick log rows a pick touched to where the log script now places them, and recount the summary.

Run it after `update_cherrypick_log.py mark` has changed the pick's rows in the working tree's `cherrypick_log.md`
(cherry-pick skill step 4). It:

1. finds the rows the pick touched: those whose line differs from the log in `--base` (default `HEAD`, the log
   before the pick's marks);
2. runs `update_cherrypick_log.py update --no-fetch`, which places rows by their new statuses;
3. keeps only where that run put the touched rows in the main table. Everything else the run changed is dropped: new
   rows, other rows' moves or Details, the header, the summary and the "Gone from upstream" section. The touched rows
   keep their content from step 1;
4. recounts the status of every row in the main table (not the "Gone from upstream" section) into the summary table.

The result is written back to `cherrypick_log.md`, unstaged.
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from collections import Counter, defaultdict
from pathlib import Path

LOG = "cherrypick_log.md"
UPDATE = ".claude/skills/cherrypick-log/update_cherrypick_log.py"
ROW = re.compile(r"\| . \| \[([0-9a-f]{10})\]")
SUMMARY = re.compile(r"\| (\S+) \| \d+ \| \d+ \| \d+ \| \d+ \| \d+ \| \d+ \|$")
STATUS_COLUMN = {"O": "O", "?": "?", "X": "X", "": "empty"}
GONE_HEADING = "## Gone from upstream"  # rows below it aren't counted in the summary


def key(line: str) -> str | None:
    m = ROW.match(line)
    return m.group(1) if m else None


def cells(line: str) -> list[str]:
    return [c.strip() for c in re.split(r"(?<!\\)\|", line)[1:-1]]


def touched_rows(base: list[str], marked: list[str]) -> set[str]:
    """Rows whose line changed (or that are new) between the base log and the marked one."""
    before = {key(line): line for line in base if key(line)}
    return {h for line in marked if (h := key(line)) and before.get(h) != line}


def split_gone(lines: list[str]) -> tuple[list[str], list[str]]:
    """`lines` cut at the "## Gone from upstream" heading: the main table and everything above it, then the rest."""
    at = next((i for i, line in enumerate(lines) if line.strip() == GONE_HEADING), len(lines))
    return lines[:at], lines[at:]


def place(marked: list[str], updated: list[str], touched: set[str]) -> list[str]:
    """`marked` with each touched row moved to its position in `updated`; every other row stays where it is. Only
    the main table is reordered: the "Gone from upstream" section is kept as it is, and no row moves into it."""
    marked, gone = split_gone(marked)
    order = [key(line) for line in split_gone(updated)[0] if key(line)]
    movable = touched & set(order)  # a touched row the update didn't list in the main table stays where it is
    rows = {key(line): line for line in marked if key(line) in movable}
    result = [line for line in marked if key(line) not in movable]
    present = {key(line) for line in result if key(line)}
    # where the table's rows start: every line above the first row is kept, so its index is the same in `result`
    first_row = next((j for j, line in enumerate(marked) if key(line)), len(marked))
    for i in range(len(order) - 1, -1, -1):  # back to front, so the row after each one is already placed
        h = order[i]
        if h not in movable:
            continue
        after = next((n for n in order[i + 1:] if n in present), None)
        if after is None:
            at = max((j + 1 for j, line in enumerate(result) if key(line)), default=first_row)
        else:
            at = next(j for j, line in enumerate(result) if key(line) == after)
        result.insert(at, rows[h])
        present.add(h)
    return result + gone


def recount(lines: list[str]) -> list[str]:
    """`lines` with the summary table recounted from the rows of the main table, as the log script counts them: rows
    under "## Gone from upstream" are no longer upstream's and don't count, so an upstream with no rows left in the
    main table gets zeros."""
    counts: dict[str, Counter] = defaultdict(Counter)
    for line in lines:
        if line.strip() == GONE_HEADING:
            break
        if key(line):
            c = cells(line)
            upstream = c[2].replace("↳", "").strip()
            counts[upstream]["total"] += 1
            counts[upstream][STATUS_COLUMN.get(c[0], "other")] += 1
    out = []
    for line in lines:
        m = SUMMARY.match(line)
        if m:
            n = counts[m.group(1)]
            line = f"| {m.group(1)} | {n['O']} | {n['?']} | {n['X']} | {n['empty']} | {n['other']} | {n['total']} |"
        out.append(line)
    return out


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base", default="HEAD", help="revision holding the log before the pick's marks (default HEAD)")
    args = parser.parse_args()

    root = Path(subprocess.run(["git", "rev-parse", "--show-toplevel"], capture_output=True, text=True, check=True)
                .stdout.strip())
    path = root / LOG
    base = subprocess.run(["git", "show", f"{args.base}:{LOG}"], cwd=root, capture_output=True, text=True,
                          check=True).stdout.split("\n")
    marked_text = path.read_text()
    marked = marked_text.split("\n")
    touched = touched_rows(base, marked)
    if not touched:
        print("no rows changed against", args.base)
        return 0
    try:
        run = subprocess.run([sys.executable, UPDATE, "update", "--no-fetch"], cwd=root, capture_output=True, text=True)
        updated = path.read_text().split("\n")
    finally:
        path.write_text(marked_text)  # never leave the full update behind
    if run.returncode != 0:
        sys.stderr.write(run.stdout + run.stderr)
        return run.returncode
    result = recount(place(marked, updated, touched))
    path.write_text("\n".join(result))
    def neighbours(lines: list[str]) -> dict[str, tuple[str | None, str | None]]:
        keys = [key(line) for line in lines if key(line)]
        return {h: (keys[i - 1] if i else None, keys[i + 1] if i + 1 < len(keys) else None) for i, h in enumerate(keys)}

    before, after = neighbours(marked), neighbours(result)
    moved = sorted(h for h in touched if h in after and after[h] != before.get(h))
    print(f"rows touched: {', '.join(sorted(touched))}")
    print(f"rows moved: {', '.join(moved) or 'none'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
