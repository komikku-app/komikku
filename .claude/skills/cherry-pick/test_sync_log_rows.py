#!/usr/bin/env python3
"""Tests for sync_log_rows.py. Run: python3 -m unittest test_sync_log_rows (from this folder)."""
from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import sync_log_rows as s  # noqa: E402


def row(status: str, short: str, upstream: str = "mihon") -> str:
    status = status or " "  # an empty Status is written as one space, as the log script does
    return f"| {status} | [{short}](https://github.com/o/r/commit/{short}) | {upstream} | 2026-01-01 | t | a | |"


class RecountTest(unittest.TestCase):
    def test_counts_the_main_table_only(self):
        lines = [
            "| mihon | 9 | 9 | 9 | 9 | 9 | 9 |",
            "| tachiyomiSY | 9 | 9 | 9 | 9 | 9 | 9 |",
            "## Commits",
            row("O", "aaaaaaaaaa"),
            row("?", "bbbbbbbbbb"),
            row("", "cccccccccc", "↳ tachiyomiSY"),
            "",
            "## Gone from upstream",
            row("X", "dddddddddd"),
            row("", "eeeeeeeeee", "tachiyomiSY"),
        ]
        out = s.recount(lines)
        self.assertEqual(out[0], "| mihon | 1 | 1 | 0 | 0 | 0 | 2 |")
        self.assertEqual(out[1], "| tachiyomiSY | 0 | 0 | 0 | 1 | 0 | 1 |")
        self.assertEqual(out[2:], lines[2:])


class PlaceTest(unittest.TestCase):
    def test_a_row_moved_to_the_end_stays_above_the_gone_section(self):
        main = ["## Commits", "| Status |", "|:-:|"]
        gone = ["", "## Gone from upstream", "", "| Status |", "|:-:|", row("", "eeeeeeeeee")]
        c, a, b = row("O", "cccccccccc"), row("", "aaaaaaaaaa"), row("", "bbbbbbbbbb")
        out = s.place(main + [c, a, b] + gone, main + [a, b, c] + gone, {"cccccccccc"})
        self.assertEqual(out, main + [a, b, c] + gone)

    def test_touched_rows_keep_their_order_when_the_update_also_moves_an_untouched_row(self):
        main = ["## Commits", "| Status |", "|:-:|"]
        gone = ["", "## Gone from upstream", "", "| Status |", "|:-:|", row("", "eeeeeeeeee")]
        a, b, c, d = row("O", "aaaaaaaaaa"), row("O", "bbbbbbbbbb"), row("", "cccccccccc"), row("", "dddddddddd")
        out = s.place(main + [a, b, c, d] + gone, main + [a, d, b, c] + gone, {"aaaaaaaaaa", "bbbbbbbbbb"})
        # the touched block (a, b in updated order) goes to the top; untouched rows keep their marked order
        self.assertEqual(out, main + [a, b, c, d] + gone)

    def test_a_touched_row_is_not_split_from_its_anchor_by_crossed_rows(self):
        main = ["## Commits", "| Status |", "|:-:|"]
        gone = ["", "## Gone from upstream", "", "| Status |", "|:-:|", row("", "eeeeeeeeee")]
        y, x, z, n = row("", "cccccccccc"), row("O", "aaaaaaaaaa"), row("", "bbbbbbbbbb"), row("", "dddddddddd")
        out = s.place(main + [y, x, z, n] + gone, main + [x, n, y, z] + gone, {"aaaaaaaaaa"})
        self.assertEqual(out, main + [x, y, z, n] + gone)


class RecountEmptyUpstreamTest(unittest.TestCase):
    def test_an_upstream_with_no_rows_left_gets_zeros(self):
        lines = ["| mihon | 9 | 9 | 9 | 9 | 9 | 9 |", "## Commits", "", "## Gone from upstream", row("O", "aaaaaaaaaa")]
        self.assertEqual(s.recount(lines)[0], "| mihon | 0 | 0 | 0 | 0 | 0 | 0 |")


if __name__ == "__main__":
    unittest.main()
