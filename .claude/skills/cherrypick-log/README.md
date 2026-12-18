# Upstream cherry-pick log

Tracks which upstream commits still need to be cherry-picked into this fork.

- **Output:** [`cherrypick_log.md`](../../../cherrypick_log.md) in the repo root, a Markdown table with one row per upstream commit.
- **Generator:** `update_cherrypick_log.py`. This is deterministic Python 3.9+ that needs only the standard library and `git`.
- **AI review:** `SKILL.md`, a Claude Code skill (`/cherrypick-log`). It runs the generator and then resolves the
  rows the generator couldn't decide (`?`) by comparing code.
- **Settings:** `config.json`.

The script decides everything that has a mechanical answer: the list itself, its order, the filters, matching
by hash or PR, and keeping manual marks. The AI handles only the ambiguous rows, and it writes through the
script's `mark` command, so the table can't be corrupted.

## Quick start

```bash
# 1. Fetch upstreams and regenerate cherrypick_log.md (safe to run any time)
python3 .claude/skills/cherrypick-log/update_cherrypick_log.py

# 2. In Claude Code, let the AI review the uncertain rows
/cherrypick-log review the ? rows

# 3. Pick commits, then mark them yourself (or edit the Status / Notes cells by hand)
python3 .claude/skills/cherrypick-log/update_cherrypick_log.py mark 1a2b3c4d --status O
python3 .claude/skills/cherrypick-log/update_cherrypick_log.py mark 5e6f7a8b --status X --note "SY-only release bump"
```

The upstream remotes named in `config.json` must exist. In Komikku these are `git remote add mihon https://github.com/mihonapp/mihon`
and `git remote add tachiyomiSY https://github.com/jobobby04/TachiyomiSY`. The script fetches them itself
unless you pass `--no-fetch`.

## Skill arguments

`/cherrypick-log` with nothing after it fetches the upstreams, regenerates the log and reports the summary. Words after
it change what the run does; combine them freely, e.g. `/cherrypick-log no fetch review mihon limit 20`. The chat
suggestion shows them as a hint.

