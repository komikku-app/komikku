# Review: cached real-extension pins, step 1 (`50fe465a5a`)

Status: Reviewer — done: `.github/scripts/desktop_test_extensions.sh` and `_test.sh` at `50fe465a5a`, against
PLAN_CACHED_PINS.md section 2 and INSTRUCTION 034 — left: nothing for this step (steps 2–6 are not built yet).

**Verdict: approve.**

- **Today's CI path is unchanged.** Without a cache folder the run takes the same path as before: drop the `// KMK`
  blocks and the script is identical to its parent except the usage text and the argument count.
- **The cache path holds.** It re-checks the SHA-256, handles a damaged copy as INSTRUCTION 034 and the plan ask, and
  warns with the instruction's exact words.
- **Tests:** 28 of 28 pass, on bash 5.3 and on macOS's bash 3.2.
- **Findings:** two Info notes, no fix required.

| # | Severity | Finding |
|---|----------|---------|
| 1 | Info | No-cache path byte-for-byte as before: `PINNED FILE GONE` exit 3 and `HASH MISMATCH` exit 4 come from the same lines |
| 2 | Info | Cache hit: the SHA-256 is checked before use; a damaged copy is deleted and the line falls through to the normal download, so 3 / 4 still apply |
| 3 | Info | Upstream probe: `index.pb` once per commit, the APK's first byte (`-r 0-0`, redirects followed); 404 → the warning, anything else → a notice; a wrong list line is still exit 1 |
| 4 | Info | The probe asks for the first byte instead of the plan's HEAD; the reason is in the comment, but the plan still says `curl -sSI` |
| 5 | Info | Nothing stops the cache folder from being the target folder (or inside it); `fetch <list> d d` would delete the fetched APKs. The workflow step must use a separate folder, as the plan says |
| 6 | Info | Windows (Git Bash) and macOS: only tools the script already used, plus `cp`, `rm` and arrays; works on bash 3.2 |

## 1. Today's behaviour (no cache folder)

- **The diff without KMK blocks.** I removed the `# KMK -->` … `# KMK <--` blocks from the new script and diffed it
  against `50fe465a5a^`. The only differences are the usage text (three lines) and `main`:
  `[ "$#" -eq 3 ] || [ "$#" -eq 4 ]` and `fetch "$2" "$3" "${4:-}"`. `load_index`, `gone`, `mismatch`, `download`,
  `url` and the miss path in `fetch` are untouched.
- **The KMK blocks with `cache` empty:**
  - `[ -z "$cache" ] || mkdir -p …` and `[ -z "$cache" ] || cp …` return 0, which is safe under `set -e`;
  - the `if [ -n "$cache" ]` blocks are skipped;
  - `from_cache` stays 0, so the last line is still "N extension(s) downloaded and verified into <dir>".
- **Exit codes.** A 404 on `index.pb` or the APK still reaches `gone` (exit 3), and a different SHA-256 still reaches
  `mismatch` (exit 4), in the calling shell.
- **The workflow is untouched** (the commit changes only the two scripts), so CI calls `fetch` with three arguments,
  as before.
- **The older tests** (unchanged) still pass, and so do the new miss cases with a cache: gone after a damaged copy →
  3; another file → 4, and the file is not cached.

## 2. The cache path

- **Check before use.** `<cache>/<sha256>.apk` is hashed with the same `sha256` helper, compared with the list's
  hash, and only then copied into `<dir>`. (Hashing the copy in `<dir>` instead would verify the exact bytes the
  self-test loads. That is cosmetic, since nothing else writes there.)
- **A damaged copy.** A `::notice::` naming the actual hash, the cached file deleted, and the line goes on as a miss:
  `load_index`, download, the 3 / 4 checks, and on success a fresh copy into the cache. This matches the plan ("the
  cache is ours, not an alarm"). A poisoned entry cannot get past the check.
- **Filling and cleaning.**
  - A successful download is copied in after its check passed, so a mismatching file never reaches the cache
    (tested).
  - After the loop, every cache entry that no line names is removed. The `[ -e ]` guard handles an empty folder.
  - An early exit (1 / 3 / 4) skips the cleaning; the plan's save step runs only after success anyway.
- **The summary line.** "N extension(s) verified into <dir> (M from the cache)" when anything came from the cache.

## 3. The upstream probe and its wording

- **`index.pb`.** Fetched with the same `download` helper into the same per-commit file as `load_index`, so it is
  fetched once per commit in a run.
  - 404 → `upstream_gone` ("<package>: upstream file gone, tested from cache; re-pin when convenient (… has no
    commit …)").
  - Other statuses, or a file that is not gzip → `::notice::` "upstream not checked", and the line passes.
  - After a 404 nothing is stored, so a second line of the same commit probes again and gets its own warning. That
    is harmless.
- **The APK.** `curl -sSL --retry 3 -r 0-0 -o /dev/null -w '%{http_code}'`. A GitHub release asset redirects to a
  signed object URL, and the range request ends with 206 there. 200 is accepted too, for a server that ignores
  ranges, which then sends the whole file to `/dev/null`. 404 → the warning; other statuses or no answer (`000`) → a
  notice.
- **Wording.** The warning is INSTRUCTION 034's text word for word, names the pin, and goes both to `::warning::`
  and, when set, to `$GITHUB_STEP_SUMMARY`. The tests unset that variable, so a `pr-check` run does not write into
  its own summary.
- **A wrong list line on a cache hit** (an APK that the commit's index lacks) still fails with exit 1, as the
  comment says: the cache cannot make a wrong line right.

## 4. Info: first byte instead of HEAD

PLAN_CACHED_PINS.md section 2 says `curl -sSI -L` (HEAD). The code asks for the first byte, because the signed
redirect target may refuse HEAD. The reason is in the code comment. The plan text could say the same when step 4
updates it.

## 5. Info: the cache folder must be its own folder

The cleaning step deletes everything in `<cache>` whose name is not a current `<sha256>.apk`. Called with
`<cache>` = `<dir>`, it would delete the fetched APKs (named `tachiyomi-…apk`). With `<cache>` inside `<dir>`, the
self-test would also see the cached copies. The planned workflow uses `real-extension-cache` next to
`self-test-extensions`, which is fine. A one-line refusal (`[ "$cache" != "$dir" ]`) would make misuse impossible.
Not required.

## 6. Info: portability

- **What the new code needs:** `cp`, `rm -rf`, `mkdir -p`, a `for` glob, bash arrays (`kept+=()`, `${kept[*]}`) and
  `curl -r`. All of these are in Git Bash on `windows-2022` (its own `curl`, `gzip` and `sha256sum` are already used
  by the existing path) and on the macOS and Ubuntu images.
- **Paths.** The script writes only relative or `mktemp` paths, so the Windows path form does not matter.
- **Empty array.** `${kept[*]}` is only read when a cache folder was given, so the list has at least one entry, and
  `set -u` cannot trip over an empty array on bash 3.2.

## Checks

- `bash .github/scripts/desktop_test_extensions_test.sh`: "all checks passed", 28 `ok` (bash 5.3); also with
  `/bin/bash` 3.2.57: all passed.
- The no-cache diff above, between `50fe465a5a^` and the new script with its KMK blocks removed.
- Run 25 (48431164694) was green on every job before this step started, as INSTRUCTION 035 required.
- No network run against the real pins. The author did one (PLAN_CACHED_PINS.md status line: a miss downloaded 5,
  the next run took 5 from the cache).
