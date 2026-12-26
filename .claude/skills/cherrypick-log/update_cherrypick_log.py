#!/usr/bin/env python3
"""
Upstream cherry-pick log generator.

Builds and maintains a Markdown todo list (default: ``cherrypick_log.md`` in the repo
root) of upstream commits that may still need to be cherry-picked into this fork.

How it works (full explanation in README.md next to this file):

* Upstreams are set in ``config.json``: one ``main_upstream`` (the *primary*, e.g. mihon for
  Komikku), whose commits define the order of the list, and one or more
  ``additional_upstreams`` (*secondaries*, e.g. tachiyomiSY), whose commits are interleaved
  with the primary's.
* Only non-merge commits whose committer date is on/after ``since`` are listed. ``since`` is
  per repo: set it in ``config.json`` or override it with ``--since YYYY-MM-DD``. The target
  branch (``target_branch``, default ``master``) can be overridden with ``--target BRANCH``.
  Commits whose author matches ``exclude_identity_regex`` (e.g. Renovate) are dropped, along with
  secondary copies of them, unless a ``Co-authored-by`` doesn't match it (a person who worked on the
  bot's change): those are listed, and so is such a co-authored copy of a dropped commit. An upstream's optional
  ``exclude_only_paths`` drops its commits whose changed files are all under those paths;
  a secondary copy of such a primary commit is judged by its own files. Such a commit is
  kept anyway, as *repo-wide* (Details ``repo-wide: N modules``), when it touches at least
  the upstream's ``repo_wide_min_modules`` modules.
* A secondary commit is paired with the primary commit it copies, checked in this order:
  ``cherry picked from commit <hash>`` marker, then the same PR number with a similar
  title, then the same title and author. Similar titles must start with the same ``Revert`` /
  ``Reapply`` words, so a revert is never taken for the commit it reverts (nor, on the target
  branch, for a pick of it). A copy is shown directly above its original, unless
  its original is already ``O`` / ``X`` and the copy itself is not: then it is placed like a
  secondary-only commit (still labelled ``↳``).
  A secondary-only commit is shown directly below the group (the copies and their original) of the nearest
  NEWER secondary commit that copies a primary commit and is still shown above it. If there is none, it is placed
  by its date like a primary commit: above the newest primary commit (and its copies) that isn't newer than it.
  A copy that is ``O`` / ``X`` together with its originals anchors nothing: the secondary-only commits after it
  go by their date.
* Status column: ``O`` cherry-picked into the target branch, ``?`` maybe, empty = not
  found, ``X`` = will not pick (set by hand). Detection uses the target branch's history,
  ``cherry picked from commit`` markers (a ``github.com/…/commit/<hash>`` link doesn't count), ``owner/repo#N`` PR
  references and titles.
  A marker only proves ``O`` when the target commits citing the commit changed all of its
  files that apply to the fork (outside ``exclude_only_paths`` and ``partial_ignore_paths``,
  inside ``partial_check_paths``);
  otherwise it is a partial pick (``?``), and so are title or PR matches on those commits.
  Rows already marked ``O`` skip this check.
  A dependency commit (author or a co-author matches ``exclude_identity_regex``) never gets ``O`` from a title match
  alone (``title`` ``?``, as every update of a dependency has the same title). When nothing else finds it ``O``, its
  versions decide: ``O`` when it only changes versions (catalogs, the Gradle wrapper, workflow action pins) and the
  target branch's tip declares every one of those dependencies the same way, at any version (Details count those
  older here); otherwise ``?`` with the reason: another change (a file, alias, bundle, unused ``[versions]`` key or
  workflow step), a dependency missing here (with the upstream commit that added it and its status here), or one
  declared another way (inline instead of ``version.ref``, another catalog file, a build script, a tag instead of a
  pinned hash) (README "Dependency commits").
  A commit and its copies in other upstreams share one status, except that a secondary copy that would be ``O`` only
  through its primary original is compared with it first (``copy_check``); a copy that makes a different change stays
  ``?``. ``mark --status O`` runs the same check, and ``update --recheck-copies`` rechecks copies already ``O``.
* Re-running keeps ``O`` / ``X`` (and any other hand-written status) and the Notes
  column, re-checks empty / ``?`` rows (keeping an AI verdict unless ``O`` evidence appears,
  and always keeping a ``?`` with a ``Partial <date>:`` / ``Folded <date>:`` note),
  adds new upstream commits, and moves commits
  that disappeared from upstream into a "Gone from upstream" section. Rows dated before
  ``since`` that are already in the file (added by a one-off pass over older history) are
  kept as they are at the end of the list; an empty / ``?`` one only changes to ``O``.
* Commits that cancel each other out (``This reverts commit …`` chains) are flagged ``?``
  with a ``Cancels out (script):`` note for a human (or the AI review) to decide, but only
  while the fork has none of them (all rows empty / ``?``) and none is AI-reviewed. The flags
  are recomputed on every run. Commits that only bump the app version are marked ``X`` by
  the AI review, and so are repo-wide rows that turn out not to apply to the fork.

Commands:
    update     (default) fetch upstreams and regenerate the log
    uncertain  list rows still needing review (used by the AI skill, SKILL.md)
    mark       set Status / Notes of one row without hand-editing the table

Only the Python 3.9+ standard library and ``git`` are required (3.11+ for the dependency-version check, which
needs ``tomllib``).
"""

from __future__ import annotations

import argparse
import datetime as dt
import difflib
import json
import re
import subprocess
import sys
from collections import Counter, defaultdict
from collections.abc import Callable, Collection
from dataclasses import dataclass, field
from pathlib import Path

try:
    import tomllib  # Python 3.11+; without it the dependency-version check is off
except ImportError:  # pragma: no cover
    tomllib = None

SCRIPT_DIR = Path(__file__).resolve().parent
DEFAULT_CONFIG = SCRIPT_DIR / "config.json"
README_REL = ".claude/skills/cherrypick-log/README.md"

STATUS_DONE = "O"
STATUS_MAYBE = "?"
STATUS_SKIP = "X"
RECHECKED_STATUSES = ("", STATUS_MAYBE)
# Notes written by the AI review start with this; an empty status with such a note is a
# reviewed "not picked" verdict and is only overridden by strong (O) evidence.
AI_NOTE_MARK = "AI checked"
# Notes the cherry-pick skill writes for a partial pick ("Partial <date>: …", or "Folded <date>: …" when only a part
# was folded into another pick). The '?' they come with is set by hand and always kept: detection only sees whole files
# and citing commits, so it would reset it, and it can't see a left-out part under ``partial_ignore_paths`` (such as a
# SQLDelight migration), so even O evidence doesn't prove the rest was picked. Mark the row O by hand once it is.
PARTIAL_NOTE_RE = re.compile(r"\b(?:Partial|Folded) \d{4}-\d{2}-\d{2}:")
# Notes for rows the script itself flags '?' (commits that cancel each other out). Older versions
# marked them X with an "Omitted (script):" note; such rows are released the same way.
REVERT_NOTE_MARK = "Cancels out (script):"
SCRIPT_NOTE_MARKS = (REVERT_NOTE_MARK, "Omitted (script):")
OMIT_WAS_RE = re.compile(r"\[was: ([^\]]*)\]")
NOTE_SPLIT_RE = re.compile(r"((?<!&lt);\s*)")  # capturing: re.split keeps the separators

COLUMNS = ["Status", "Commit", "Upstream", "Date", "Title", "Author", "Details", "Notes"]
SHORT_LEN = 10
# Details of a commit kept although it only changes `exclude_only_paths`, because it touches many modules.
REPO_WIDE_MARK = "repo-wide:"
# A file's module is the directory before its first nested one of these (Gradle / Android module layout).
MODULE_SUBDIRS = ("src", "res", "assets")

LOG_FORMAT = "%H%x1f%cs%x1f%an%x1f%ae%x1f%cn%x1f%ce%x1f%B%x1e"

REVERT_RE = re.compile(r"This reverts commit ([0-9a-f]{7,40})", re.I)
REVERT_PREFIX_RE = re.compile(r"(?:(?:revert|reapply)\b\s*)*")  # on a normalized (lower-case) title
CHERRY_RE = re.compile(r"cherry[- ]picked from commit ([0-9a-f]{7,40})", re.I)
SUBJECT_PR_RE = re.compile(r"\((?:([\w.-]+/[\w.-]+))?#(\d+)\)")
QUALIFIED_REF_RE = re.compile(
    r"(?:https?://github\.com/([\w.-]+/[\w.-]+)/pull/(\d+))|(?<![\w/.-])([\w.-]+/[\w.-]+)#(\d+)",
    re.I,
)
# A ref right after one of these words is an issue/PR being referenced, not the change itself.
CLOSING_BEFORE_RE = re.compile(
    r"\b(?:fix(?:es|ed)?|close[sd]?|resolve[sd]?|see|refs?|related to|part of|follow[- ]?up (?:to|of))\s*:?\s*$",
    re.I,
)
CONVENTIONAL_RE = re.compile(
    r"^(?:feat|fix|chore|refactor|perf|docs?|style|tests?|build|ci|i18n|deps|revert)(?:\([^)]*\))?!?:\s*",
    re.I,
)
BULLET_RE = re.compile(r"^\s*(?:[-*•+]|\d+[.)])\s+")
CO_AUTHOR_RE = re.compile(r"^co-authored-by:(.*)$", re.I | re.M)
ROW_LINK_RE = re.compile(r"\]\(https://github\.com/([\w.-]+/[\w.-]+)/commit/([0-9a-f]{40})\)")
CELL_SPLIT_RE = re.compile(r"(?<!\\)\|")

# Changed lines that don't tell two copies of a change apart, in any file: imports and fork markers (`// SY -->`,
# `-- KMK <--`, …).
TRIVIAL_DIFF_LINE_RE = re.compile(r"^(?:import\s|(?://|--|/\*|#|<!--)\s*(?:SY|EXH|KMK|TachiyomiSY)\b)")
# Each upstream's own app version, trivial only in a Gradle build file: elsewhere `versionCode = …` is code, such as an
# extension's version in a model.
BUILD_VERSION_LINE_RE = re.compile(r"^(?:versionCode|versionName)\s*=")
# The version of an app migration, trivial only in an app migration (each fork numbers them by its own versionCode).
MIGRATION_VERSION_LINE_RE = re.compile(r"^override val version: Float =")
# Inline fork markers (`/* SY --> */`, `// KMK <--` at a line's end), removed before comparing.
INLINE_MARKER_RE = re.compile(r"\s*(?:/\*\s*(?:SY|EXH|KMK)\s*(?:-->|<--)?\s*\*/|//\s*(?:SY|EXH|KMK)\s*(?:-->|<--)\s*$)")
# App names each fork puts in its user-facing strings ("… stored in Mihon"), compared as one.
# Allow lowercase grammatical suffixes (Mihonda, Tachiyomi's), while keeping identifiers such as
# `MihonSettings` and `TachiyomiSettings` distinct.
APP_NAME_RE = re.compile(r"\b(?:TachiyomiSY|Tachiyomi|Mihon|Komikku)[a-z]*(?![A-Za-z0-9_])")
APP_NAME_REPLACEMENT = "<app>"
# String resources whose changed lines are all user-facing text (not code).
STRING_RESOURCE_NAMES = ("strings.xml", "plurals.xml")
# Details text of a secondary row whose O came only from its primary original and whose change differs from it.
COPY_DIFF_MARK = "differs from"
# Details of a secondary row naming the primary commits it copies: "pick of mihon `abc`, `def` …".
PICK_OF_RE = re.compile(r"pick of (\S+) ((?:`[0-9a-f]{7,40}`(?:, )?)+)")

MIN_TITLE_WORDS = 3
SIMILARITY = 0.85
# A secondary copy can land before its primary original (picked from the PR before it was merged).
PAIR_DATE_SLACK_DAYS = 30
# Title matches only count if the target commit is at most this much older than the upstream commit
# (it may be older when the change was written in the fork first and upstreamed later).
TITLE_MAX_EARLIER_DAYS = 180


def days_between(earlier: str, later: str) -> int:
    return (dt.date.fromisoformat(later) - dt.date.fromisoformat(earlier)).days


# --------------------------------------------------------------------------- git helpers


