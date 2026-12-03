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


if __name__ == "__main__":
    unittest.main()