| Words | What it does | When to use it |
|-------|--------------|----------------|
| `no fetch` | Regenerates the log from the remote-tracking refs you already have (`update --no-fetch`) | Offline, or when you just fetched and want a faster run |
| `dry run` | Prints the summary of what would change and leaves `cherrypick_log.md` untouched (`update --dry-run`) | To preview a run, e.g. after changing `config.json` or the script |
| `recheck copies` | Also compares SY rows already `O` (and without Notes) with the mihon commits they copy, turning the ones that differ to `?` (`update --recheck-copies`, see [SY copies that differ from the original](#sy-copies-that-differ-from-the-original)) | After the copy check changed, or when you suspect an old `O` hides SY adaptations Komikku lacks |
| `since <YYYY-MM-DD>` | Lists commits from that date instead of `since` in `config.json`, for this run only (`--since`) | To look further back, or to narrow a review to recent commits |
| `on branch <branch>` | Checks the picks against that branch instead of `master` (`--target`). `O` and `X` found this way stay when a later run checks `master` again | Before a feature branch with picks is merged, so its picks show as `O` |
| `review` | After updating, the AI reviews the `?` rows it hasn't reviewed yet: it compares each upstream change with `master` and records `O`, `?` or empty with an `AI checked <date>:` note (SKILL.md sections 2-4). It never sets `X` | To shrink the `?` list |
| `mihon` / `tachiyomiSY` | With `review`: only that upstream's rows (`uncertain --repo`) | To review one upstream at a time |
| `limit <n>` | With `review`: at most `n` rows (`uncertain --limit`) | To keep a review short; more than ~20 rows are split among subagents |
| `include empty` | With `review`: also reviews rows with an empty status, i.e. commits the script found no trace of (`uncertain --include-empty`) | To find picks the script can't see, such as reworks or squashed picks. Slow: there are many empty rows |
| `include reviewed` | With `review`: also redoes rows that already have an `AI checked` note (`uncertain --include-reviewed`) | When `master` changed since the last review, or a verdict looks wrong |
| `partial` | With `review`: only the partial picks, rows whose Details say `partial:` (`uncertain --details 'partial:'`, see [Partial picks](#partial-picks)) | To check whether the files a pick left out reached `master` another way |
| `grep <regex>` | With `review`: only rows whose title matches the regex, case-insensitive (`uncertain --grep`) | To review one feature or area, e.g. `grep webtoon` |
| `clean` | The AI marks `X` the commits whose whole diff is release bookkeeping: version code/name, release notes, version numbers in issue templates (SKILL.md section 5, see [Omitted commits](#omitted-commits-x)) | Now and then, to drop release commits from the todo list |
| `mark <hash> <O\|?\|X\|none> [note <text>]` | Sets that row's status and appends your note as given, with no `AI checked` prefix since it's your decision (`mark`). `none` empties the status. A row already `O` or `X` is only changed if you also say to force it, and an SY copy that differs from mihon only becomes `O` if you say to skip the check (`--force`, `--no-verify`) | To record a decision from chat, e.g. `mark 1a2b3c4d X note SY-only feature` |

A `review` or `clean` ends with `update --no-fetch`, which checks the log still parses and refreshes the summary. Nothing is committed unless you ask.

## Commands

| Command | What it does |
|---------|--------------|
| `update` (default) | Fetch upstreams, rebuild the list, keep manual marks and Notes. Options: `--no-fetch`, `--dry-run`, `--verbose` (with `--dry-run`, print the whole file), `--recheck-copies` (also recheck SY rows already `O` against their mihon originals) |
| `uncertain` | Print `?` rows that haven't been AI-reviewed yet. Options: `--include-empty`, `--include-reviewed`, `--repo NAME`, `--grep REGEX` (title), `--details REGEX` (Details, e.g. `'partial:'`), `--limit N`, `--json` |
| `mark HASH` | Set one row's status (`--status O\|?\|X\|none`) and/or append a note (`--note`, `--replace-note`). Refuses to change `O`/`X` rows unless you pass `--force`. `--status O` on an SY copy that differs from its mihon original leaves it `?` unless you pass `--no-verify` |

All commands accept `--config PATH` (default: `config.json` next to the script), `--since YYYY-MM-DD`
(overrides the config's start date for this run, e.g. `... --since 2024-01-01 update`) and `--target BRANCH` (overrides
`target_branch` for this run, e.g. `... --target my-feature update` to check a branch that is not merged into `master` yet).
They go before the command. Quote `?` in zsh (`--status '?'`).

## Columns and statuses

| Column | Meaning |
|--------|---------|
| Status | `O` cherry-picked into the target branch · `?` maybe, needs review (including commits that cancel each other out, see [Revert chains](#revert-chains-flagged-)) · empty (written as one space so the raw table stays aligned) = not found · `X` won't pick (set by hand, or version-bump-only commits, see [Omitted commits](#omitted-commits-x)) |
| Commit | Short hash, linked to the full GitHub commit. The script reads the full hash back from this link, so don't edit it |
| Upstream | `mihon`, `tachiyomiSY`, or `↳ tachiyomiSY` for SY's copy of a mihon commit (named in Details), usually the mihon row directly below it (see [Order](#order-newest-first)) |
| Date | Committer date, i.e. when the commit landed on that upstream branch (ISO) |
| Title / Author | First line of the commit message and its author |
| Details | Generated on every run: why the row is listed (`repo-wide: …`, only with [path filters](#path-filters-optional)), how it was paired and how its status was found (see below) |
| Notes | Yours. Kept across runs. AI notes start with `AI checked <date>:` |

Only **Status** and **Notes** are yours to edit. Every other cell, the order of the rows and the header are rewritten on each run.

## Rules

### Which commits are listed

- Non-merge commits on each upstream branch whose committer date is on or after `since`.
- A commit is excluded if its author matches `exclude_identity_regex` (Renovate) and so does every `Co-authored-by`
  it has. A co-author that doesn't match, such as a maintainer who changed a Renovate PR before merging it, keeps the
  commit in the list. The committer doesn't count. An SY copy of an excluded mihon commit is excluded too, unless
  the copy is itself a Renovate commit a person co-authored ([pairing](#pairing-sy-commits-with-mihon-commits)).
- Weblate translation commits are included. Mark them `X` if you don't want them.
- Optionally, an upstream's commits that only change some paths are left out (see [Path filters](#path-filters-optional)).
  Komikku doesn't use this.

### Path filters (optional)

These per-upstream keys are off in Komikku. They exist for forks that take only part of an upstream, e.g. an extensions
repo that takes the shared code but not the upstream's own sources.

- `exclude_only_paths`: a commit is excluded if every file it changes is under one of these paths. Renames count as a
  delete plus an add, so a file moved out of those paths keeps the commit. A commit that changes no files is kept. A
  secondary copy of an excluded primary commit is judged by its own files and its own upstream's setting.
- `repo_wide_min_modules`: such a commit is kept anyway, as *repo-wide*, when it touches at least this many modules.
  Its Details start with `repo-wide: N modules, only under <paths>`. A file's module is the directory before its first
  nested `src/`, `res/` or `assets/` folder (Gradle / Android layout), else the file's directory. The AI review sorts
  these rows and marks the ones that don't apply `X`.

### Pairing SY commits with mihon commits

`main_upstream` in `config.json` is the **primary** one (mihon in Komikku). Each entry of `additional_upstreams`
is a **secondary** (tachiyomiSY in Komikku), and each secondary is interleaved with the primary on its own.
A secondary commit is a copy of a primary commit if one of these applies, checked in this order (shown as Details `pick of mihon … [method]`):

1. `marker`: its message has `cherry picked from commit <primary hash>`.
2. `pr+title`: its title has the same `(#N)` as a primary commit, and the titles are similar. Titles are only similar when they start with the same `Revert` / `Reapply` words: SY's `Revert "Bump workflows JDK to 21 (#3053)"` contains the title of mihon's `Bump workflows JDK to 21 (#3053)`, but undoes it.
3. `title+author`: the normalized title is identical, matches only one primary commit, and has the same author. The date window is one-sided: the secondary copy may land
   any time after the primary commit, but at most 30 days before it (`PAIR_DATE_SLACK_DAYS`; a copy can be picked from
   the PR before upstream merges it).

If an SY commit copies a mihon commit dated before `since`, it is listed as an SY-only commit, with `(before <since>)` in Details.
If it copies a mihon commit dropped by `exclude_only_paths` (and is not dropped itself), Details say
`(not listed: only changes under <paths>)` instead.
If it copies a mihon commit excluded as authored only by Renovate, it is dropped too, unless it is itself a Renovate
commit a person co-authored: then it is listed as an SY-only commit, with `(not listed: authored only by <regex>)` in
Details, and an unqualified `#N` in its title stays SY's own PR when it was paired by `title+author`.

### Order (newest first)

- Primary commits keep the primary branch order.
- An SY copy goes **directly above** its mihon original. If one SY commit squashes several mihon commits, it goes above the newest of them that is not `O` / `X` (the newest of them if all are).
- An SY copy that is **not** `O` / `X` while its mihon original is (every listed original, for a squash) is no longer kept next to it: it is placed like an SY-only commit (next rule). It keeps its `↳ tachiyomiSY` label, and Details still name its original (`pick of mihon …`). A copy that is `O` / `X` itself stays next to its original. The statuses counted are the ones the run writes, so a row marked with `mark` moves on the next `update`.
- An SY-only commit goes directly below the group (the copies and their mihon original) of the nearest **newer** SY copy
  that is still shown above its original. An SY-only commit with no such newer copy is placed by its date, like a mihon
  commit: directly above the newest mihon commit (and the SY copies above it) that isn't newer than it, or at the
  bottom if every mihon commit is newer. SY-only commits placed this way keep SY's order among themselves.
- A copy that is `O` / `X` together with all its originals stays above them but anchors nothing: the older SY-only
  commits that would follow it are placed by their date instead, up to the next older copy whose original is still
  open. Otherwise a settled group would pull open rows among settled ones: SY picked mihon `dfb3091e38` (Make the app
  Android 8+, January 2024) in October 2026, and the SY-only commit made just before that pick, `bf6ffe61b8`, sat among
  the January 2024 rows.

Example: mihon `M1, Mx, M2` and SY `MS1, S2, S3, MS2` (MS1 copies M1, MS2 copies M2, Mx has no copy) produce
`MS2, M2, S3, S2, Mx, MS1, M1`. Once M1 is `O` while MS1 is still empty or `?`, MS1 is placed like an SY-only commit: it follows the nearest newer copy, MS2,
below the SY-only commits (`MS2, M2, S3, S2, MS1, Mx, M1`). Once M2 is `O` while MS2 isn't, MS2 has no newer copy left to follow, so it and the SY-only commits that follow it are
placed by date: with dates M1 < MS1 < Mx < M2 < S2 < S3 < MS2 they all go above M2 (`MS2, S3, S2, M2, Mx, MS1, M1`).
Once M2 and MS2 are both `O`, MS2 stays above M2, and S3 and S2, which followed it, are placed by date: above M2's
group (`S3, S2, MS2, M2, Mx, MS1, M1`).

### Status detection (shown as Details ``master `abc` [method]``)

A mihon commit and its SY copies share one status, and evidence for any of them counts for all of them, except that an
SY copy which differs from its mihon original stays `?` (see [SY copies that differ from the original](#sy-copies-that-differ-from-the-original)).

| Method | Status | Meaning |
|--------|--------|---------|
| `in history as …` | O | The upstream commit is reachable from the target branch |
| `hash of …` | O | A target commit's message has a `cherry picked from commit <hash>` line, and the commits that cite it carry all of its files (see [Partial picks](#partial-picks)). A `github.com/…/commit/<hash>` link doesn't count: a commit can link one it only mentions, or credit upstream for a change it made another way |
| `hash of … (partial: N of M files not picked)` | ? | They cite it, but left out N of the M files that apply here. Title and PR matches on those same commits become `?` too |
| `pr+title owner/repo#N` | O | A target commit line has `owner/repo#N` (or `…/pull/N`) and a similar title, starting with the same `Revert` / `Reapply` words (a revert of the commit doesn't count). Refs right after `Fixes`, `Closes`, `See` and similar words are ignored |
| `title+author` | O | A target commit line has the same normalized title and the same author. Not for a dependency commit (author or a co-author matches `exclude_identity_regex`, i.e. Renovate): every update of a dependency has the same title, by the same bot, so its title match is only `title` (`?`) and its versions decide (see [Dependency commits](#dependency-commits)) |
| `pr only owner/repo#N` | ? | The PR is referenced but the title differs |
| `title` | ? | Same title, different author, or a dependency commit with the same title and author |
| `versions: same declaration` | O | A dependency commit that only changes versions, and the target branch's tip declares each of those dependencies the same way, at any version. `, N older here: …` names those the target has at an older version. Shown as ``master [method]``, with no target commit. See [Dependency commits](#dependency-commits) |
| `versions: <reason>` | ? | Any other dependency commit: it changes more than versions, or a dependency is missing here or declared another way. See [Dependency commits](#dependency-commits) |

Title matches only count if the title is unique among the listed upstream commits, has at least 3 words,
and the target commit is at most 180 days older than the upstream commit.
The title is normalized before comparing: lowercased, conventional-commit prefix removed, `(#N)` refs and quotes removed.

### Dependency commits

The fork's own Renovate updates the same dependencies as upstream's, in its own commits and catalog layout, so no
hash, PR or title links them. A title match doesn't count either: every update of a dependency has the same title
(`Update dependency x to v2`), by the same bot, so a dependency commit's title match is only `title` (`?`), even with
the same author. A `cherry picked from commit` line and a `pr+title` match still give `O`. When nothing else finds a
dependency commit `O`, the script judges it by its versions, and always gives a verdict (Details ``master [versions:
…]``):

- It reads the versions the commit sets, and how each one is declared: libraries (`group:artifact`) and plugins in any
  `gradle/*.toml` version catalog (inline, `version.ref` or a rich version, `strictly`, `require` and `prefer` each
  counting as its own form, and in which catalog file, by its path), the Gradle version in `gradle/wrapper/gradle-wrapper.properties` (with `gradlew`, `gradlew.bat` and the wrapper
  jar alongside), and the `uses: owner/repo@…` pins in `.github/workflows/*.yml` (a tag such as `@v4`, or a pinned hash
  with its version in a `# v4.2.2` comment). A dependency whose version stays but whose declaration changes (inline to
  `version.ref`, a tag to a pinned hash) counts too.
- It reads the same files on the target branch's tip, whatever their names and layout there, plus the versions its
  Gradle build scripts (`*.gradle.kts`) set themselves (`"group:artifact:1.0"`, `id("…") version "1.0"`).
- **`?` for any change beyond versions**, named in Details:
  - `other files changed: …`: code, other build files, Renovate config, or the wrapper scripts and jar without the
    wrapper properties;
  - `aliases, bundles or tables changed in <catalog>`: a library's alias or module, a bundle, a new or removed library,
    a new catalog;
  - `versions removed in <catalog>: …`: a library that keeps its alias but no longer sets its own version, left to a
    BOM, which declares it another way;
  - `versions no library or plugin uses changed in <catalog>: …`: a `[versions]` key that no library or plugin
    references (`android-ndk`, `android-sdk-compile` or `java` in `gradle/mihon.versions.toml`, read by build logic),
    added, removed or changed;
  - `wrapper settings changed in …` (a checksum added, say) and `workflow steps changed in …`;
  - `no readable version changed`: a workflow pin with no version comment, say.
- **`?` for a dependency missing or declared another way**: Details ``versions: missing here: …`` when the target
  doesn't declare it at all (a BOM counts as missing even when the target pins its libraries directly, which is
  another way of declaring them). Each missing dependency names the upstream commit that first added it (the oldest
  commit on the upstream branch with a changed line naming it in its catalogs, build scripts or workflows, by `git log
  --reverse -G` on the whole name, so `androidx.core:core` doesn't match a line about `androidx.core:core-ktx`) and that
  commit's state here, grouped by commit: ``missing here: dev.zacsweers.metro:runtime, … (added by b2015d1ef3, not
  picked)``. The state is `not picked` (empty row), `?`, `picked` (its row is `O`, or the target has it in its
  history: Komikku had the dependency and removed it), `X`, `new row` (listed for the first time in this run, so it
  has no status yet: read its row after the update), `no row` (added before `since`), or ``added by: not found``. A dependency that comes with a commit still to pick is not done, whatever Komikku uses instead today; one
  whose commit is `X`, or that Komikku removed on purpose, is (SKILL.md step 3). The Details also carry ``declared
  differently here: <dependency> (<form> upstream, <form> here)`` when the target declares it inline where the commit uses `version.ref` (or the other way round), in another catalog file
  (mihon's old `gradle/androidx.versions.toml` against Komikku's `gradle/libs.versions.toml`, or a catalog of the same
  name in another folder), in a build script instead of the
  catalog, or as a tag where the commit pins a hash. Every place the target declares it must match.
- **`O` otherwise**: every dependency is declared the same way here, whatever its version. The fork's Renovate keeps
  those versions current, so an older one here is an update still to come, not a missing pick. Details then count
  them, e.g. ``master [versions: same declaration, 1 older here: io.coil-kt.coil3:coil (3.4.0 here, 3.5.0
  upstream)]``, so `uncertain --details 'older here'` or a search finds them. An AndroidX artifact and its `-ktx` twin
  (`core` / `core-ktx`) count as the same dependency; other groups' `-ktx` artifacts don't. Versions that aren't numbers (git hashes) are older unless equal.

The check needs Python 3.11+ (`tomllib`); with an older Python it finds nothing. It looks at the target's current
declarations, so a row can turn `O` after Komikku moves a dependency into the same catalog form, and stays `O` after that.
A row already `O` runs the check again on every update, so its Details keep the `versions: same declaration` proof; if
the check no longer finds it `O` (Komikku dropped the dependency since), the row stays `O` with no `versions:` reason.
The check doesn't run for a [partial pick](#partial-picks): its citing commits left files out, so it stays `?`. It
reads the target branch at the commit it pointed to when the update started, even if the branch moves meanwhile.

### SY copies that differ from the original

A shared `O` only proves that the target branch has the mihon commit. An SY copy often adapts it: it carries SY code
(`d6250c24bc`, SY's copy of `6dfa10ffac`, adds keep rules for SY's source interfaces), or its lines differ because
SY's code differed before. So when an SY row would be marked `O` only through its mihon original, the script
first compares the two diffs. If they differ, the row gets `?` instead, with Details
``differs from mihon `abc`: N changed lines only here, M only in mihon``.

- **No check** when the target branch has the SY commit itself: it is in the target's history, or the target's
  commits cite its hash and carry all its files (Details `hash of tachiyomiSY` / `in history as tachiyomiSY`).
- **Which originals:** the mihon commits the row's Details name (`pick of mihon …`). That includes the SY-only rows
  whose original is older than `since` or isn't listed.
- **Trivial differences don't count:** line numbers and unchanged context (the diffs include full context so multiline
  comments and strings stay in sync across hunks), whitespace, a line removed and added back unchanged (a re-indent),
  imports, fork markers (`// SY -->`, inline `/* KMK <-- */`), app names in user-facing strings (string resources such
  as `i18n*/**/strings.xml` and `plurals.xml`, and string literals in recognized source files; SQL identifiers,
  JSON/Markdown text and identifiers such as `MihonSettings` stay distinct), `versionCode` / `versionName` in a Gradle build file
  (elsewhere they are code, such as an extension's version), an app migration's `override val version`, and the file a
  line is in (a renumbered SQLDelight migration still matches).
- **A squash is compared with the net change** of the mihon commits it copies: a line one of them adds and a later one
  removes again doesn't count as missing from the SY copy.
  A mihon file the SY copy leaves out only counts when SY has that file and it is outside `partial_ignore_paths`, so a
  copy without the `CHANGELOG.md` entry or without `fastlane/` is the same change.
- **Rows already `O` are kept:** the check runs only when a row is about to become `O`. To recheck SY rows marked `O`
  earlier, run `update --recheck-copies`. It turns the ones that differ to `?`, but leaves rows with Notes alone (a
  decision was written down). On 2026-12-01 it would have turned 136 of the 980 SY `O` rows to `?`.
- **`mark --status O` checks too.** On an SY row it compares the copy with the originals in its Details, unless
  `HEAD` or the target branch has the SY commit itself, or it is being cherry-picked (`CHERRY_PICK_HEAD`). When it
  differs, the row gets `?` and the difference goes in Details. Pass `--no-verify` once you've checked that this repo
  has the change anyway (often the fork adapted it the same way SY did). A `mark` without `--status`, such as a note
  added to an `O` row with `--force`, doesn't check and keeps the status.
- A row left `?` this way turns `O` once the target branch has the SY commit itself, or once you mark it by hand.

### Partial picks

`git cherry-pick -x` adds `cherry picked from commit <hash>` even when the pick keeps only part of the commit (a
conflict resolved by dropping a file). For example, `34102027d1` cites mihon `b543bc089a` (Clean up some build
warnings) but carries only 14 of its 21 files. So the script compares files: the files of the upstream commit against
the files changed by every target commit that cites it.

- Only files outside the upstream's `exclude_only_paths` and `partial_ignore_paths`, and inside its
  `partial_check_paths` (when set), count. Komikku sets `partial_ignore_paths` on mihon to `CHANGELOG.md` (about 300
  mihon commits since 2024 add an entry; Komikku's picks keep it only sometimes, 117 of 153 so far, and a pick without
  it leaves out no code) and
  `data/src/main/sqldelight/tachiyomi/migrations/` (Komikku numbers its migrations differently, so mihon's `9.sqm` is
  another file here and the pick adds a new migration instead).
- A file the target branch had at the same path before the first citing commit counts as picked only when the citing
  commits changed that path.
- A file it had only in another package (a file of the same name in the same module) counts as picked when they
  changed a file of that name in that module.
- A new file applies when its module was there, or when the citing commits change files in it.
- Anything else doesn't apply here, and doesn't count: a changed or deleted file the target branch didn't have in any
  package (code Komikku dropped or never had), or a new file in a module that neither the target branch nor the
  citing commits have.

When files that apply are left out, the row gets `?` instead of `O`. It turns `O` by itself once later picks that cite
the same hash carry the rest. If the rest will never be picked, mark the row `O` (or `X`) by hand.
Rows already marked `O`, by the script or by hand, skip this check: they stay `O`, and their Details never show
`partial: …`. So the check only affects rows the script hasn't marked `O` yet.

### Revert chains (flagged `?`)

On every `update`, the script flags commits that cancel each other out as `?`, with a
`Cancels out (script): reverts / reverted by <hash> [was: …]` note. You (or the AI review) decide what to do with them,
e.g. mark both `X`.

- They are found by following `This reverts commit <hash>` links between listed commits. A mihon commit and its SY copies
  count as one.
- A chain is only flagged when it is linear, every row in it is still empty or `?` (the fork has none of them), and no
  row has an AI verdict or is a `?` with a `Partial <date>:` / `Folded <date>:` note (part of it is here).
- An even-length chain cancels out completely, so every commit in it is flagged. In an odd-length chain (`C`,
  `Revert C`, `Revert "Revert C"`) the oldest commit carries the net change and is not flagged.
- If the fork already has one side of a revert pair, the pair is not flagged, because the other side may still matter.

Older versions marked these rows `X` with an `Omitted (script):` note. Those rows are turned into `?` flags on the next run.

### Omitted commits (X)

`X` means "won't pick". Apart from your own marks, the AI skill marks one kind of commit `X` when asked to clean the log:
commits whose whole diff is release bookkeeping for that fork (version code/name, release notes, version numbers in issue
templates). Their note is `AI checked <date>: omitted - version bump only (<files>)`. See SKILL.md section 5. With
[path filters](#path-filters-optional), it also marks `X` the `repo-wide:` rows that turn out not to apply
(`AI checked <date>: omitted - not repo-wide (<what it changes>)`).

### Rerunning

- Rows with a status other than empty or `?` (e.g. `O`, a manual `X`) are **never changed**.
- A revert-chain flag (a `?` with a `Cancels out (script):` note, or an older `X` with `Omitted (script):`) is released on
  every run, back to the status recorded in its `[was: …]` part, and the chains are recomputed. So when a later revert
  extends a chain, the odd/even rule applies to the whole chain again. A flagged row is left alone once it has an
  `AI checked` note, or once you change its status (e.g. to `X`). Only the stale script note is removed then.
- Empty and `?` rows are checked again. An empty or `?` row whose Notes contain `AI checked` keeps that AI verdict
  unless new `O` evidence appears.
- A `?` set by hand (or by the `cherry-pick` skill) for a partial pick, with a `Partial <YYYY-MM-DD>:` or
  `Folded <YYYY-MM-DD>:` note, is always kept, even when `O` evidence appears. Use `Partial` when you picked only part
  of a commit, and `Folded` when you folded a part of it into the pick of another commit. Detection only sees whole
  files and the commits citing a hash, so it would reset such a row to empty, e.g. while the pick is still on a branch,
  or when nothing cites the commit. It can't see a left-out part under `partial_ignore_paths` either (a SQLDelight
  migration), so the pick's own citation would look like `O` evidence. Once the rest is picked, mark the row `O` by
  hand (`mark <hash> --status O`; the `cherry-pick` skill does this). The date is required; other notes don't count.
- Notes are always kept, and new upstream commits are added in their place in the order.
- If a commit is no longer reachable from its upstream branch (force-push), it moves to a **Gone from upstream** section
  and keeps its status and notes. Delete it by hand once you no longer need it.
- Rows dated **before `since`** that are already in the file stay at the end of the list, unchanged, in their current
  order. Such rows come from a one-off pass over older history (Details starting with `pre-<since>`), or from moving
  `since` later. An empty or `?` row there only changes to `O`, when new `O` evidence appears, and an empty row
  changes to `?` when it turns out to be a [partial pick](#partial-picks) (commits here cite it but leave out some of
  its files), with the `partial: …` evidence added to its Details. You may delete such rows by hand; they are not re-added, and the summary simply counts the rows
  that are in the file.
- If a commit is still upstream and dated on or after `since`, but no longer matches the filters (e.g. you changed
  `exclude_identity_regex`, `exclude_only_paths` or `repo_wide_min_modules`), it is dropped. That run checks each
  dropped row with one `git` call, so it can take a minute when thousands of rows go.

## Config (`config.json`)

| Key | Meaning |
|-----|---------|
| `target_branch` | Branch to check for already-picked commits (`master`). The local branch is read, so keep it up to date; `--target` overrides it |
| `since` | First commit date to include, `YYYY-MM-DD` (committer date). Required, and specific to each repo (Komikku: `2024-01-01`); `--since` overrides it |
| `output` | Output Markdown path, relative to the repo root (or absolute) |
| `exclude_identity_regex` | Case-insensitive regex for bot identities (Komikku: `renovate`). A commit is excluded when its author (name or email) matches and every `Co-authored-by` matches too. Empty = exclude nothing |
| `main_upstream` | `{name, remote, branch, github}` of the main upstream, plus the optional keys below. Its commits set the order of the list. Required |
| `additional_upstreams` | List of one or more `{name, remote, branch, github}`, each with the optional keys below. Their commits are paired with, and interleaved into, the main upstream's. Names must be unique |
| `exclude_only_paths` | Per upstream, optional. List of repo-relative directories or files (leading / trailing `/` ignored). That upstream's commits that only change files under them are not listed ([Path filters](#path-filters-optional)). Komikku: not set |
| `repo_wide_min_modules` | Per upstream, optional, whole number. A commit dropped by `exclude_only_paths` is kept as repo-wide when it touches at least this many modules. `0` or absent = off. Komikku: not set |
| `partial_check_paths` | Per upstream, optional. List of repo-relative directories or files. A pick of that upstream's commits must carry its files under them to count as `O` ([Partial picks](#partial-picks)). Absent = all files. Komikku: not set |
| `partial_ignore_paths` | Per upstream, optional. List of repo-relative directories or files that a pick needn't carry. Komikku: `CHANGELOG.md` and the SQLDelight `migrations/` folder on mihon |

Tuning constants (similarity threshold, date limits, minimum title words, module folders) are at the top of the script.

## Using this in another project

1. Copy the whole `.claude/skills/cherrypick-log/` folder.
2. Edit `config.json`: the `main_upstream`, one or more `additional_upstreams` (remote, branch, GitHub `owner/repo`),
   target branch, start date (`since`, specific to that repo), excluded identities, output, and the optional path
   keys (excluded paths, repo-wide threshold, partial-pick paths).
3. Add the remotes (`git remote add <name> <url>`) and run the script.
4. Search `README.md` and `SKILL.md` for project-specific wording (mihon, SY, `// KMK` markers, `AGENTS.md`) and adjust it.

The same applies to Komikku's sibling forks. The only hard requirement is that the fork records upstream picks
with `git cherry-pick -x` (`cherry picked from commit …`) or `owner/repo#N` references in commit titles.

## Tests

```bash
python3 -m unittest discover -s .claude/skills/cherrypick-log -p 'test_*.py'
```

The tests in `test_update_cherrypick_log.py` cover revert-chain flags (including when a chain gets longer and the older `X` omissions), releasing
the script's own flags (including notes with escaped characters and user text), manual `X` pins, the rerun status rules
(`carry_over`: manual status kept, AI verdict kept unless `O` evidence appears, a `Partial`/`Folded` `?` always kept; rows dated before `since` changing only to `O`, or from empty to `?` for a partial pick), the path
filters (path matching, modules, config checks, and `Builder.build` dropping path-only commits, keeping repo-wide ones
and keeping a copy of a dropped one), the order (copies above their originals, secondary-only commits below newer
copies' originals or else by date among the primary commits), and partial picks (which files count, ignored paths, a package moved for this repo, a file
kept at the same path, a module the picks add, reading the files a root commit's parent doesn't have, a partial pick
staying `?` even with a matching title until a later pick carries the rest, and rows already `O` skipping the check), dependency commits (version order, catalog forms, BOMs, older and newer versions on the
target, versions missing (with the commit that added them, picked or X) or declared differently there, another catalog file, `[versions]` keys no library uses, the wrapper and workflow pins, and the reason given for code or catalog changes),
and detection (a dependency commit's title match is only `?` while a citation or PR match is `O`, a commit link isn't a citation, a partial pick isn't made `O` by its versions, a row already `O` keeps its `versions:` proof, rich-version fields, `-ktx` twins only for AndroidX, catalogs told apart by their path, versions left to a BOM, an adding commit listed in the same run, and the target read at one commit).
Only one of them needs `git` installed: it builds a throwaway repository to check that the commit that added a
dependency is found by its whole name. The others need no git repository.

## Limitations

- These are heuristics. A reworded, split or hand-ported change can show as empty or `?`. That's what the AI review is for.
- The [partial-pick](#partial-picks) check compares file names, not contents. A citing commit that changes a file
  counts as carrying all of that file's change. A file left out on purpose (a change Komikku reworked in another file)
  still makes the row `?`, and the rest of a pick made by a commit that doesn't cite the hash isn't seen.
- Reverts are only linked through git's default `This reverts commit <hash>` message, and only to commits that are in
  the list. A reworded revert, or a revert of a commit outside the list (before `since`, excluded, or deleted by hand),
  stays an ordinary row.
- Revert chains are only flagged when they are linear, the fork has none of their commits and no row in them has an AI
  verdict (`AI checked`). Branching chains (two reverts of one commit) and pairs where the fork already has one side are
  not flagged.
- One SY commit that squashes several mihon commits is shown only once, above the newest of them.
