---
name: cherrypick-log
description: Update and review cherrypick_log.md, the todo list of upstream commits not yet cherry-picked into the fork's target branch. The upstreams are set in config.json (one main upstream plus one or more additional ones; in Komikku, main mihon/main, additional tachiyomiSY/master). Use when asked to refresh/update the cherry-pick log, list new upstream commits, resolve '?' (uncertain) entries by checking whether an upstream change is already in master, or clean the log by omitting (marking X) commits that only bump the app version.
argument-hint: "[no fetch] [dry run] [recheck copies] [since <date>] [on branch <branch>] [review [mihon|tachiyomiSY] [limit <n>] [include empty] [include reviewed] [partial] [grep <regex>]] [clean] [mark <hash> <O|?|X|none> [note <text>]]"
---

# Cherry-pick log: update + AI review

Everything for this tool lives in this folder (`.claude/skills/cherrypick-log/`):

| File | Role |
|------|------|
| `SKILL.md` | This file: the procedure an AI agent follows |
| `update_cherrypick_log.py` | Deterministic generator: fetch, filter, pair, order, detect, keep manual marks |
| `config.json` | Main upstream + additional upstreams, target branch, start date (`since`, per repo), output path, excluded identities, and per upstream the optional path keys (in Komikku only `partial_ignore_paths` on mihon) |
| `README.md` | Human documentation: rules, columns, commands, porting to another project |

The output is `cherrypick_log.md` in the repo root. **The script is the source of truth** for
the list, its order and statuses found by hash or PR. It also flags commits that cancel each other out:
a commit and its revert (or a longer revert chain) that the fork has none of get **?** with a
`Cancels out (script):` note on every `update`. These flags are recomputed on every run until the row gets
an `AI checked` note or a status set by hand (see README "Revert chains"). The AI's job is narrow:
- decide the rows the script could not (`?`, and empty rows only if the user asks) by comparing the code itself (sections 2-4);
- when asked to clean the log, omit the commits that only bump the app version (section 5).

## Arguments

With no arguments, update the list (section 1) and stop. Otherwise each phrase maps to a step and flags; combine them
as given. README "Skill arguments" explains each one for users, with when to use it; keep both tables in step.

| Phrase | Does |
|--------|------|
| `no fetch` | `update --no-fetch` |
| `dry run` | `update --dry-run`: print the summary without writing the file |
| `recheck copies` | `update --recheck-copies`: also recheck SY rows already `O` (without Notes) against their mihon originals |
| `since <YYYY-MM-DD>` | `--since <date>` on every command: list commits from that date instead of `since` in `config.json` |
| `on branch <branch>` | `--target <branch>` on every command (section 1) |
| `review` | review the `?` rows (sections 2-4, then 6) |
| `mihon` / `tachiyomiSY` | with `review`: `uncertain --repo <name>` |
| `limit <n>` | with `review`: `uncertain --limit <n>` |
| `include empty` | with `review`: `uncertain --include-empty`, also review empty rows |
| `include reviewed` | with `review`: `uncertain --include-reviewed`, redo rows that already have an `AI checked` note |
| `partial` | with `review`: `uncertain --details 'partial:'`, only the partial picks |
| `grep <regex>` | with `review`: `uncertain --grep <regex>`, only rows whose title matches |
| `clean` | omit the version-bump-only commits (section 5, then 6) |
| `mark <hash> <O\|?\|X\|none> [note <text>]` | `mark <hash> --status … --note …` with the user's own note: no `AI checked` prefix, since it is the user's decision. `--force` (an `O` / `X` row) and `--no-verify` (an SY copy that differs) only when the user says so |

## 1. Update the list

```bash
P=.claude/skills/cherrypick-log/update_cherrypick_log.py
python3 $P                     # fetch + regenerate
python3 $P update --no-fetch   # offline
python3 $P --target my-branch update   # check against another branch than config.json's target_branch (master)
```

When the user names a branch (e.g. "on branch my-branch"), pass `--target <branch>` to every `update` of the run. The
header line `checked against` shows which branch the statuses came from. `O` and `X` stay when a later run checks
`master` again.

Report the summary line (commits / new / status changes / gone) and the summary table at the top
of `cherrypick_log.md`. If the user only asked to update, stop here.

## 2. Get the rows to review

```bash
python3 $P uncertain --json                      # '?' rows not yet AI-reviewed
python3 $P uncertain --json --repo mihon --limit 20
python3 $P uncertain --json --include-empty --repo mihon --limit 30   # only when the user asks
python3 $P uncertain --json --details 'partial:'  # only the partial picks (README "Partial picks")
```