def git(*args: str, cwd: Path, check: bool = True, stdin: str | None = None) -> str:
    proc = subprocess.run(
        ["git", *args],
        cwd=cwd,
        input=stdin,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    if check and proc.returncode != 0:
        sys.exit(f"git {' '.join(args)} failed:\n{proc.stderr.strip()}")
    return proc.stdout


def git_ok(*args: str, cwd: Path) -> bool:
    return subprocess.run(["git", *args], cwd=cwd, capture_output=True).returncode == 0


# --------------------------------------------------------------------------- model


def norm_title(text: str) -> str:
    """Normalize a commit title for comparison (case, PR refs, conventional prefix, quotes)."""
    s = CONVENTIONAL_RE.sub("", text.strip())
    s = re.sub(r"\s*\((?:[\w.-]+/[\w.-]+)?#\d+\)", "", s)
    s = re.sub(r"[`\"'“”‘’]", "", s)
    s = re.sub(r"\s+", " ", s).strip().rstrip(".").strip()
    return s.lower()


def revert_prefix(norm: str) -> str:
    """Leading ``revert`` / ``reapply`` words of a normalized title (``revert reapply`` for ``Revert "Reapply "X""``)."""
    return REVERT_PREFIX_RE.match(norm).group().strip()


def similar(a: str, b: str) -> bool:
    if not a or not b:
        return False
    if a == b:
        return True
    if revert_prefix(a) != revert_prefix(b):
        return False  # ``Revert "X"`` undoes X, though its title contains X's
    shorter, longer = sorted((a, b), key=len)
    if len(shorter) >= 12 and shorter in longer:
        return True
    return difflib.SequenceMatcher(None, a, b).ratio() >= SIMILARITY


@dataclass
class Commit:
    full: str
    date: str
    author: str
    author_email: str
    committer: str
    committer_email: str
    message: str
    repo: str = ""  # upstream name, e.g. "mihon"
    subject: str = field(init=False)
    norm: str = field(init=False)
    prs: list[tuple[str | None, int]] = field(init=False)

    def __post_init__(self) -> None:
        lines = [line for line in self.message.splitlines() if line.strip()]
        self.subject = lines[0].strip() if lines else ""
        self.norm = norm_title(self.subject)
        self.prs = [(m.group(1), int(m.group(2))) for m in SUBJECT_PR_RE.finditer(self.subject)]

    @property
    def short(self) -> str:
        return self.full[:SHORT_LEN]

    def co_authors(self) -> list[str]:
        return [co.strip() for co in CO_AUTHOR_RE.findall(self.message) if co.strip()]


def parse_log(text: str, repo: str = "") -> list[Commit]:
    commits = []
    for record in text.split("\x1e"):
        record = record.strip("\n")
        if not record:
            continue
        parts = record.split("\x1f")
        if len(parts) < 7:
            continue
        commits.append(Commit(*parts[:6], "\x1f".join(parts[6:]), repo=repo))
    return commits


def only_under(paths: list[str], prefixes: list[str]) -> bool:
    """True if there is at least one path and every path is one of `prefixes` or inside it."""
    return bool(paths) and all(any(p == d or p.startswith(d + "/") for d in prefixes) for p in paths)


def module_of(path: str) -> str:
    """The module a file belongs to: the directory before its first nested src/, res/ or assets/, else its directory."""
    dirs = path.split("/")[:-1]
    for i, part in enumerate(dirs):
        if i and part in MODULE_SUBDIRS:
            return "/".join(dirs[:i])
    return "/".join(dirs)


def parse_name_only(text: str) -> dict[str, list[str]]:
    """Changed paths per commit from ``git log --format=%x1e%H --name-only`` output."""
    changed = {}
    for record in text.split("\x1e"):
        lines = [line for line in record.splitlines() if line.strip()]
        if lines:
            changed[lines[0]] = lines[1:]
    return changed


def parse_name_status(text: str) -> dict[str, list[tuple[str, str]]]:
    """(status letter, path) pairs per commit from ``git log --format=%x1e%H --name-status --no-renames`` output."""
    changed = {}
    for h, lines in parse_name_only(text).items():
        pairs = [line.split("\t", 1) for line in lines]
        changed[h] = [(st[:1], path) for st, path in pairs]
    return changed


def checked_paths(up: Upstream, changes: list[tuple[str, str]]) -> list[tuple[str, str]]:
    """The (status letter, path) pairs of an `up` commit that a pick of it is expected to carry."""
    return [
        (status, path)
        for status, path in changes
        if not only_under([path], up.exclude_only_paths)
        and (not up.partial_check_paths or only_under([path], up.partial_check_paths))
        and not only_under([path], up.partial_ignore_paths)
    ]


def name_key(path: str) -> tuple[str, str]:
    """A file's module and name, which match it with a copy that moved to another package here."""
    return module_of(path), path.rsplit("/", 1)[-1]


def unpicked_files(
    changes: list[tuple[str, str]],
    picked: set[str],
    here: set[str],
) -> tuple[list[str], int]:
    """Files of an upstream commit that the target commits citing it left out, and how many of its files apply here.

    `changes` are the upstream commit's `checked_paths`, `picked` the paths changed by the target commits citing it,
    `here` the files the target branch had (in the modules of `changes`) when the first of them was made.
    A file the target branch had at the same path counts as picked only when they changed that path. One it had only
    at an adapted path (a file of the same name in the same module: a package moved for this repo) counts as picked
    when they changed a file of that name in that module. A new file applies when its module was there or the citing
    commits change it. Anything else changes or deletes a file that isn't here (code this repo dropped or never had),
    or adds one to a module this repo doesn't have.
    """
    here_names = {name_key(p) for p in here}
    here_dirs = {"/".join(p.split("/")[:i]) for p in here for i in range(1, p.count("/") + 1)}
    picked_names = {name_key(p) for p in picked}
    picked_modules = {module_of(p) for p in picked}
    applicable, missing = 0, []
    for status, path in changes:
        key = name_key(path)
        if path in here:
            carried = path in picked
        elif key in here_names or key in picked_names:
            carried = key in picked_names
        elif status == "A" and (not key[0] or key[0] in here_dirs or key[0] in picked_modules):
            carried = False  # a new file in a module the target has
        else:
            continue  # a file this repo doesn't have, or a new file in a module it doesn't have
        applicable += 1
        if not carried:
            missing.append(path)
    return missing, applicable


def is_string_resource(path: str) -> bool:
    """True for an Android/moko string resource file (``i18n*/**/strings.xml`` or ``plurals.xml``)."""
    parts = path.split("/")
    return any(part.startswith("i18n") for part in parts[:-1]) and parts[-1] in STRING_RESOURCE_NAMES


class StringResourceNormalizer:
    """Normalize user-facing text in string-resource lines, tracking tags and comments across lines."""

    def __init__(self) -> None:
        self.in_comment = False
        self.in_tag = False
        self.tag_quote: str | None = None

    def normalize_line(self, line: str) -> str:
        out: list[str] = []
        i, n = 0, len(line)
        while i < n:
            if self.in_comment:
                end = line.find("-->", i)
                if end < 0:
                    out.append(line[i:])
                    break
                out.append(line[i : end + 3])
                self.in_comment = False
                i = end + 3
                continue
            if self.in_tag:
                ch = line[i]
                out.append(ch)
                i += 1
                if self.tag_quote:
                    if ch == self.tag_quote:
                        self.tag_quote = None
                elif ch in "\"'":
                    self.tag_quote = ch
                elif ch == ">":
                    self.in_tag = False
                continue
            if line.startswith("<!--", i):
                self.in_comment = True
                out.append("<!--")
                i += 4
                continue
            if line[i] == "<":
                self.in_tag = True
                out.append("<")
                i += 1
                continue
            end = line.find("<", i)
            if end < 0:
                end = n
            out.append(APP_NAME_RE.sub(APP_NAME_REPLACEMENT, line[i:end]))
            i = end
        return "".join(out)


def replace_app_names_in_string_resource_line(line: str) -> str:
    """Normalize user-facing text nodes in a string resource line, leaving tags, attributes and comments unchanged."""
    return StringResourceNormalizer().normalize_line(line)


@dataclass(frozen=True)
class _QuoteSpec:
    normalize: bool = True
    brace: bool = False  # `${...}` interpolation
    ident: bool = False  # `$name` interpolation
    escapes: bool = True
    doubled: bool = False  # SQL-style `''` / `""` escaping
    python_brace: bool = False  # Python f-string `{...}`
    always_multiline: bool = False  # shell quotes may span lines without a trailing backslash
    backslash_continue: bool = False  # a quote line ending in `\` continues on the next line


@dataclass
class _Syntax:
    language: str = "none"
    line_tokens: tuple[str, ...] = ()
    block_open: str | None = None
    block_close: str | None = None
    block_nested: bool = False
    normalize_literals: bool = False
    quotes: dict[str, _QuoteSpec] = field(default_factory=dict)
    triple_quotes: bool = False


IDENT_INTERP_RE = re.compile(r"\$[A-Za-z_][A-Za-z0-9_]*")
CSTYLE_EXTS = ("java", "c", "h", "cc", "cpp", "hpp", "cxx", "cs", "go", "rs", "swift", "dart", "scala", "groovy")


def _comment_syntax(path: str) -> _Syntax:
    """The comments, strings and interpolation rules of a file's language."""
    name = path.rsplit("/", 1)[-1]
    ext = name.rsplit(".", 1)[-1].lower() if "." in name else ""
    if ext == "py":
        quotes = {'"': _QuoteSpec(backslash_continue=True), "'": _QuoteSpec(backslash_continue=True)}
        return _Syntax("python", ("#",), None, None, False, True, quotes, True)
    if ext in ("sh", "bash", "zsh"):
        quotes = {
            '"': _QuoteSpec(brace=True, ident=True, escapes=True, always_multiline=True),
            "'": _QuoteSpec(escapes=False, always_multiline=True),
        }
        return _Syntax("shell", ("#",), None, None, False, True, quotes)
    if ext in ("yml", "yaml", "toml"):
        quotes = {'"': _QuoteSpec(escapes=ext == "toml"), "'": _QuoteSpec(escapes=False)}
        return _Syntax("config", ("#",), None, None, False, True, quotes, ext == "toml")
    if ext in ("sq", "sql"):
        quotes = {
            "'": _QuoteSpec(escapes=False, doubled=True),
            '"': _QuoteSpec(normalize=False, escapes=False, doubled=True),
            "`": _QuoteSpec(normalize=False, escapes=False, doubled=True),
        }
        return _Syntax("sql", ("--",), "/*", "*/", False, True, quotes)
    if ext in ("xml", "html", "htm", "svg"):
        return _Syntax("markup", (), "<!--", "-->", False, False)
    if ext in ("js", "jsx", "mjs", "cjs", "ts", "tsx"):
        quotes = {
            '"': _QuoteSpec(backslash_continue=True),
            "'": _QuoteSpec(backslash_continue=True),
            "`": _QuoteSpec(brace=True),
        }
        return _Syntax("js", ("//",), "/*", "*/", False, True, quotes)
    if path.endswith(".gradle"):
        quotes = {'"': _QuoteSpec(brace=True, ident=True, backslash_continue=True), "'": _QuoteSpec(backslash_continue=True)}
        return _Syntax("groovy", ("//",), "/*", "*/", False, True, quotes, True)
    if ext in ("kt", "kts") or path.endswith(".gradle.kts"):
        quotes = {'"': _QuoteSpec(brace=True, ident=True), "'": _QuoteSpec()}
        return _Syntax("kotlin", ("//",), "/*", "*/", True, True, quotes, True)
    if ext in CSTYLE_EXTS:
        quotes = {'"': _QuoteSpec(backslash_continue=True), "'": _QuoteSpec(backslash_continue=True)}
        return _Syntax("cstyle", ("//",), "/*", "*/", False, True, quotes, True)
    # Documentation and unrecognized files: leave quoted prose unchanged.
    return _Syntax()


class AppNameNormalizer:
    """Normalize app names in code lines while tracking comments, strings and interpolations across lines."""

    def __init__(self, path: str, backticks: bool = False) -> None:
        self.syntax = _comment_syntax(path)
        self.line_tokens = self.syntax.line_tokens
        self.block_open = self.syntax.block_open
        self.block_close = self.syntax.block_close
        self.block_nested = self.syntax.block_nested
        self.quotes = dict(self.syntax.quotes)
        if backticks and "`" not in self.quotes:
            self.quotes["`"] = _QuoteSpec(brace=True)
        self.mode = "code"  # code, block_comment, string, interp
        self.block_depth = 0
        self.string_delim = ""
        self.string_spec: _QuoteSpec | None = None
        self.interp_depth = 0
        self.interp_quote: str | None = None
        self.interp_quote_escapes = True
        self.interp_block_depth = 0

    @staticmethod
    def _python_fstring_prefix(line: str, index: int) -> bool:
        j = index
        while j > 0 and line[j - 1].isalpha():
            j -= 1
        if j > 0 and (line[j - 1].isalnum() or line[j - 1] == "_"):
            return False
        prefix = line[j:index]
        return (
            len(prefix) <= 3
            and all(ch in "rRbBuUfF" for ch in prefix)
            and ("f" in prefix.lower())
        )

    def _quote_spec(self, line: str, index: int, quote: str) -> _QuoteSpec | None:
        spec = self.quotes.get(quote)
        if spec is None:
            return None
        if self.syntax.language == "python" and self._python_fstring_prefix(line, index):
            return _QuoteSpec(
                spec.normalize, spec.brace, spec.ident, spec.escapes, spec.doubled, True,
                spec.always_multiline, spec.backslash_continue,
            )
        return spec

    def _triple_spec(self, spec: _QuoteSpec) -> _QuoteSpec:
        if self.syntax.language == "kotlin":
            return _QuoteSpec(spec.normalize, True, True, False)
        return spec

    def _enter_interp(self, depth: int) -> None:
        self.mode = "interp"
        self.interp_depth = depth
        self.interp_quote = None
        self.interp_quote_escapes = True
        self.interp_block_depth = 0

    def normalize_line(self, line: str) -> str:
        if not self.syntax.normalize_literals:
            return line
        out: list[str] = []
        lit: list[str] = []
        i, n = 0, len(line)
        while i < n:
            if self.mode == "block_comment":
                i = self._normalize_block_comment(line, i, out)
            elif self.mode == "interp":
                i = self._normalize_interp(line, i, n, out)
            elif self.mode == "string":
                i = self._normalize_string(line, i, n, out, lit)
            else:
                i = self._normalize_code(line, i, n, out)
        self._finish_string_mode(line, out, lit)
        return "".join(out)

    def _flush_lit(self, out: list[str], lit: list[str]) -> None:
        if not lit:
            return
        text = "".join(lit)
        lit.clear()
        if self.string_spec is not None and self.string_spec.normalize:
            text = APP_NAME_RE.sub(APP_NAME_REPLACEMENT, text)
        out.append(text)

    def _normalize_block_comment(self, line: str, i: int, out: list[str]) -> int:
        if self.block_nested and self.block_open and line.startswith(self.block_open, i):
            self.block_depth += 1
            out.append(self.block_open)
            return i + len(self.block_open)
        if self.block_close and line.startswith(self.block_close, i):
            self.block_depth -= 1
            out.append(self.block_close)
            if self.block_depth == 0:
                self.mode = "code"
            return i + len(self.block_close)
        out.append(line[i])
        return i + 1

    def _normalize_interp(self, line: str, i: int, n: int, out: list[str]) -> int:
        if self.interp_block_depth > 0:
            return self._normalize_interp_block(line, i, out)
        if self.interp_quote:
            return self._normalize_interp_quote(line, i, n, out)
        if self.block_open and line.startswith(self.block_open, i):
            self.interp_block_depth = 1
            out.append(self.block_open)
            return i + len(self.block_open)
        if any(line.startswith(tok, i) for tok in self.line_tokens):
            out.append(line[i:])
            return n
        ch = line[i]
        if ch in "\"'" or (self.syntax.language == "js" and ch == "`"):
            return self._open_interp_quote(line, i, ch, out)
        if ch == "{":
            self.interp_depth += 1
            out.append(ch)
            return i + 1
        if ch == "}":
            self.interp_depth -= 1
            out.append(ch)
            if self.interp_depth == 0:
                self.mode = "string"
            return i + 1
        out.append(ch)
        return i + 1

    def _normalize_interp_block(self, line: str, i: int, out: list[str]) -> int:
        if self.block_nested and self.block_open and line.startswith(self.block_open, i):
            self.interp_block_depth += 1
            out.append(self.block_open)
            return i + len(self.block_open)
        if self.block_close and line.startswith(self.block_close, i):
            self.interp_block_depth -= 1
            out.append(self.block_close)
            return i + len(self.block_close)
        out.append(line[i])
        return i + 1

    def _normalize_interp_quote(self, line: str, i: int, n: int, out: list[str]) -> int:
        quote = self.interp_quote
        assert quote is not None
        if self.interp_quote_escapes and line[i] == "\\":
            if i + 1 < n:
                out.append(line[i : i + 2])
                return i + 2
            out.append(line[i])
            return i + 1
        if line.startswith(quote, i):
            out.append(quote)
            self.interp_quote = None
            return i + len(quote)
        out.append(line[i])
        return i + 1

    def _open_interp_quote(self, line: str, i: int, ch: str, out: list[str]) -> int:
        if self.syntax.triple_quotes and line.startswith(ch * 3, i):
            self.interp_quote = ch * 3
            self.interp_quote_escapes = self.syntax.language != "kotlin"
            out.append(ch * 3)
            return i + 3
        self.interp_quote = ch
        self.interp_quote_escapes = not (self.syntax.language == "shell" and ch == "'")
        out.append(ch)
        return i + 1

    def _normalize_string(
        self, line: str, i: int, n: int, out: list[str], lit: list[str]
    ) -> int:
        spec = self.string_spec
        delim = self.string_delim
        assert spec is not None
        if line.startswith(delim, i):
            if spec.doubled and len(delim) == 1 and line.startswith(delim * 2, i):
                lit.append(delim * 2)
                return i + 2
            self._flush_lit(out, lit)
            out.append(delim)
            self.mode = "code"
            self.string_delim = ""
            self.string_spec = None
            return i + len(delim)
        ch = line[i]
        if spec.escapes and ch == "\\":
            return self._consume_string_escape(line, i, n, spec, lit)
        if spec.python_brace:
            return self._consume_python_brace(line, i, n, ch, out, lit)
        if ch == "$":
            return self._consume_string_dollar(line, i, n, spec, out, lit)
        lit.append(ch)
        return i + 1

    @staticmethod
    def _consume_string_escape(
        line: str, i: int, n: int, spec: _QuoteSpec, lit: list[str]
    ) -> int:
        if spec.python_brace and i + 1 < n and line[i + 1] == "{":
            lit.append(line[i])
            return i + 1
        if i + 1 < n:
            lit.append(line[i : i + 2])
            return i + 2
        lit.append(line[i])
        return i + 1

    def _consume_python_brace(
        self, line: str, i: int, n: int, ch: str, out: list[str], lit: list[str]
    ) -> int:
        if ch == "{":
            if i + 1 < n and line[i + 1] == "{":
                lit.append("{{")
                return i + 2
            self._flush_lit(out, lit)
            out.append("{")
            self._enter_interp(1)
            return i + 1
        if ch == "}":
            if i + 1 < n and line[i + 1] == "}":
                lit.append("}}")
                return i + 2
            lit.append("}")
            return i + 1
        lit.append(ch)
        return i + 1

    def _consume_string_dollar(
        self, line: str, i: int, n: int, spec: _QuoteSpec, out: list[str], lit: list[str]
    ) -> int:
        if spec.brace and i + 1 < n and line[i + 1] == "{":
            self._flush_lit(out, lit)
            out.append("${")
            self._enter_interp(1)
            return i + 2
        if spec.ident:
            match = IDENT_INTERP_RE.match(line, i)
            if match:
                self._flush_lit(out, lit)
                out.append(match.group(0))
                return match.end()
        lit.append("$")
        return i + 1

    def _normalize_code(self, line: str, i: int, n: int, out: list[str]) -> int:
        if any(line.startswith(tok, i) for tok in self.line_tokens):
            out.append(line[i:])
            return n
        if self.block_open and line.startswith(self.block_open, i):
            out.append(self.block_open)
            self.block_depth = 1
            self.mode = "block_comment"
            return i + len(self.block_open)
        ch = line[i]
        if ch in self.quotes:
            spec = self._quote_spec(line, i, ch)
            if spec is not None:
                return self._open_string(line, i, ch, spec, out)
        out.append(ch)
        return i + 1

    def _open_string(
        self, line: str, i: int, ch: str, spec: _QuoteSpec, out: list[str]
    ) -> int:
        if self.syntax.triple_quotes and line.startswith(ch * 3, i):
            delim = ch * 3
            out.append(delim)
            self.mode = "string"
            self.string_delim = delim
            self.string_spec = self._triple_spec(spec)
            return i + 3
        out.append(ch)
        self.mode = "string"
        self.string_delim = ch
        self.string_spec = spec
        return i + 1

    def _finish_string_mode(self, line: str, out: list[str], lit: list[str]) -> None:
        if self.mode != "string":
            return
        self._flush_lit(out, lit)
        spec = self.string_spec
        delim = self.string_delim
        multiline = len(delim) == 3 or delim == "`"
        if not multiline and spec is not None:
            if spec.always_multiline:
                multiline = True
            elif spec.backslash_continue and _ends_with_backslash(line):
                multiline = True
        if not multiline:
            self.mode = "code"
            self.string_delim = ""
            self.string_spec = None

def _ends_with_backslash(line: str) -> bool:
    count = 0
    for ch in reversed(line):
        if ch != "\\":
            break
        count += 1
    return count % 2 == 1


def replace_app_names_in_literals(line: str, backticks: bool = False, path: str = "app/A.kt") -> str:
    """Replace app names inside string literals of a code line, leaving identifiers, comments and interpolations alone."""
    return AppNameNormalizer(path, backticks).normalize_line(line)


def replace_app_names_in_literal_body(
    body: str, allow_brace: bool, allow_ident: bool, escapes: bool = True,
) -> str:
    """Normalize literal text while preserving template interpolation expressions unchanged."""
    normalizer = AppNameNormalizer("app/A.kt")
    normalizer.mode = "string"
    normalizer.string_delim = "\x00"
    normalizer.string_spec = _QuoteSpec(True, brace=allow_brace, ident=allow_ident, escapes=escapes)
    return normalizer.normalize_line(body)


@dataclass
class _DiffFileState:
    path: str = ""
    header: bool = False
    version_re: re.Pattern[str] | None = None
    string_resource: bool = False
    code_normalizers: dict[str, AppNameNormalizer] = field(default_factory=dict)
    xml_normalizers: dict[str, StringResourceNormalizer] = field(default_factory=dict)


def _diff_version_re(path: str) -> re.Pattern[str] | None:
    if path.endswith((".gradle.kts", ".gradle")):
        return BUILD_VERSION_LINE_RE
    if "/migrations/" in path and path.endswith(".kt"):
        return MIGRATION_VERSION_LINE_RE
    return None


def _start_diff_file(state: _DiffFileState, files: dict[str, Counter], line: str) -> None:
    state.path = line.rsplit(" b/", 1)[-1]
    state.header = True
    files[state.path]  # a file with only trivial changes still counts as changed
    state.code_normalizers.clear()
    state.xml_normalizers.clear()
    state.string_resource = is_string_resource(state.path)
    state.version_re = _diff_version_re(state.path)


def _handle_diff_header(state: _DiffFileState, files: dict[str, Counter], line: str) -> None:
    if line.startswith("@@"):
        state.header = False
    elif line.startswith("Binary files "):
        files[state.path][("~", f"binary {state.path.rsplit('/', 1)[-1]}")] += 1


def _normalize_diff_content(state: _DiffFileState, sign: str, content: str) -> str:
    if state.string_resource:
        normalizer = state.xml_normalizers.get(sign)
        if normalizer is None:
            normalizer = state.xml_normalizers[sign] = StringResourceNormalizer()
        return normalizer.normalize_line(content)
    normalizer = state.code_normalizers.get(sign)
    if normalizer is None:
        normalizer = state.code_normalizers[sign] = AppNameNormalizer(state.path)
    return normalizer.normalize_line(content)


def _is_trivial_diff_line(state: _DiffFileState, content: str) -> bool:
    return (
        not content
        or bool(TRIVIAL_DIFF_LINE_RE.match(content))
        or bool(state.version_re and state.version_re.match(content))
    )


def diff_lines(text: str) -> dict[str, Counter]:
    """Changed lines per file of a ``git show --format= --no-renames`` diff, normalized for `copy_differences`.

    Each line is a (``+`` / ``-``, text) pair with whitespace collapsed, inline fork markers removed and app names
    (Mihon, TachiyomiSY, …) made the same in user-facing text: string resources (``i18n*/**/strings.xml``,
    ``plurals.xml``) and string literals in code lines, while identifiers stay distinct. Context lines (``-U3`` or
    more) update the lexical state of both sides without being compared, so multiline comments and strings stay in
    sync across hunks. Lines that don't tell two copies of a change apart are left out: blank lines, imports (they
    follow the code), fork markers (``// SY -->``, ``// KMK <--``, ``// EXH``), ``versionCode`` / ``versionName`` in
    a Gradle build file (each upstream's own release), an app migration's ``version``, and a line removed and added
    back unchanged in the same file (a re-indent). A binary file counts as one ``("~", "binary <name>")`` pair.
    """
    files: dict[str, Counter] = defaultdict(Counter)
    state = _DiffFileState()

    for line in text.splitlines():
        if line.startswith("diff --git "):
            _start_diff_file(state, files, line)
            continue
        if state.header:
            _handle_diff_header(state, files, line)
            continue
        prefix = line[:1]
        if prefix not in (" ", "+", "-"):
            continue
        content = " ".join(INLINE_MARKER_RE.sub("", line[1:]).split())
        if prefix == " ":
            _normalize_diff_content(state, "-", content)
            _normalize_diff_content(state, "+", content)
            continue
        content = _normalize_diff_content(state, prefix, content)
        if not _is_trivial_diff_line(state, content):
            files[state.path][(prefix, content)] += 1
    for lines in files.values():
        cancel_unchanged(lines)
    return files

def cancel_unchanged(lines: Counter) -> None:
    """Drop each line both removed and added in `lines`, a `diff_lines` file: it is unchanged in the end."""
    for _, content in [k for k in lines if k[0] == "-"]:
        moved = min(lines[("-", content)], lines[("+", content)])
        lines[("-", content)] -= moved
        lines[("+", content)] -= moved
    for key in [k for k, n in lines.items() if n <= 0]:
        del lines[key]


def copy_differences(
    copy: dict[str, Counter],
    originals: dict[str, Counter],
    copy_has: set[str],
) -> tuple[Counter, Counter]:
    """Changed lines only in a secondary copy (`copy`), and only in the primary commits it copies (`originals`).

    Both are `diff_lines` results. Lines are compared without their file, so a copy that keeps the change in another
    path (a module laid out differently) still matches. An original's lines only count as missing from the copy when
    the secondary has that file (`copy_has`): a copy leaving out a file it doesn't have (e.g. ``CHANGELOG.md``) is the
    same change.
    """
    copy_all = sum(copy.values(), Counter())
    originals_all = sum(originals.values(), Counter())
    originals_here = sum((lines for path, lines in originals.items() if path in copy_has), Counter())
    return copy_all - originals_all, originals_here - copy_all


def copy_check(root: Path, copy: str, originals: list[str], primary: Upstream) -> str:
    """Compare a secondary commit with the primary commits it copies: empty when they make the same change.

    Otherwise a Details text saying how much differs. Trivial differences don't count: line numbers, context, whitespace,
    imports, fork markers, app names in user-facing strings, version codes, files the secondary doesn't have, and lines
    of the primary's ``partial_ignore_paths`` the copy leaves out (see `diff_lines` and `copy_differences`). Lines are
    compared without their path, so a SQLDelight migration the copy renumbers still matches.
    """

    def show(rev: str) -> dict[str, Counter]:
        text = git(
            "-c", "core.quotePath=false", "show", "--format=", "--no-renames", "--no-color", "--no-ext-diff", "-U1000000",
            rev, cwd=root,
        )
        return diff_lines(text)

    original_lines: dict[str, Counter] = defaultdict(Counter)
    for h in originals:
        for path, lines in show(h).items():
            original_lines[path].update(lines)
    # A copy that squashes several originals makes their net change: a line one of them adds and a later one removes
    # again isn't in it
    for lines in original_lines.values():
        cancel_unchanged(lines)
    copy_lines = show(copy)
    has: set[str] = set()  # files of the originals the copy is expected to change: the secondary has them
    paths = sorted(p for p in original_lines if not only_under([p], primary.partial_ignore_paths))
    for rev in (copy, f"{copy}^") if paths else ():
        out = git("--literal-pathspecs", "ls-tree", "-r", "-z", "--name-only", rev, "--", *paths, cwd=root, check=False)
        has.update(p for p in out.split("\0") if p)
    extra, missing = copy_differences(copy_lines, original_lines, has)
    if not extra and not missing:
        return ""
    parts = [f"{sum(extra.values())} changed lines only here"] if extra else []
    parts += [f"{sum(missing.values())} only in {primary.name}"] if missing else []
    names = ", ".join(f"`{h[:SHORT_LEN]}`" for h in originals)
    return f"{COPY_DIFF_MARK} {primary.name} {names}: {', '.join(parts)}"


# --------------------------------------------------------------------------- dependency versions
#
# A dependency-bot commit (Renovate) that only changes versions counts as picked when the target branch declares every
# dependency it updates the same way, whatever version the target has now: the fork's own bot keeps those up to date, in
# its own commits. Anything else in the commit leaves it `?` for the review.

WRAPPER_PROPERTIES = "gradle/wrapper/gradle-wrapper.properties"
# Files that change together with the wrapper version and carry nothing else to check.
WRAPPER_COMPANIONS = ("gradlew", "gradlew.bat", "gradle/wrapper/gradle-wrapper.jar")
WORKFLOW_PREFIX = ".github/workflows/"
WRAPPER_URL_RE = re.compile(r"^distributionUrl=.*gradle-([0-9][^-/]*)-(?:bin|all)\.zip", re.M)
USES_RE = re.compile(r"^\s*-?\s*uses:\s*([\w.-]+/[\w./-]+)@(\S+)(?:[ \t]*#[ \t]*(\S+))?", re.M)
PRE_RELEASE_RANK = {"dev": 0, "snapshot": 0, "alpha": 1, "a": 1, "beta": 2, "b": 2, "m": 2, "rc": 3, "cr": 3}
RELEASE_RANK = 4


def version_key(version: str) -> tuple[tuple[int, ...], tuple[int, int]] | None:
    """An orderable key for versions like ``1.2.0``, ``v4.2.2``, ``2026.06.01``, ``1.0.0-rc13``, ``1.2.0-alpha05``.

    None for anything else (a git hash, ``v3-rev20261106-2.9.2``): such versions only match when equal.
    """
    m = re.match(r"[vV]?(\d+(?:\.\d+)*)(.*)$", version.strip())
    if not m:
        return None
    nums = [int(x) for x in m.group(1).split(".")]
    while len(nums) > 1 and nums[-1] == 0:
        nums.pop()
    rest = m.group(2).lstrip(".-_+")
    if not rest:
        return tuple(nums), (RELEASE_RANK, 0)
    q = re.fullmatch(r"([a-zA-Z]+)[.-]?(\d*)", rest)
    if not q or q.group(1).lower() not in PRE_RELEASE_RANK:
        return None
    return tuple(nums), (PRE_RELEASE_RANK[q.group(1).lower()], int(q.group(2) or 0))


def version_at_least(have: str, need: str) -> bool:
    """`have` is `need` or newer."""
    if have.strip().lstrip("vV") == need.strip().lstrip("vV"):
        return True
    kh, kn = version_key(have), version_key(need)
    if kh is None or kn is None:
        return False
    width = max(len(kh[0]), len(kn[0]))

    def pad(nums: tuple[int, ...]) -> tuple[int, ...]:
        return nums + (0,) * (width - len(nums))

    return (pad(kh[0]), kh[1]) >= (pad(kn[0]), kn[1])


# How a version is declared. A target that has a version but declares it another way doesn't carry the commit as is.
FORM_INLINE = "inline"
FORM_REF = "version.ref"
FORM_RICH = "rich version"
FORM_SCRIPT = "build script"
FORM_TAG = "tag"
FORM_PIN = "pinned hash"
FORM_WRAPPER = "wrapper"
# ``"group:artifact:version"`` and ``id("plugin") version "x"`` in a Gradle build script.
SCRIPT_LIBRARY_RE = re.compile(r"[\"']([\w.-]+):([\w.-]+):(\d[\w.+-]*)[\"']")
SCRIPT_PLUGIN_RE = re.compile(r"\bid\s*\(?\s*\"([\w.-]+)\"\s*\)?\s*version\s*\"(\d[\w.+-]*)\"")

Decl = tuple[str, str]  # (version, form)


def parse_catalog(text: str) -> dict | None:
    if tomllib is None or not text.strip():
        return None
    try:
        return tomllib.loads(text)
    except tomllib.TOMLDecodeError:
        return None


def catalog_entries(text: str) -> dict[str, list[Decl]]:
    """``group:artifact`` (libraries) and ``plugin:<id>`` (plugins) -> every ``(version, form)`` a catalog declares.

    The form is ``inline`` (``"g:a:1.0"``, ``version = "1.0"``), ``version.ref`` or ``rich version`` (``strictly`` …).
    Libraries without a version of their own (managed by a BOM) are left out. Unparsable text gives nothing.
    """
    data = parse_catalog(text)
    if data is None:
        return {}
    versions = data.get("versions", {})

    def resolve(v: object) -> Decl | None:
        if isinstance(v, str):
            return v, FORM_INLINE
        if isinstance(v, dict):
            if "ref" in v:
                found = resolve(versions.get(v["ref"]))
                return (found[0], FORM_REF) if found else None
            for key in ("strictly", "require", "prefer"):
                if isinstance(v.get(key), str):
                    return v[key], f"{FORM_RICH} ({key})"  # each field resolves differently in Gradle
        return None

    out: dict[str, list[Decl]] = defaultdict(list)
    for spec in data.get("libraries", {}).values():
        if isinstance(spec, str):
            parts = spec.split(":")
            name, decl = (":".join(parts[:2]), (parts[2], FORM_INLINE)) if len(parts) >= 3 else (spec, None)
        elif isinstance(spec, dict):
            name = spec.get("module") or f"{spec.get('group', '')}:{spec.get('name', '')}"
            decl = resolve(spec.get("version"))
        else:
            continue
        if decl:
            out[name].append(decl)
    for spec in data.get("plugins", {}).values():
        if isinstance(spec, str) and ":" in spec:
            pid, version = spec.split(":", 1)
            decl = (version, FORM_INLINE)
        elif isinstance(spec, dict):
            pid, decl = spec.get("id", ""), resolve(spec.get("version"))
        else:
            continue
        if pid and decl:
            out[f"plugin:{pid}"].append(decl)
    return dict(out)


def catalog_versions(text: str) -> dict[str, str]:
    """``catalog_entries`` without the forms: the highest version of each dependency."""
    return {k: highest(decls)[0] for k, decls in catalog_entries(text).items()}


def catalog_shape(text: str) -> object:
    """What a catalog declares apart from versions: its aliases and what they name, its bundles and other tables.

    Two catalogs of the same shape differ only in versions and in how they declare them (inline or ``version.ref``).
    """
    data = parse_catalog(text)
    if data is None:
        return None

    def target(spec: object, key: str) -> str:
        if isinstance(spec, str):
            return ":".join(spec.split(":")[:2]) if key == "module" else spec.split(":")[0]
        if isinstance(spec, dict):
            if key == "module":
                return spec.get("module") or f"{spec.get('group', '')}:{spec.get('name', '')}"
            return spec.get("id", "")
        return repr(spec)

    return (
        {a: target(v, "module") for a, v in data.get("libraries", {}).items()},
        {a: target(v, "id") for a, v in data.get("plugins", {}).items()},
        data.get("bundles", {}),
        {k: v for k, v in data.items() if k not in ("versions", "libraries", "plugins", "bundles")},
    )


def highest(decls: list[Decl]) -> Decl:
    best = decls[0]
    for decl in decls[1:]:
        if version_at_least(decl[0], best[0]) and decl[0] != best[0]:
            best = decl
    return best


def wrapper_version(text: str) -> str | None:
    m = WRAPPER_URL_RE.search(text)
    return m.group(1) if m else None


def wrapper_shape(text: str) -> str:
    """The wrapper properties without the Gradle version and the checksum's value."""
    text = re.sub(r"gradle-[0-9][^-/]*-(bin|all)\.zip", r"gradle-*-\1.zip", text)
    return re.sub(r"^(distributionSha256Sum)=.*$", r"\1=*", text, flags=re.M)


def workflow_entries(text: str) -> dict[str, list[Decl]]:
    """``action:<owner/repo>`` -> every ``(version, form)`` a workflow pins: a ``tag`` (``@v4``) or a ``pinned hash``
    with its version in a comment (``@abc123 # v4.2.2``). Pins without a readable version are left out."""
    out: dict[str, list[Decl]] = defaultdict(list)
    for action, ref, comment in USES_RE.findall(text):
        if version_key(ref) is not None:
            decl = (ref, FORM_TAG)
        elif comment and version_key(comment) is not None:
            decl = (comment, FORM_PIN)
        else:
            continue
        out[f"action:{action}"].append(decl)
    return dict(out)


def workflow_versions(text: str) -> dict[str, str]:
    """``workflow_entries`` without the forms: the highest version of each action."""
    return {k: highest(decls)[0] for k, decls in workflow_entries(text).items()}


def workflow_shape(text: str) -> str:
    """The workflow without what its ``uses:`` lines pin: two workflows of the same shape differ only in pins."""
    return USES_RE.sub(lambda mo: mo.group(0)[: mo.start(2) - mo.start(0)] + "*", text)


def script_entries(text: str) -> dict[str, list[Decl]]:
    """Versions a Gradle build script sets itself (``"group:artifact:1.0"``, ``id("x") version "1.0"``)."""
    out: dict[str, list[Decl]] = defaultdict(list)
    for group, artifact, version in SCRIPT_LIBRARY_RE.findall(text):
        out[f"{group}:{artifact}"].append((version, FORM_SCRIPT))
    for pid, version in SCRIPT_PLUGIN_RE.findall(text):
        out[f"plugin:{pid}"].append((version, FORM_SCRIPT))
    return dict(out)


def is_catalog(path: str) -> bool:
    return path.endswith(".toml") and (path.startswith("gradle/") or "/gradle/" in path)


def is_workflow(path: str) -> bool:
    return path.startswith(WORKFLOW_PREFIX) and path.endswith((".yml", ".yaml"))


def is_build_script(path: str) -> bool:
    return path.endswith((".gradle.kts", ".gradle"))


def in_catalog(entries: dict[str, list[Decl]], path: str) -> dict[str, list[Decl]]:
    """`entries` of the catalog at `path`, each form naming that catalog file by its path
    (``version.ref in gradle/libs.versions.toml``): a dependency declared in another catalog file is declared another
    way, even one with the same file name in another folder."""
    return {k: [(v, f"{form} in {path}") for v, form in decls] for k, decls in entries.items()}


def catalog_refs(data: dict) -> set[str]:
    """The ``[versions]`` keys a catalog's libraries and plugins use (``version.ref``)."""
    refs: set[str] = set()
    for table in ("libraries", "plugins"):
        for spec in data.get(table, {}).values():
            version = spec.get("version") if isinstance(spec, dict) else None
            if isinstance(version, dict) and isinstance(version.get("ref"), str):
                refs.add(version["ref"])
    return refs


def unused_version_changes(old_text: str, new_text: str) -> list[str]:
    """``[versions]`` keys a catalog change adds, removes or changes that no library or plugin uses: versions read
    elsewhere, such as the NDK, SDK or Java versions build logic reads from ``mihon.versions.toml``."""
    old, new = parse_catalog(old_text) or {}, parse_catalog(new_text) or {}
    old_v, new_v = old.get("versions", {}), new.get("versions", {})
    used = catalog_refs(old) | catalog_refs(new)
    return sorted(k for k in old_v.keys() | new_v.keys() if old_v.get(k) != new_v.get(k) and k not in used)


def listing(items: list[str], limit: int = 3) -> str:
    return ", ".join(items[:limit]) + (f", +{len(items) - limit} more" if len(items) > limit else "")


def dependency_bumps(
    changes: list[tuple[str, str]], read: Callable[[str, str], str],
) -> tuple[dict[str, Decl], list[str]]:
    """``(bumps, other changes)``: the versions a commit sets, ``key -> (version, form)``, and what else it changes.

    `changes` are the commit's ``(status letter, path)``; ``read(side, path)`` gives a file before (``"old"``) or
    after (``"new"``) the commit, or "" when it isn't there. Only versions may change, in version catalogs, the wrapper
    properties (with the wrapper scripts and jar), or GitHub workflows. Each other change is named in the second list:
    another file, an alias, bundle or other catalog table, a ``[versions]`` key no library or plugin uses, the wrapper's
    other settings, a workflow step, a library's own version removed (left to a BOM), or no readable version at all. A
    dependency whose version stays but whose declaration changes (inline to ``version.ref``, a tag to a pinned hash) is
    a bump too, so the target must declare it the new way. A catalog form names its file (`in_catalog`).
    """
    paths = [p for _, p in changes]
    wrapper = WRAPPER_PROPERTIES in paths
    other = [
        p for p in paths
        if not (is_catalog(p) or is_workflow(p) or p == WRAPPER_PROPERTIES or (wrapper and p in WRAPPER_COMPANIONS))
    ]
    if other:
        return {}, [f"other files changed: {listing(other)}"]
    bumps: dict[str, Decl] = {}
    problems: list[str] = []

    def add(old: dict[str, list[Decl]], new: dict[str, list[Decl]]) -> None:
        bumps.update({k: highest(v) for k, v in new.items() if sorted(old.get(k, [])) != sorted(v)})

    for path in paths:
        if path in WRAPPER_COMPANIONS:
            continue
        old_text, new_text = read("old", path), read("new", path)
        if is_catalog(path):
            shape = catalog_shape(new_text)
            if shape is None or shape != catalog_shape(old_text):
                problems.append(f"aliases, bundles or tables changed in {path}")
                continue
            unused = unused_version_changes(old_text, new_text)
            if unused:
                problems.append(f"versions no library or plugin uses changed in {path}: {listing(unused)}")
            old_e, new_e = catalog_entries(old_text), catalog_entries(new_text)
            # A library that keeps its alias but loses its own version (now managed by a BOM) is declared another way.
            dropped = sorted(k for k in old_e if k not in new_e)
            if dropped:
                problems.append(f"versions removed in {path}: {listing(dropped)}")
            add(in_catalog(old_e, path), in_catalog(new_e, path))
        elif path == WRAPPER_PROPERTIES:
            if wrapper_shape(old_text) != wrapper_shape(new_text):
                problems.append(f"wrapper settings changed in {path}")
                continue
            old_v, new_v = wrapper_version(old_text), wrapper_version(new_text)
            if new_v and new_v != old_v:
                bumps["gradle"] = (new_v, FORM_WRAPPER)
        elif workflow_shape(old_text) != workflow_shape(new_text):
            problems.append(f"workflow steps changed in {path}")
        else:
            add(workflow_entries(old_text), workflow_entries(new_text))
    if not bumps and not problems:
        problems.append("no readable version changed")
    return bumps, problems


def declarations(have: dict[str, list[Decl]], key: str) -> list[Decl]:
    """How the target declares `key`. An AndroidX artifact and its ``-ktx`` twin (``core`` / ``core-ktx``) share
    versions, so either one stands for the other. Other groups' ``-ktx`` artifacts are libraries of their own."""
    if have.get(key) or not key.startswith("androidx."):
        return have.get(key, [])
    twin = key[: -len("-ktx")] if key.endswith("-ktx") else f"{key}-ktx"
    return have.get(twin, [])


def compare_bumps(bumps: dict[str, Decl], have: dict[str, list[Decl]]) -> tuple[list[str], list[str], list[str]]:
    """``(missing, declared differently, older)``: the keys of `bumps` that `have` (every declaration on the target
    branch) lacks, declares another way somewhere, or of the rest, has at an older version somewhere.

    A dependency declared the same way is present whatever its version: the third list only says which versions the
    target hasn't caught up with yet. A BOM the target doesn't declare is missing, even when the target pins its
    libraries directly: that is another way of declaring them.
    """
    missing, differ, older = [], [], []
    for key, (need, form) in bumps.items():
        decls = declarations(have, key)
        if not decls:
            missing.append(key)
        elif any(f != form for _, f in decls):
            differ.append(key)
        elif not all(version_at_least(v, need) for v, _ in decls):
            older.append(key)
    return missing, differ, older


# Characters a dependency name (``group:artifact``, a plugin id, ``owner/repo`` of an action) continues with.
NAME_CHARS = "[:alnum:]_.-"


def name_pattern(name: str) -> str:
    """A POSIX extended regex (``git log -G``) for `name` as a whole name: not a part of a longer one, so
    ``androidx.compose:compose-bom`` doesn't match ``androidx.compose:compose-bom-beta``, nor ``androidx.core:core``
    ``androidx.core:core-ktx``. A version may follow (``g:a:1.0``)."""
    escaped = re.sub(r"([.^$*+?()\[\]{}|\\])", r"\\\1", name)
    return f"(^|[^{NAME_CHARS}]){escaped}([^{NAME_CHARS}]|$)"


@dataclass
class Upstream:
    name: str
    remote: str
    branch: str
    github: str
    exclude_only_paths: list[str] = field(default_factory=list)  # repo-relative directories or files
    repo_wide_min_modules: int = 0  # keep a path-excluded commit touching this many modules (0 = never)
    partial_check_paths: list[str] = field(default_factory=list)  # files a pick must carry (empty = all)
    partial_ignore_paths: list[str] = field(default_factory=list)  # files a pick needn't carry (e.g. CHANGELOG.md)

    def __post_init__(self) -> None:
        for key in ("exclude_only_paths", "partial_check_paths", "partial_ignore_paths"):
            paths = getattr(self, key)
            if isinstance(paths, str):
                sys.exit(f"config: `{key}` of {self.name} must be a list of paths")
            setattr(self, key, [p.strip("/") for p in paths if p.strip("/")])
        if type(self.repo_wide_min_modules) is not int or self.repo_wide_min_modules < 0:
            sys.exit(f"config: `repo_wide_min_modules` of {self.name} must be a whole number (0 = off)")

    @property
    def ref(self) -> str:
        return f"{self.remote}/{self.branch}"


@dataclass
class Config:
    target_branch: str
    since: str
    output: str
    exclude_identity_regex: str
    main_upstream: Upstream
    additional_upstreams: list[Upstream]

    @property
    def upstreams(self) -> list[Upstream]:
        """The main upstream first, then the additional ones (config order)."""
        return [self.main_upstream, *self.additional_upstreams]

    @staticmethod
    def load(path: Path) -> Config:
        raw = json.loads(path.read_text(encoding="utf-8"))
        if "main_upstream" not in raw:
            sys.exit("config: `main_upstream` is required ({name, remote, branch, github})")
        main = Upstream(**raw["main_upstream"])
        additional = [Upstream(**u) for u in raw.get("additional_upstreams", [])]
        if not additional:
            sys.exit("config: `additional_upstreams` needs at least one upstream")
        names = [u.name for u in (main, *additional)]
        if len(set(names)) != len(names):
            sys.exit(f"config: upstream names must be unique: {names}")
        return Config(
            target_branch=raw.get("target_branch", "master"),
            since=raw.get("since", ""),
            output=raw.get("output", "cherrypick_log.md"),
            exclude_identity_regex=raw.get("exclude_identity_regex", ""),
            main_upstream=main,
            additional_upstreams=additional,
        )


# --------------------------------------------------------------------------- target index


class TargetIndex:
    """Everything known about the fork's target branch that can prove a commit was picked."""

    def __init__(self, root: Path, ref: str, githubs: list[str]) -> None:
        self.root = root
        # The branch's tip, read once: history, citations and declarations all come from the same commit, even when the
        # branch moves during the run.
        self.ref = git("rev-parse", "--verify", f"{ref}^{{commit}}", cwd=root).strip() or ref
        self.reachable = set(git("rev-list", self.ref, cwd=root).split())
        # cited upstream hash -> full hashes of the target commits citing it, newest first
        self.hash_full: dict[str, list[str]] = defaultdict(list)
        self.hash_prefix: dict[str, list[str]] = defaultdict(list)
        self.pr_lines: dict[tuple[str, int], list[tuple[str, str]]] = defaultdict(list)
        self.titles: dict[str, list[tuple[str, str, str]]] = defaultdict(list)  # -> (short, author, date)
        self.changes: dict[str, list[tuple[str, str]]] = {}  # commit -> (status letter, path), read on demand
        self.files: dict[str, set[str]] = defaultdict(set)  # rev -> its files under the roots read so far
        self.roots: dict[str, set[str]] = defaultdict(set)  # rev -> roots (modules, files outside one) read
        self.age: dict[str, int] = {}  # target commit -> position in `git log`, newest first
        self._versions: dict[str, list[Decl]] | None = None  # dependency_versions(), read on first use
        known = {g.lower() for g in githubs}

        for i, c in enumerate(parse_log(git("log", self.ref, f"--format={LOG_FORMAT}", cwd=root))):
            self.age[c.full] = i
            # Only a `cherry picked from commit` line cites a commit. A commit link in the message (a pick credited
            # to upstream, or one that only mentions it) doesn't prove the change was picked.
            cited = CHERRY_RE.findall(c.message)
            for h in dict.fromkeys(h.lower() for h in cited):
                (self.hash_full if len(h) == 40 else self.hash_prefix)[h].append(c.full)
            for line in c.message.splitlines():
                text = BULLET_RE.sub("", line).strip()
                if not text or text.startswith("#"):
                    continue
                for m in QUALIFIED_REF_RE.finditer(text):
                    gh, num = (m.group(1), m.group(2)) if m.group(1) else (m.group(3), m.group(4))
                    if gh.lower() not in known or CLOSING_BEFORE_RE.search(text[: m.start()]):
                        continue
                    self.pr_lines[(gh.lower(), int(num))].append((c.short, norm_title(text)))
                n = norm_title(text)
                if len(n.split()) >= MIN_TITLE_WORDS:
                    self.titles[n].append((c.short, c.author, c.date))

    def dependency_versions(self) -> dict[str, list[Decl]]:
        """Every version the target branch declares (``dependency_bumps`` keys), each ``(version, form)``: in version
        catalogs (the form names the catalog file), the wrapper properties, workflows, and Gradle build scripts
        (versions set outside the catalog)."""
        if self._versions is None:
            files = git("-c", "core.quotePath=false", "ls-tree", "-r", "--name-only", self.ref, cwd=self.root)
            have: dict[str, list[Decl]] = defaultdict(list)
            for path in files.splitlines():
                if is_catalog(path):

                    def reader(text: str, path: str = path) -> dict[str, list[Decl]]:
                        return in_catalog(catalog_entries(text), path)

                elif path == WRAPPER_PROPERTIES:

                    def reader(text: str) -> dict[str, list[Decl]]:
                        version = wrapper_version(text)
                        return {"gradle": [(version, FORM_WRAPPER)]} if version else {}

                elif is_workflow(path):
                    reader = workflow_entries  # type: ignore[assignment]
                elif is_build_script(path):
                    reader = script_entries  # type: ignore[assignment]
                else:
                    continue
                for key, decls in reader(git("show", f"{self.ref}:{path}", cwd=self.root, check=False)).items():
                    have[key] += decls
            self._versions = dict(have)
        return self._versions

    def picks_of(self, full: str) -> list[str]:
        """Target commits (full hashes) whose message cites `full` in a ``cherry picked from commit`` line, newest first.

        A ``github.com/…/commit/<hash>`` link doesn't count: it only mentions the commit."""
        hits = list(self.hash_full.get(full, []))
        for prefix, commits in self.hash_prefix.items():
            if full.startswith(prefix):
                hits += commits
        return sorted(dict.fromkeys(hits), key=lambda h: self.age.get(h, -1))

    def load_changes(self, hashes: set[str]) -> None:
        """Read the changed files of `hashes` (upstream or target commits) in one git call."""
        todo = sorted(hashes - self.changes.keys())
        if not todo:
            return
        text = git(
            "-c", "core.quotePath=false", "log", "--no-walk=unsorted", "--no-renames", "--format=%x1e%H",
            "--name-status", "--stdin", cwd=self.root, stdin="\n".join(todo) + "\n",
        )
        self.changes.update(parse_name_status(text))
        self.changes.update({h: [] for h in todo if h not in self.changes})

    def load_files(self, queries: set[str]) -> None:
        """Read the files under each ``<rev>:<root>`` query (a module, or a file outside one), in one git call per rev.

        `git ls-tree` reads only trees. `git cat-file` on ``<rev>:<path>`` would fetch every blob a blobless clone
        lacks, one at a time, so it only checks that each rev's tree exists.
        """
        roots_by_rev: dict[str, set[str]] = defaultdict(set)
        for q in queries:
            rev, path = q.split(":", 1)
            if path not in self.roots[rev]:
                roots_by_rev[rev].add(path)
        if not roots_by_rev:
            return
        revs = sorted(roots_by_rev)
        kinds = git(
            "cat-file", "--batch-check=%(objecttype)", cwd=self.root, stdin="".join(f"{r}^{{tree}}\n" for r in revs),
        ).splitlines()
        for rev, kind in zip(revs, kinds):
            roots = roots_by_rev[rev]
            if kind == "tree":  # otherwise `rev` is a root commit's parent, and nothing was there before it
                out = git(
                    "--literal-pathspecs", "ls-tree", "-r", "-z", "--name-only", rev, "--", *sorted(roots),
                    cwd=self.root,
                )
                self.files[rev].update(p for p in out.split("\0") if p)
            self.roots[rev] |= roots

    def pick_queries(self, up: Upstream, full: str, picks: list[str]) -> set[str]:
        """The ``<rev>:<root>`` queries `unpicked` needs for upstream commit `full` (changes must be loaded)."""
        base = self.base(picks)
        return {f"{base}:{module_of(p) or p}" for _, p in checked_paths(up, self.changes[full])}

    def base(self, picks: list[str]) -> str:
        """The target branch as the first of `picks` found it: that commit's parent."""
        return max(picks, key=lambda p: self.age.get(p, -1)) + "^"

    def unpicked(self, up: Upstream, full: str, picks: list[str]) -> tuple[list[str], int]:
        """`unpicked_files` of `up` commit `full`, given the target commits `picks` that cite it."""
        self.load_changes({full, *picks})
        self.load_files(self.pick_queries(up, full, picks))
        picked = {path for p in picks for _, path in self.changes[p]}
        return unpicked_files(checked_paths(up, self.changes[full]), picked, self.files[self.base(picks)])


# --------------------------------------------------------------------------- existing log


@dataclass
class Row:
    full: str
    github: str
    cells: list[str]  # raw (escaped) cell text, len == len(COLUMNS)

    @property
    def status(self) -> str:
        return self.cells[0]

    @property
    def notes(self) -> str:
        return self.cells[-1]


def split_cells(line: str) -> list[str]:
    parts = CELL_SPLIT_RE.split(line.strip())
    return [p.strip() for p in parts[1:-1]]


def parse_rows(path: Path) -> list[tuple[int, Row]]:
    """Return (line_index, Row) for every commit row in an existing log file."""
    if not path.exists():
        return []
    rows = []
    for i, line in enumerate(path.read_text(encoding="utf-8").splitlines()):
        if not line.startswith("|"):
            continue
        m = ROW_LINK_RE.search(line)
        if not m:
            continue
        cells = split_cells(line)
        if len(cells) != len(COLUMNS):
            print(f"warning: skipping malformed row on line {i + 1}", file=sys.stderr)
            continue
        rows.append((i, Row(full=m.group(2), github=m.group(1), cells=cells)))
    return rows


def esc(text: str) -> str:
    return text.replace("\n", " ").replace("|", "\\|").replace("<", "&lt;").strip()


def unesc(text: str) -> str:
    return text.replace("\\|", "|").replace("&lt;", "<")


def format_row(cells: list[str]) -> str:
    # An empty Status is written as one space, so it is as wide as "O" / "?" / "X" and the raw table stays aligned.
    return "| " + " | ".join([cells[0] or " ", *cells[1:]]) + " |"


# --------------------------------------------------------------------------- update


@dataclass
class Entry:
    commit: Commit
    upstream: Upstream
    kind: str  # "primary" | "copy" | "own"
    cluster: str  # cluster key: the primary commit's hash, or the own commit's hash
    details: list[str] = field(default_factory=list)
    status: str = ""
    pre_pick: bool = False  # own commit that copies an unlisted primary commit (older than `since`, or path-excluded)
    originals: list[str] = field(default_factory=list)  # secondary commit: full hashes of the primary commits it copies
    in_range: list[str] = field(default_factory=list)  # copy: the listed primary commits it copies, newest first
    detached: bool = False  # copy not O / X whose listed originals all are: placed like a secondary-only commit


class Builder:
    def __init__(self, root: Path, cfg: Config) -> None:
        self.root = root
        self.cfg = cfg
        self.exclude = re.compile(cfg.exclude_identity_regex, re.I) if cfg.exclude_identity_regex else None
        self.primary = cfg.upstreams[0]
        self.secondaries = cfg.upstreams[1:]
        self.repo_wide: dict[str, int] = {}  # commit -> modules, for path-excluded commits kept as repo-wide
        # Status of each row of the existing log (cmd_update sets it): which upstream commits are picked, open or X.
        self.row_status: dict[str, str] = {}
        self.listed: set[str] = set()  # commits this run lists (detect sets it): an adder among them has a row coming
        self._added_by: dict[tuple[str, str], str | None] = {}  # (upstream, dependency key) -> commit that added it

    def excluded(self, c: Commit) -> bool:
        """A commit authored only by identities matching ``exclude_identity_regex``: its author matches, and so does
        every ``Co-authored-by``. A co-author that doesn't match (a maintainer who changed a Renovate PR) keeps it."""
        if not self.exclude or not any(self.exclude.search(i or "") for i in (c.author, c.author_email)):
            return False
        return all(self.exclude.search(co) for co in c.co_authors())

    def bot_made(self, c: Commit) -> bool:
        """A dependency commit: its author or a co-author matches ``exclude_identity_regex`` (Renovate)."""
        if not self.exclude:
            return False
        return any(self.exclude.search(i or "") for i in (c.author, c.author_email, *c.co_authors()))

    def versions_present(self, c: Commit, target: TargetIndex) -> tuple[str, str] | None:
        """``(status, method)`` of dependency commit `c` by the versions it sets (README "Dependency commits").

        ``O`` when it only changes versions and the target branch declares every one of those dependencies the same
        way, at any version (the method counts those older here). ``?`` naming the reason otherwise: anything else the
        commit changes, a dependency missing here (with the commit that added it upstream and its row's status, `addition`),
        or one declared another way. None only without ``tomllib``.
        """
        if tomllib is None:
            return None
        target.load_changes({c.full})

        def read(side: str, path: str) -> str:
            rev = f"{c.full}^" if side == "old" else c.full
            return git("show", f"{rev}:{path}", cwd=self.root, check=False)

        bumps, problems = dependency_bumps(target.changes[c.full], read)
        if problems:
            return STATUS_MAYBE, f"versions: {'; '.join(problems)}"
        have = target.dependency_versions()
        missing, differ, older = compare_bumps(bumps, have)
        if missing or differ:
            parts = []
            if missing:
                # Grouped by the commit that added them: a migration adds several libraries at once.
                groups: dict[str, list[str]] = defaultdict(list)
                for k in missing:
                    groups[self.addition(c.repo, k, target)].append(k)
                parts.append("missing here: " + "; ".join(f"{listing(ks)} ({how})" for how, ks in groups.items()))
            if differ:
                ways = [
                    f"{k} ({bumps[k][1]} upstream, {' / '.join(dict.fromkeys(f for _, f in declarations(have, k)))} here)"
                    for k in differ
                ]
                parts.append(f"declared differently here: {listing(ways)}")
            return STATUS_MAYBE, f"versions: {'; '.join(parts)}"
        method = "versions: same declaration"
        if older:
            behind = [
                f"{k} ({next(v for v, _ in declarations(have, k) if not version_at_least(v, bumps[k][0]))} here, "
                f"{bumps[k][0]} upstream)"
                for k in older
            ]
            method += f", {len(older)} older here: {listing(behind)}"
        return STATUS_DONE, method

    def added_by(self, repo: str, key: str) -> str | None:
        """The `repo` commit (full hash) that first added dependency `key` (a ``dependency_bumps`` key) to its catalogs,
        build scripts or workflows: the oldest upstream commit with a changed line naming it (``git log -G``,
        `name_pattern`). None when it isn't found."""
        if (repo, key) not in self._added_by:
            up = next((u for u in self.cfg.upstreams if u.name == repo), None)
            kind, _, name = key.partition(":") if key.startswith(("plugin:", "action:")) else ("", "", key)
            paths = [WORKFLOW_PREFIX] if kind == "action" else ["gradle/", "*.gradle.kts", "*.gradle"]
            found = None
            if up and name:
                out = git("log", "--reverse", "--format=%H", f"-G{name_pattern(name)}", up.ref, "--", *paths, cwd=self.root, check=False)
                found = next(iter(out.split()), None)
            self._added_by[(repo, key)] = found
        return self._added_by[(repo, key)]

    def addition(self, repo: str, key: str, target: TargetIndex) -> str:
        """``added by <hash>, <its status>`` for a dependency the target lacks, so the review sees whether the commit
        that brings it is still to pick: ``not picked`` (empty row), ``?``, ``picked``, ``X``, ``new row`` (listed for
        the first time in this run, so it has no status yet), or ``no row``."""
        adder = self.added_by(repo, key)
        if not adder:
            return "added by: not found"
        if adder in target.reachable:
            state = "picked"
        else:
            row = self.row_status.get(adder)
            if row is None and adder in self.listed:
                state = "new row"
            else:
                state = {None: "no row", "": "not picked", STATUS_DONE: "picked", STATUS_SKIP: STATUS_SKIP}.get(row, row)
        return f"added by {adder[:SHORT_LEN]}, {state}"

    def log(self, up: Upstream, since: str | None) -> list[Commit]:
        args = ["log", up.ref, "--no-merges", "--topo-order", f"--format={LOG_FORMAT}"]
        if since:
            args.append(f"--since={since}")
        commits = parse_log(git(*args, cwd=self.root), repo=up.name)
        return [c for c in commits if not since or c.date >= since]

    def path_excluded(self, up: Upstream) -> set[str]:
        """Hashes of `up` commits since `since` whose changed files are all under its ``exclude_only_paths``.

        Such a commit that touches at least ``repo_wide_min_modules`` modules is not returned; it is kept, and
        recorded in ``self.repo_wide``.
        """
        if not up.exclude_only_paths:
            return set()
        text = git(
            "-c", "core.quotePath=false", "log", up.ref, "--no-merges", "--no-renames",
            f"--since={self.cfg.since}", "--format=%x1e%H", "--name-only", cwd=self.root,
        )
        excluded = set()
        for h, paths in parse_name_only(text).items():
            if not only_under(paths, up.exclude_only_paths):
                continue
            modules = len({module_of(p) for p in paths})
            if up.repo_wide_min_modules and modules >= up.repo_wide_min_modules:
                self.repo_wide[h] = modules
            else:
                excluded.add(h)
        return excluded

    # -- pairing secondary -> primary -------------------------------------------------

    def index_primary(self) -> None:
        self.prim_all = self.log(self.primary, None)
        self.prim_by_full = {c.full: c for c in self.prim_all}
        self.prim_pos = {c.full: i for i, c in enumerate(self.prim_all)}
        self.prim_by_pr: dict[int, list[Commit]] = defaultdict(list)
        self.prim_by_title: dict[str, list[Commit]] = defaultdict(list)
        own = self.primary.github.lower()
        for c in self.prim_all:
            for gh, num in c.prs:
                if gh is None or gh.lower() == own:
                    self.prim_by_pr[num].append(c)
            self.prim_by_title[c.norm].append(c)
        self.prim_excluded = {c.full for c in self.prim_all if self.excluded(c)}
        self.prim_path_excluded = self.path_excluded(self.primary)
        dropped = self.prim_excluded | self.prim_path_excluded
        self.prim_in_range = [c for c in self.prim_all if c.date >= self.cfg.since and c.full not in dropped]
        self.prim_in_range_set = {c.full for c in self.prim_in_range}

    def resolve_primary_hash(self, h: str) -> Commit | None:
        h = h.lower()
        if h in self.prim_by_full:
            return self.prim_by_full[h]
        if len(h) < 40:
            for full, c in self.prim_by_full.items():
                if full.startswith(h):
                    return c
        return None

    def pair(self, s: Commit) -> tuple[list[Commit], str]:
        found = [p for p in map(self.resolve_primary_hash, CHERRY_RE.findall(s.message)) if p]
        if found:
            return list({p.full: p for p in found}.values()), "marker"
        own = self.primary.github.lower()
        for gh, num in s.prs:
            if gh is not None and gh.lower() != own:
                continue
            hits = [p for p in self.prim_by_pr.get(num, []) if similar(p.norm, s.norm)]
            if hits:
                return hits, "pr+title"
        if len(s.norm.split()) >= MIN_TITLE_WORDS:
            same = self.prim_by_title.get(s.norm, [])
            if len(same) == 1 and same[0].author == s.author and days_between(s.date, same[0].date) <= PAIR_DATE_SLACK_DAYS:
                return same, "title+author"
        return [], ""

    # -- build ordered entries ----------------------------------------------------------

    def build(self) -> list[Entry]:
        self.index_primary()
        self.primary_entries = {c.full: Entry(c, self.primary, "primary", c.full) for c in self.prim_in_range}
        # Secondary entries per secondary upstream, oldest -> newest, as (secondary index, log position, entry).
        self.placements: list[list[tuple[int, int, Entry]]] = []
        self.members: dict[str, list[Entry]] = defaultdict(list)
        for e in self.primary_entries.values():
            self.members[e.cluster].append(e)

        for sec_no, up in enumerate(self.secondaries):
            path_excluded = self.path_excluded(up)
            commits = [c for c in self.log(up, self.cfg.since) if not self.excluded(c) and c.full not in path_excluded]
            placed: list[tuple[int, int, Entry]] = []
            self.placements.append(placed)
            for pos in range(len(commits) - 1, -1, -1):  # oldest -> newest
                s = commits[pos]
                mapped, how = self.pair(s)
                # A copy of an excluded (e.g. Renovate-only) commit is dropped with it, unless the copy is a bot commit a
                # person co-authored (it passed `excluded`): that one is listed on its own, below.
                bot_copy = any(p.full in self.prim_excluded for p in mapped)
                if bot_copy and not self.bot_made(s):
                    continue
                in_range = sorted(
                    (p for p in mapped if p.full in self.prim_in_range_set), key=lambda p: self.prim_pos[p.full]
                )
                if in_range:
                    target = in_range[0].full  # newest of the picked primary commits
                    entry = Entry(s, up, "copy", target, originals=[p.full for p in mapped])
                    entry.in_range = [p.full for p in in_range]
                    picked = ", ".join(f"`{p.short}`" for p in in_range)
                    entry.details.append(f"pick of {self.primary.name} {picked} [{how}]")
                    for p in in_range:
                        self.members[p.full].append(entry)
                    placed.append((sec_no, pos, entry))
                    continue
                entry = Entry(s, up, "own", s.full)
                if mapped:
                    picked = ", ".join(f"`{p.short}`" for p in mapped)
                    if bot_copy:
                        why = f"not listed: authored only by `{self.cfg.exclude_identity_regex}`"
                    elif any(p.full in self.prim_path_excluded for p in mapped):
                        why = f"not listed: only changes under {', '.join(self.primary.exclude_only_paths)}"
                    else:
                        why = f"before {self.cfg.since}"
                    entry.details.append(f"pick of {self.primary.name} {picked} ({why}) [{how}]")
                    # Its own PR refs are the primary's, unless it was paired by its title alone (its own bot's PR).
                    entry.pre_pick = not (bot_copy and how == "title+author")
                    entry.originals = [p.full for p in mapped]
                self.members[entry.cluster].append(entry)
                placed.append((sec_no, pos, entry))

        ordered = self.arrange(set())
        for e in ordered:
            if e.commit.full in self.repo_wide:
                paths = ", ".join(e.upstream.exclude_only_paths)
                e.details.insert(0, f"{REPO_WIDE_MARK} {self.repo_wide[e.commit.full]} modules, only under {paths}")
        return ordered

    def arrange(self, settled: Collection[str]) -> list[Entry]:
        """The `build` entries in list order, given the commits already settled (rows with status O or X).

        A copy goes directly above the newest of its listed originals that is not settled, or above the newest of them
        when the copy is settled too. A copy that is not settled while its listed originals all are is `detached`: like
        a secondary-only commit, it goes directly below the group of the nearest newer copy that still has an open
        original, and anchors nothing. A copy settled together with all its originals ends that chain: the older
        secondary commits after it go by their date among the primary commits, above the newest one (and its copies)
        that isn't newer than them, until an older copy with an open original. Otherwise a settled group, such as an
        old primary commit the secondary picked late, would drag the secondary-only commits made after it among the
        settled rows of its date.
        """
        attached: dict[str, list[tuple[int, int, Entry]]] = defaultdict(list)
        below: dict[str, list[tuple[int, int, Entry]]] = defaultdict(list)
        top: list[tuple[int, int, Entry]] = []
        for placed in self.placements:
            anchor: str | None = None
            for item in reversed(placed):  # newest -> oldest
                e = item[2]
                open_originals = [h for h in e.in_range if h not in settled]
                e.detached = bool(e.in_range) and not open_originals and e.commit.full not in settled
                if e.in_range and not e.detached:
                    attached[(open_originals or e.in_range)[0]].append(item)
                    # only a copy with an open original anchors the secondary commits after it; a settled group
                    # sends them by date
                    anchor = open_originals[0] if open_originals else None
                else:
                    (below[anchor] if anchor else top).append(item)

        def entries(items: list[tuple[int, int, Entry]]) -> list[Entry]:
            return [e for _, _, e in sorted(items, key=lambda t: (t[0], t[1]))]

        # Secondary commits with no newer anchoring copy are dated like primary commits: each goes above the newest
        # primary commit (with its copies) that is not newer than it, keeping their own branch order.
        undated = entries(top)
        ordered: list[Entry] = []
        for p in self.prim_in_range:
            while undated and undated[0].commit.date >= p.date:
                ordered.append(undated.pop(0))
            ordered += entries(attached.get(p.full, []))
            ordered.append(self.primary_entries[p.full])
            ordered += entries(below.get(p.full, []))
        return ordered + undated

    # -- detection in the target branch ----------------------------------------------

    def detect(self, entries: list[Entry], done: Collection[str] = ()) -> None:
        """Set each entry's status and evidence. Commits in `done` (rows already marked O) skip the partial-pick check."""
        target = TargetIndex(self.root, self.cfg.target_branch, [u.github for u in self.cfg.upstreams])
        self.listed = {e.commit.full for e in entries}
        cluster_title: dict[str, str] = {}
        for e in entries:
            if e.kind in ("primary", "own"):
                cluster_title[e.cluster] = e.commit.norm
        title_count = Counter(cluster_title.values())
        results: dict[str, tuple[str, list[str]]] = {}
        # Read the files of every cited commit and its picks, and which of them the target had, up front.
        cites = {e.commit.full: target.picks_of(e.commit.full) for e in entries}
        cites = {h: picks for h, picks in cites.items() if picks}
        checked = {h: picks for h, picks in cites.items() if h not in done}
        target.load_changes({*checked, *(p for picks in checked.values() for p in picks)})
        queries: set[str] = set()
        for e in entries:
            if e.commit.full in checked:
                queries |= target.pick_queries(e.upstream, e.commit.full, checked[e.commit.full])
        target.load_files(queries)

        branch = self.cfg.target_branch
        # Commits the target branch has themselves (in its history, or fully picked by commits citing them), not only
        # through another member of their cluster. A secondary copy's O needs `copy_check` unless it is one of them.
        self.direct: set[str] = set()
        for key, members in self.members.items():
            found: list[tuple[str, str, str]] = []  # (status, target commit, method)
            partial: set[str] = set()  # target commits citing a member that left some of its files out
            head = next((m for m in members if m.kind in ("primary", "own")), members[0])
            for m in members:
                c = m.commit
                if c.full in target.reachable:
                    found.append((STATUS_DONE, c.short, f"in history as {m.upstream.name}"))
                    self.direct.add(c.full)
                picks = cites.get(c.full)
                if picks:
                    missing, applicable = target.unpicked(m.upstream, c.full, picks) if c.full in checked else ([], 0)
                    method = f"hash of {m.upstream.name}"
                    if missing:
                        partial.update(p[:SHORT_LEN] for p in picks)
                        method += f" (partial: {len(missing)} of {applicable} files not picked)"
                    else:
                        self.direct.add(c.full)
                    found.append((STATUS_MAYBE if missing else STATUS_DONE, picks[0][:SHORT_LEN], method))

            pr_keys = []
            for gh, num in head.commit.prs:
                if gh is None:
                    is_pick = head.kind == "primary" or head.pre_pick
                    gh = self.primary.github if is_pick else head.upstream.github
                pr_keys.append((gh.lower(), num))
            for gh, num in pr_keys:
                for short, line in target.pr_lines.get((gh, num), []):
                    if similar(line, head.commit.norm):
                        found.append((STATUS_DONE, short, f"pr+title {gh}#{num}"))
                    else:
                        found.append((STATUS_MAYBE, short, f"pr only {gh}#{num}"))

            title = cluster_title.get(key, head.commit.norm)
            # A dependency commit's title ("Update dependency x to v2") is the same for every update of x, in upstream
            # and in the fork, by the same bot: a title match only nominates it (`?`), and its versions decide below.
            bot = next((m for m in sorted(members, key=lambda m: m is not head) if self.bot_made(m.commit)), None)
            if title_count[title] <= 1 and len(title.split()) >= MIN_TITLE_WORDS:
                authors = {m.commit.author for m in members}
                newest = max(m.commit.date for m in members)
                for short, author, date in target.titles.get(title, []):
                    if days_between(date, newest) > TITLE_MAX_EARLIER_DAYS:
                        continue
                    if author in authors and not bot:
                        found.append((STATUS_DONE, short, "title+author"))
                    else:
                        found.append((STATUS_MAYBE, short, "title"))

            # A partial pick proves nothing, even when its title or PR ref matches too.
            found = [(STATUS_MAYBE if s in partial else st, s, how) for st, s, how in found]

            # A dependency commit is picked when the target already declares every dependency it updates the same way.
            # A partial pick stays '?': the version check doesn't make up for the files its citing commits left out.
            # A row already O runs the check too, so its Details keep the proof; only an O verdict is shown there.
            if bot and not partial and not any(st == STATUS_DONE for st, _, _ in found):
                verdict = self.versions_present(bot.commit, target)
                settled = any(m.commit.full in done for m in members)
                if verdict and (verdict[0] == STATUS_DONE or not settled):
                    found.append((verdict[0], "", verdict[1]))
            if not found:
                results[key] = ("", [])
                continue
            status = STATUS_DONE if any(f[0] == STATUS_DONE for f in found) else STATUS_MAYBE
            by_target: dict[str, list[str]] = defaultdict(list)
            for st, short, method in found:
                if st == status and method not in by_target[short]:
                    by_target[short].append(method)
            texts = [
                f"{branch} `{short}` [{', '.join(methods)}]" if short else f"{branch} [{', '.join(methods)}]"
                for short, methods in by_target.items()
            ]
            results[key] = (status, texts[:3] + ([f"+{len(texts) - 3} more"] if len(texts) > 3 else []))

        for e in entries:
            e.status, evidence = results.get(e.cluster, ("", []))
            e.details += evidence


def flag_revert_chains(rendered: list[tuple[Entry, list[str]]]) -> int:
    """Flag commits that cancel each other out (``This reverts commit …``) as '?' for review.

    Works on clusters (a primary commit plus its secondary copies). Revert links form chains
    (C <- revert C <- revert of the revert ...). A chain is only touched if it is linear, every
    row in it is still empty / '?' (the fork has none of them) and none has an AI verdict or a partial-pick note. An even-length chain cancels out
    completely; in an odd-length chain the oldest commit carries the net change and is not flagged.
    Flagged rows get '?' and a ``Cancels out (script):`` note; a human (or the AI review) decides.
    Rows this function flagged on an earlier run are released first by ``release_script_flag``, so
    chains are always recomputed (e.g. when a later revert extends one). Returns the number of
    rows changed.
    """
    by_hash: dict[str, str] = {}
    cluster_rows: dict[str, list[list[str]]] = defaultdict(list)
    cluster_head: dict[str, Commit] = {}
    for e, cells in rendered:
        by_hash[e.commit.full] = e.cluster
        cluster_rows[e.cluster].append(cells)
        if e.kind != "copy":
            cluster_head[e.cluster] = e.commit

    def resolve(h: str) -> str | None:
        h = h.lower()
        if h in by_hash:
            return by_hash[h]
        hits = {k for full, k in by_hash.items() if full.startswith(h)}
        return hits.pop() if len(hits) == 1 else None

    reverts: dict[str, set[str]] = defaultdict(set)  # cluster -> clusters it reverts
    for e, _ in rendered:
        for h in REVERT_RE.findall(e.commit.message):
            target = resolve(h)
            if target and target != e.cluster:
                reverts[e.cluster].add(target)
    reverted_by: dict[str, set[str]] = defaultdict(set)
    for r, targets in reverts.items():
        for t in targets:
            reverted_by[t].add(r)

    changed = 0
    done: set[str] = set()
    for root in list(cluster_head):
        if root in done or root in reverts or root not in reverted_by:
            continue  # start from an original commit that is reverted but reverts nothing
        chain = [root]
        while True:
            nxt = reverted_by.get(chain[-1], set())
            if not nxt:
                break
            if len(nxt) > 1 or len(reverts.get(next(iter(nxt)), set())) > 1 or next(iter(nxt)) in chain:
                chain = []  # branching or cyclic history: leave it to a human
                break
            chain.append(next(iter(nxt)))
        done.update(chain)
        if len(chain) < 2 or any(c not in cluster_head for c in chain):
            continue
        if any(cells[0] not in RECHECKED_STATUSES for c in chain for cells in cluster_rows[c]):
            continue
        if any(AI_NOTE_MARK in unesc(cells[-1]) for c in chain for cells in cluster_rows[c]):
            continue  # an AI-reviewed row: its verdict wins, a human decides
        if any(cells[0] == STATUS_MAYBE and PARTIAL_NOTE_RE.search(unesc(cells[-1])) for c in chain for cells in cluster_rows[c]):
            continue  # a partly picked commit: the fork has part of the chain, a human decides
        flagged = chain if len(chain) % 2 == 0 else chain[1:]
        for older, newer in zip(flagged[::2], flagged[1::2]):
            for key, text in ((older, f"reverted by `{cluster_head[newer].short}`"), (newer, f"reverts `{cluster_head[older].short}`")):
                for cells in cluster_rows[key]:
                    note = esc(f"{REVERT_NOTE_MARK} {text} [was: {cells[0] or 'empty'}]")
                    cells[0] = STATUS_MAYBE
                    cells[-1] = note if not cells[-1] else f"{cells[-1]}; {note}"
                    changed += 1
    return changed


def release_script_flag(status: str, notes: str) -> tuple[str, str]:
    """Undo a previous run's revert-chain flag so the chain can be recomputed.

    A row is script-owned when its Notes contain a ``Cancels out (script):`` part (or the older
    ``Omitted (script):``), its status is the one the script set ('?', or X for the older note) and it
    has no AI verdict. The script's part is removed and the status recorded in it (``[was: …]``) is
    restored: only '?' or empty, and '?' wins if several parts disagree; anything else, or a note
    without the record, gives empty.

    - No script part, or an AI verdict (``AI checked``): returned unchanged.
    - Status changed by hand (e.g. O or a manual X on a new-style flag): the stale script part is
      removed and the status kept.

    Only the script's text is removed: from its mark to the end of its ``;``-separated part, plus one
    separator. Any user text before the mark in the same part, and the rest of the note, is kept byte
    for byte (``;`` inside an ``&lt;`` entity is not a separator).
    """
    if not any(mark in notes for mark in SCRIPT_NOTE_MARKS) or AI_NOTE_MARK in unesc(notes):
        return status, notes
    pieces = NOTE_SPLIT_RE.split(notes)  # [part, sep, part, sep, part]
    parts, seps = pieces[0::2], pieces[1::2]
    previous, legacy, out = "", False, ""
    for i, part in enumerate(parts):
        idx = min((part.find(mark) for mark in SCRIPT_NOTE_MARKS if mark in part), default=-1)
        if idx >= 0:
            legacy = legacy or REVERT_NOTE_MARK not in part
            m = OMIT_WAS_RE.search(part[idx:])
            if m and m.group(1) == STATUS_MAYBE:
                previous = STATUS_MAYBE
            part = part[:idx].rstrip(" ,-")
            if part.endswith(";") and not part.endswith("&lt;"):
                part = part[:-1].rstrip(" ,-")
            if not part:
                continue
        if out:
            out += seps[i - 1]
        out += part
    owned = status == (STATUS_SKIP if legacy else STATUS_MAYBE)
    return (previous if owned else status), out.strip()


def carry_over(old_status: str, old_notes: str, computed: str) -> tuple[str, str]:
    """Status and Notes of a regenerated row, from its previous row and this run's detection.

    Script revert-chain flags are released first. A manual status (O, X, …) is kept. An empty / '?' row is
    re-checked (``computed``), except that an AI verdict (Notes with ``AI checked``) is kept unless strong O evidence
    appears, and a partial pick (a '?' whose Notes have ``Partial <date>:`` or ``Folded <date>:``) is always kept.
    """
    status, notes = release_script_flag(old_status, old_notes)
    if status not in RECHECKED_STATUSES:
        return status, notes
    if AI_NOTE_MARK in unesc(notes) and computed != STATUS_DONE:
        return status, notes
    if status == STATUS_MAYBE and PARTIAL_NOTE_RE.search(unesc(notes)):
        return status, notes
    return computed, notes


def recheck_kept_row(old_cells: list[str], status: str, details: list[str]) -> list[str]:
    """The cells of a row dated before ``since``, kept as it is apart from this run's detection (`status`, `details`).

    Only strong evidence changes it: an empty or '?' row turns O (its '?' may come from the pass that added it), and an
    empty row whose commit is a partial pick turns '?'. A '?' with a ``Partial`` / ``Folded`` note always stays.
    """
    cells = list(old_cells)
    cells[0], cells[-1] = release_script_flag(cells[0], cells[-1])
    partial = cells[0] == STATUS_MAYBE and PARTIAL_NOTE_RE.search(unesc(cells[-1]))
    if cells[0] in RECHECKED_STATUSES and status == STATUS_DONE and not partial:
        cells[0] = STATUS_DONE
        evidence = [d for d in details if d not in unesc(cells[6])]
        cells[6] = esc("; ".join([unesc(cells[6]), *evidence]).strip("; "))
    # A partial pick (commits here cite it but leave out some of its files) is '?', not empty, as in the other rows.
    elif cells[0] == "" and status == STATUS_MAYBE and any("partial:" in d for d in details):
        cells[0] = STATUS_MAYBE
        evidence = [d for d in details if d not in unesc(cells[6])]
        cells[6] = esc("; ".join([unesc(cells[6]), *evidence]).strip("; "))
    return cells


def cmd_update(root: Path, cfg: Config, args: argparse.Namespace) -> None:
    if not args.no_fetch:
        for up in cfg.upstreams:
            print(f"fetching {up.ref} ...", file=sys.stderr)
            git("fetch", "--quiet", up.remote, up.branch, cwd=root)

    builder = Builder(root, cfg)
    entries = builder.build()

    out = root / cfg.output
    old_rows = {r.full: r for _, r in parse_rows(out)}
    gh_to_up = {u.github.lower(): u for u in cfg.upstreams}
    new_hashes = {e.commit.full for e in entries}

    # Rows dated before `since` (e.g. added by a one-off pass over older history) are kept as they are,
    # at the end of the list. They are re-checked against the target branch like the generated rows.
    pre_rows: dict[str, tuple[Row, Upstream]] = {}
    gone_rows: list[Row] = []
    for full, row in old_rows.items():
        if full in new_hashes:
            continue
        up = gh_to_up.get(row.github.lower())
        if not (up and git_ok("merge-base", "--is-ancestor", full, up.ref, cwd=root)):
            gone_rows.append(row)
        elif row.cells[3] < cfg.since:
            pre_rows[full] = (row, up)
        # else: still upstream but filtered out now (config change) -> drop
    pre_entries: list[Entry] = []
    if pre_rows:
        log = git("log", "--no-walk=unsorted", f"--format={LOG_FORMAT}", *pre_rows, cwd=root)
        for c in parse_log(log):
            up = pre_rows[c.full][1]
            c.repo = up.name
            entry = Entry(c, up, "primary" if up is builder.primary else "own", c.full)
            builder.members[entry.cluster].append(entry)
            pre_entries.append(entry)
    builder.row_status = {full: row.status for full, row in old_rows.items()}
    builder.detect(entries + pre_entries, done={full for full, row in old_rows.items() if row.status == STATUS_DONE})

    rendered: list[tuple[Entry, list[str]]] = []  # (entry, cells) in list order
    added = differing = 0
    for e in entries:
        c = e.commit
        old = old_rows.get(c.full)
        status, notes = e.status, ""
        if old is None:
            added += 1
        else:
            status, notes = carry_over(old.status, old.notes, e.status)
        # A secondary commit about to be marked O only because the primary commit it copies is here: check that it
        # makes the same change. Rows already O are kept, unless --recheck-copies asks to check those without Notes.
        if status == STATUS_DONE and e.originals and c.full not in builder.direct:
            kept = old is not None and old.status == STATUS_DONE
            if not kept or (args.recheck_copies and not old.notes):
                diff = copy_check(root, c.full, e.originals, builder.primary)
                if diff:
                    status = STATUS_MAYBE
                    e.details.append(diff)
                    differing += 1
        rendered.append(
            (
                e,
                [
                    status,
                    f"[{c.short}](https://github.com/{e.upstream.github}/commit/{c.full})",
                    f"↳ {e.upstream.name}" if e.kind == "copy" else e.upstream.name,
                    c.date,
                    esc(c.subject),
                    esc(c.author),
                    esc("; ".join(e.details)),
                    notes,
                ],
            ),
        )

    for e in pre_entries:
        rendered.append((e, recheck_kept_row(pre_rows[e.commit.full][0].cells, e.status, e.details)))

    # A copy that is not O / X of primary commits that are leaves its original and is placed like a secondary-only
    # commit. Revert-chain flags only touch empty / '?' rows, so they can't change which commits are settled.
    settled = {e.commit.full for e, cells in rendered if cells[0] in (STATUS_DONE, STATUS_SKIP)}
    cells_of = {id(e): cells for e, cells in rendered}
    arranged = builder.arrange(settled)
    rendered = [(e, cells_of[id(e)]) for e in arranged] + rendered[len(entries):]

    flag_revert_chains(rendered)
    changed = sum(
        1 for e, cells in rendered if e.commit.full in old_rows and old_rows[e.commit.full].status != cells[0]
    )

    lines: list[str] = []
    counts: dict[str, Counter] = defaultdict(Counter)
    for e, cells in rendered:
        counts[e.upstream.name][cells[0] or "empty"] += 1
        lines.append(format_row(cells))

    gone: list[str] = []
    for row in gone_rows:
        cells = list(row.cells)
        if "gone from upstream" not in cells[6]:
            cells[6] = (cells[6] + "; " if cells[6] else "") + "gone from upstream"
        gone.append(format_row(cells))

    heads = ", ".join(
        f"{u.name} `{u.ref}` @ `{git('rev-parse', '--short=10', u.ref, cwd=root).strip()}`" for u in cfg.upstreams
    )
    summary = ["| Upstream | O | ? | X | empty | other | total |", "|---|--:|--:|--:|--:|--:|--:|"]
    for up in cfg.upstreams:
        cnt = counts[up.name]
        other = sum(v for k, v in cnt.items() if k not in (STATUS_DONE, STATUS_MAYBE, STATUS_SKIP, "empty"))
        summary.append(
            f"| {up.name} | {cnt[STATUS_DONE]} | {cnt[STATUS_MAYBE]} | {cnt[STATUS_SKIP]} | {cnt['empty']} | {other} | {sum(cnt.values())} |",
        )

    repo_wide = any(u.exclude_only_paths and u.repo_wide_min_modules for u in cfg.upstreams)
    exclusions = [f"commits authored only by `{cfg.exclude_identity_regex}`"] if cfg.exclude_identity_regex else []
    exclusions += [
        f"{u.name} commits that only change {', '.join(f'`{d}`' for d in u.exclude_only_paths)}"
        + (f" and touch fewer than {u.repo_wide_min_modules} modules" if u.repo_wide_min_modules else "")
        for u in cfg.upstreams
        if u.exclude_only_paths
    ]
    header = [
        "# Upstream cherry-pick log",
        "",
        f"<!-- Generated by .claude/skills/cherrypick-log/update_cherrypick_log.py - see {README_REL}. -->",
        "<!-- Only edit the Status and Notes columns; everything else is regenerated on every run. -->",
        "",
        f"Commits from main upstream **{cfg.main_upstream.name}** and additional "
        f"{', '.join(f'**{u.name}**' for u in cfg.additional_upstreams)} since **{cfg.since}**"
        + (f" ({'; '.join(exclusions)} excluded)" if exclusions else "")
        + f", checked against `{cfg.target_branch}`.",
        f"Last updated **{dt.date.today().isoformat()}** from {heads}.",
        f"How to update / review: [{README_REL}]({README_REL}).",
        "",
        f"**Status:** `{STATUS_DONE}` cherry-picked · `{STATUS_MAYBE}` maybe, needs review (includes commits that "
        f"cancel each other out, flagged by the script) · empty = not found · `{STATUS_SKIP}` won't pick (set by hand, "
        + (f"version-bump-only commits, or a `{REPO_WIDE_MARK}` row the review found not to apply" if repo_wide else "or version-bump-only commits")
        + f"). **Upstream** `↳ name` = copy of a {builder.primary.name} commit (named in Details), shown right above "
        f"it, unless the {builder.primary.name} commit is `{STATUS_DONE}` / `{STATUS_SKIP}` and the copy isn't: then it "
        "is placed like an own commit. **Details** = how pairing / status was found (regenerated); "
        "**Notes** = yours, kept.",
        "",
        *summary,
        "",
        "## Commits",
        "",
        format_row(COLUMNS),
        "|:-:|---|---|---|---|---|---|---|",
        *lines,
    ]
    if gone:
        header += ["", "## Gone from upstream", "", format_row(COLUMNS), "|:-:|---|---|---|---|---|---|---|", *gone]

    text = "\n".join(header) + "\n"
    if args.dry_run:
        print(text if args.verbose else "\n".join(summary))
    else:
        out.write_text(text, encoding="utf-8")
    print(
        f"{'(dry run) ' if args.dry_run else ''}{out}: {len(entries)} commits, "
        f"{added} new, {changed} status changes, {len(gone)} gone, "
        f"{differing} copies left '?' (they differ from the {builder.primary.name} commit they copy)",
        file=sys.stderr,
    )


# --------------------------------------------------------------------------- uncertain / mark


def cmd_uncertain(root: Path, cfg: Config, args: argparse.Namespace) -> None:
    wanted = {STATUS_MAYBE} | ({""} if args.include_empty else set())
    title_re = re.compile(args.grep, re.I) if args.grep else None
    details_re = re.compile(args.details, re.I) if args.details else None
    shown = 0
    for _, row in parse_rows(root / cfg.output):
        if row.status not in wanted:
            continue
        notes = unesc(row.notes)
        if AI_NOTE_MARK in notes and not args.include_reviewed:
            continue
        repo = row.cells[2].replace("↳", "").strip()
        if args.repo and repo != args.repo:
            continue
        if title_re and not title_re.search(unesc(row.cells[4])):
            continue
        if details_re and not details_re.search(unesc(row.cells[6])):
            continue
        item = {
            "status": row.status,
            "hash": row.full,
            "upstream": repo,
            "copy": row.cells[2].startswith("↳"),
            "date": row.cells[3],
            "title": unesc(row.cells[4]),
            "author": unesc(row.cells[5]),
            "details": unesc(row.cells[6]),
            "notes": notes,
        }
        if args.json:
            print(json.dumps(item, ensure_ascii=False))
        else:
            print(f"[{item['status'] or ' '}] {row.full[:SHORT_LEN]} {repo:<12} {item['date']} {item['title']}")
            if item["details"]:
                print(f"      details: {item['details']}")
            if notes:
                print(f"      notes:   {notes}")
        shown += 1
        if args.limit and shown >= args.limit:
            break
    print(f"{shown} row(s)", file=sys.stderr)


def mark_copy_check(root: Path, cfg: Config, row: Row) -> str:
    """`copy_check` for a secondary row about to be marked O, from the originals its Details name.

    Empty for a primary row, a row naming no original, or a commit this repo has itself: reachable from ``HEAD`` or the
    target branch, cited by a commit on either (``cherry picked from commit …``), or being cherry-picked right now
    (``CHERRY_PICK_HEAD``), as when the cherry-pick skill picks the secondary copy itself.
    """
    upstream = unesc(row.cells[2]).replace("↳", "").strip()
    m = PICK_OF_RE.search(unesc(row.cells[6]))
    if upstream == cfg.main_upstream.name or not m or m.group(1) != cfg.main_upstream.name:
        return ""
    refs = ["HEAD", cfg.target_branch]
    if any(git_ok("merge-base", "--is-ancestor", row.full, ref, cwd=root) for ref in refs):
        return ""
    cite = f"--grep=cherry.picked from commit {row.full[:SHORT_LEN]}"
    if git("log", *refs, "--format=%H", "-i", cite, "-1", cwd=root, check=False).strip():
        return ""
    if git("rev-parse", "-q", "--verify", "CHERRY_PICK_HEAD", cwd=root, check=False).strip() == row.full:
        return ""
    originals = [
        git("rev-parse", "-q", "--verify", f"{short}^{{commit}}", cwd=root, check=False).strip()
        for short in re.findall(r"`([0-9a-f]{7,40})`", m.group(2))
    ]
    if not originals or not all(originals):
        return ""  # an original isn't fetched: nothing to compare
    return copy_check(root, row.full, originals, cfg.main_upstream)


def cmd_mark(root: Path, cfg: Config, args: argparse.Namespace) -> None:
    out = root / cfg.output
    rows = [(i, r) for i, r in parse_rows(out) if r.full.startswith(args.hash.lower())]
    if not rows:
        sys.exit(f"no row matches {args.hash}")
    if len(rows) > 1:
        sys.exit(f"{args.hash} is ambiguous ({len(rows)} rows), use a longer prefix")
    line_no, row = rows[0]
    if row.status not in RECHECKED_STATUSES and not args.force:
        sys.exit(f"row {row.full[:SHORT_LEN]} has status '{row.status}'; pass --force to change it")
    cells = list(row.cells)
    if args.status is not None:
        cells[0] = "" if args.status == "none" else args.status
    if args.status == STATUS_DONE and not args.no_verify:  # a note alone never changes the status
        diff = mark_copy_check(root, cfg, row)
        if diff:
            cells[0] = STATUS_MAYBE
            if diff not in unesc(cells[6]):
                cells[6] = esc("; ".join(filter(None, [unesc(cells[6]), diff])))
            print(
                f"{row.full[:SHORT_LEN]}: marked '?' instead of 'O': {diff}. Check the difference, then mark it "
                "again with --no-verify if this repo has it anyway",
                file=sys.stderr,
            )
    if args.note:
        note = esc(args.note)
        cells[-1] = note if args.replace_note or not cells[-1] else f"{cells[-1]}; {note}"
    text_lines = out.read_text(encoding="utf-8").splitlines()
    text_lines[line_no] = format_row(cells)
    out.write_text("\n".join(text_lines) + "\n", encoding="utf-8")
    print(f"{row.full[:SHORT_LEN]}: status '{row.status}' -> '{cells[0]}'", file=sys.stderr)


# --------------------------------------------------------------------------- main


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--config", type=Path, default=DEFAULT_CONFIG, help="config file (default: %(default)s)")
    parser.add_argument(
        "--since",
        help="first commit date to list, YYYY-MM-DD (overrides `since` in the config; it is per repo)",
    )
    parser.add_argument("--target", help="branch to check picks against (overrides `target_branch` in the config)")
    sub = parser.add_subparsers(dest="command")

    p_update = sub.add_parser("update", help="fetch upstreams and regenerate the log (default)")
    p_update.add_argument("--no-fetch", action="store_true", help="use the remote-tracking refs as they are")
    p_update.add_argument("--dry-run", action="store_true", help="do not write the file, print the summary")
    p_update.add_argument("--verbose", action="store_true", help="with --dry-run, print the whole file")
    p_update.add_argument(
        "--recheck-copies",
        action="store_true",
        help="also check secondary copies already marked O (without Notes) against their originals, "
        "and mark the ones that differ '?'",
    )

    p_unc = sub.add_parser("uncertain", help="list '?' rows (and optionally empty rows) to review")
    p_unc.add_argument("--include-empty", action="store_true", help="also list rows with an empty status")
    p_unc.add_argument("--include-reviewed", action="store_true", help=f"include rows with an '{AI_NOTE_MARK}' note")
    p_unc.add_argument("--repo", help="only this upstream name (as in the config)")
    p_unc.add_argument("--limit", type=int, default=0, help="at most N rows")
    p_unc.add_argument("--grep", help="only rows whose title matches this regex (case-insensitive)")
    p_unc.add_argument("--details", help="only rows whose Details match this regex (case-insensitive)")
    p_unc.add_argument("--json", action="store_true", help="one JSON object per line")

    p_mark = sub.add_parser("mark", help="set the Status and/or Notes of one row")
    p_mark.add_argument("hash", help="upstream commit hash (prefix)")
    p_mark.add_argument("--status", choices=[STATUS_DONE, STATUS_MAYBE, STATUS_SKIP, "none"])
    p_mark.add_argument("--note", help="text to append to Notes")
    p_mark.add_argument("--replace-note", action="store_true", help="replace Notes instead of appending")
    p_mark.add_argument("--force", action="store_true", help="allow changing an O / X row")
    p_mark.add_argument(
        "--no-verify",
        action="store_true",
        help="mark a secondary copy O without checking that it makes the same change as the original it copies",
    )

    args = parser.parse_args()
    if args.command is None:
        globals_ = [*(["--since", args.since] if args.since else []), *(["--target", args.target] if args.target else [])]
        args = parser.parse_args(["--config", str(args.config), *globals_, "update"])

    root = Path(git("rev-parse", "--show-toplevel", cwd=Path.cwd()).strip())
    cfg = Config.load(args.config)
    if args.since:
        cfg.since = args.since
    if args.target:
        cfg.target_branch = args.target
    if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", cfg.since or ""):
        sys.exit("a start date is required: set `since` (YYYY-MM-DD) in the config or pass --since")
    {"update": cmd_update, "uncertain": cmd_uncertain, "mark": cmd_mark}[args.command](root, cfg, args)


if __name__ == "__main__":
    main()
