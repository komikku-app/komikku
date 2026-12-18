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

    def test_touched_rows_keep_their_computed_order_when_untouched_rows_move(self):
        main = ["## Commits", "| Status |", "|:-:|"]
        a, b, c, d = (row("", h * 10) for h in "abcd")
        # `update` moved untouched d and c while the pick touched a and b; a and b must stay in computed order
        out = s.place(main + [a, b, c, d], main + [a, d, b, c], {"aaaaaaaaaa", "bbbbbbbbbb"})
        self.assertEqual(out, main + [a, d, b, c])


class RecountEmptyUpstreamTest(unittest.TestCase):
    def test_an_upstream_with_no_rows_left_gets_zeros(self):
        lines = ["| mihon | 9 | 9 | 9 | 9 | 9 | 9 |", "## Commits", "", "## Gone from upstream", row("O", "aaaaaaaaaa")]
        self.assertEqual(s.recount(lines)[0], "| mihon | 0 | 0 | 0 | 0 | 0 | 0 |")


if __name__ == "__main__":
    unittest.main()