Rows whose Notes already contain `AI checked` are skipped (use `--include-reviewed` to redo them).
A `↳ tachiyomiSY` row is SY's copy of the mihon row directly below it (or, when the mihon row is `O` / `X` and the copy
isn't, of the mihon commit its Details name, `pick of mihon …`: such a copy is placed like SY-only commits). Both share one status, so
review the mihon commit once and mark both rows. The exception: an SY copy that makes a different change (SY
adaptations, Details ``differs from mihon `abc` …``) stays `?` even when the mihon row is `O`. `mark --status O`
checks this and leaves such a row `?` (README "SY copies that differ from the original"). Review that row on its own:
compare `git show <sy>` with `git show <mihon>`, and mark it `O --no-verify` only when `master` has SY's extra lines
too (often in a `// KMK` or `// SY` block). Otherwise leave it `?` with an `AI checked` note naming what's missing, or
saying why it doesn't apply here (X stays the maintainer's call, step 4).

## 3. Review each row

A dependency commit (Renovate) gets no `O` from a title match (`title` stays `?`), so its Details also carry the
version check's verdict, ``master [versions: …]`` (README "Dependency commits"). For a `?`, the reason decides what
to check:
- `other files changed`, `aliases, bundles or tables changed`, `versions no library or plugin uses changed`, `wrapper
  settings changed`, `workflow steps changed`: review that part of the commit like any other change (code that comes
  with the update, an NDK or SDK version build logic reads, a new library, a workflow step), and check each version
  it sets; a Komikku version that is the same or newer counts as done.
- `missing here`: Komikku doesn't declare that dependency. Details name the upstream commit that first added it and its
  row (``missing here: <dependency> (added by <hash>, <its status>)``). Search the dependency by its whole name,
  `<whole name>` = `(^|[^[:alnum:]_.-])<group:artifact>([^[:alnum:]_.-]|$)` with each `.` in the name escaped as `\.`:
  a plain `-S'<group:artifact>'` also finds a longer name that contains it (`compose-bom-beta` for `compose-bom`,
  `core-ktx` for `androidx.core:core`). To check it by hand, find that commit with
  `git log --reverse --format=%h -G'<whole name>' <upstream> -- gradle/ '*.gradle.kts' '*.gradle' | head -1`, then
  read its row:
  - **empty or `?`** (not picked yet): the row is not done. Leave it `?` with the note `AI checked <date>: not yet -
    needs <hash> (<subject>); pick with or after it`, and add a note to the adding commit's row listing the bumps that
    follow it (`mark <hash> --note 'Plan <date>: later bumps to pick with it: <hash> (<subject>), …'`).
  - **`X`, or Komikku removed the dependency on purpose** (`git log master --oneline -G'<whole name>' -- gradle/
    '*.gradle.kts' '*.gradle'` shows the removal, or a `Plan` / `X` note says so): done. Mark it **O** and name the
    reason and that commit in the note.
  - **new row** (listed for the first time in this run): read that row after the update, as above.
  - **no row** (added before `since`): check `master`'s history the same way, by the whole name. If Komikku had it and
    removed it, as above; if Komikku never had it, ask the user instead of marking.

  "Komikku uses something else for this" (Injekt instead of Metro, another driver) is never a reason on its own: an
  open upstream commit that adds the dependency means it is still on its way.
- `declared differently here`: Komikku has the dependency, declared another way (inline instead of `version.ref`,
  another catalog file, a build script, a tag instead of a pinned hash). Mark it **O** only when the difference
  doesn't matter for that commit, and say why in the note; otherwise leave it `?` and name the difference.

An `O` with `older here` has every dependency declared the same way, at an older version on Komikku's side: Komikku's
own Renovate update for it is still to come, so it needs no review.

A row with a `Cancels out (script):` note is part of a revert pair or chain: review all of its rows together
(the hashes in the notes) and give them consistent verdicts. Leave them `?` with an `AI checked` note when the
pair cancels out and the fork has neither side, since dropping the pair (X) is the maintainer's decision.

For upstream commit `H` (already fetched locally):

1. `git show --stat --format=fuller H` and then the diff (`git show H -- <path>`) for the main files.
2. If Details names target commits (``master `abc` [title]``, `[pr only …]`), inspect them:
   `git show --stat abc`, then compare the hunks with the upstream change.
   - `hash of … (partial: N of M files not picked)`: commits here cite `H`, but left out some of its files (README
     "Partial picks"). Compare `git show --name-status --format= H` with the files of every commit citing it
     (`git log master --format=%h -i --grep=<first 7 characters of H>`: a citation can use a short hash, and the
     prefix can also match another commit, so check each hit), then check each left-out file as in step 3. **O**
     when the left-out changes reached `master` another way (often a Komikku rework in another file), or don't apply
     here (code Komikku dropped, a dependency it doesn't use; say which in the note). Otherwise keep **?** with a note
     naming what is missing.
3. Otherwise, search `master` for the change itself:
   - `git grep -n -F '<distinctive added line>' master -- <path>` (Komikku keeps most upstream paths;
     changes may be wrapped in `// KMK` / `// SY` markers or be in a renamed file).
   - `git log master --oneline -S'<distinctive snippet>' --since=<upstream date - 6 months>`.
   - For removals, check that the removed code is gone from `master`.
4. Decide:
   - **O**: the change is in `master` (cherry-picked, squashed into another commit, or re-implemented).
   - **?**: partly present, conflicts with a Komikku rework, or you can't tell.
   - **empty**: not present.
   Never set **X** here. That is the maintainer's "won't pick" decision. The only exception is
   section 5 (version-bump-only commits).

## 4. Record the verdict (never hand-edit the table)

```bash
python3 $P mark <hash> --status O    --note "AI checked YYYY-MM-DD: present in master <kmk-hash or file> - <why>"
python3 $P mark <hash> --status '?'  --note "AI checked YYYY-MM-DD: partial - <what is missing>"
python3 $P mark <hash> --status none --note "AI checked YYYY-MM-DD: not found - <what you searched>"
```

- Every AI note **must start with `AI checked <date>:`**. The script uses this marker to keep an AI
  "not found" verdict and to leave reviewed rows out of `uncertain`.
- `mark` refuses to change `O` / `X` rows. Do not pass `--force` unless the user explicitly asks.
- Keep notes to one line. Mention the evidence (target commit hash, file, or search done).
- When the user (not the AI review) picked only part of a commit, or folded part of it into the pick of another
  commit, record it as `--status '?' --note "Partial YYYY-MM-DD: picked without <what>"` or
  `--note "Folded YYYY-MM-DD: <what> into the pick of <hash>"`. `update` always keeps such a `?`, so mark it `O` by hand
  once the rest is picked (README "Rerunning"). The
  `cherry-pick` skill (`.claude/skills/cherry-pick/SKILL.md`) writes these when it makes a pick.

## 5. Clean the log: omit version-bump-only commits

Run this step when the user asks to clean the log, or together with a review if they ask for that.
Release commits of a fork (mihon's `Release v0.20.4`, SY's `Release 1.13.2` / `1.10.5`, `Bump versionCode
to 33`, `Update version code`) are only for that fork's releases, so the fork never picks them.

1. List candidates among empty and `?` rows (an `AI checked` note does not exclude them here):
   ```bash
   python3 $P uncertain --json --include-empty --include-reviewed \
     --grep '^(release|v?[0-9]+\.[0-9]+(\.[0-9]+)?$)|version ?code|bump (the )?(app )?version|update (app )?version'
   ```
   The title only nominates a row. Also nominate rows you come across whose diff only bumps the version.
2. Check each one: `git show --stat --format= H`, then `git show H` for small diffs. Mark it **X** only if
   **every** change is release bookkeeping:
   - `versionCode` / `versionName` (or a version constant) in `app/build.gradle.kts` or another build file;
   - release notes: `CHANGELOG.md` release headings and links, `fastlane/**/changelogs`, release README badges;
   - version numbers in `.github` issue templates, and the release-notes text in a release workflow;
   - whitespace-only fixes (e.g. a missing final newline) that ride along with the release.
   Anything else in the diff (min/target SDK, dependency bumps, migrations, code, strings) means **not** X:
   leave the row as it is, and mention it in the report if it looks interesting.
3. Record it: `python3 $P mark H --status X --note "AI checked YYYY-MM-DD: omitted - version bump only (<files>)"`.
   SY copies (`↳` rows) of a version-bump commit get the same mark.

## 6. Finish

1. `python3 $P update --no-fetch` (with the same `--target` as before, if any) to make sure the file still parses
   and to refresh the summary. This also applies the script's revert-chain flags.
2. Report to the user how many rows you reviewed, how many became O / stayed ? / empty / X, and any rows
   that need a human decision (big reworks, likely X candidates).
3. Do not commit unless asked. If asked, follow the git rules in `AGENTS.md` (feature branch, never `master`).

## Large batches

For more than ~20 rows, split them into batches (e.g. by `--repo` and `--limit`) and give each batch
to a subagent, which only *reports* `hash → verdict + one-line evidence`. The main agent then runs all
`mark` commands, so only one process writes the file.

## Changing the rules

Matching and ordering rules are in `update_cherrypick_log.py`: the module docstring, the constants at
the top, `Builder.path_excluded` (optional path filters), `checked_paths` / `unpicked_files` (partial picks),
`module_of`, and `Builder.pair` / `Builder.build` / `Builder.detect`. They are explained in `README.md`. Update both
when you change behavior.
