Status: Test and release engineer — done: design (cache, warnings, signing-certificate check, re-pin steps); step 1, `fetch <list> <dir> [<cache>]` with its tests (28 cases pass; checked once against the real pins: a miss downloads 5, the next run takes all 5 from the cache and probes upstream) — left: steps 2–6 (signer line, self-test option, workflow, CI_TEST_RELEASE.md, CI run); the workflow does not pass a cache folder yet, so CI behaves as before

# Plan: cached real-extension pins and the signing-certificate check

INSTRUCTION 034 (keep each pinned APK in the Actions cache, keyed by its SHA-256; warn when upstream lost a file the
cache still has; fail with `PINNED FILE GONE` when neither has it) together with INSTRUCTION 032's approval of the
signing-certificate check (`REVIEW_STEP_REPIN_93F0.md` finding 3). Only step 1 of "Order of the work" is built.

## How it works today

- `extension-check` ("Self-test with real extensions", four runners: ubuntu-24.04, windows-2022, macos-15,
  macos-15-intel) is contained (ANSWER 010): `contents: read`, no checkout, no secret, and **no action step after
  the extension code**, because an action's runtime token (which can write caches and artifacts) would be readable
  by it. It gets `.github/desktop-test-extensions.txt` and `.github/scripts/desktop_test_extensions.sh` through the
  API at `$GITHUB_SHA`, then runs, in its last step, `desktop_test_extensions.sh fetch <list> self-test-extensions`
  and the packaged app's `--self-test-extensions=self-test-extensions`.
- `fetch`, per list line (`<package> <commit> <sha256> <apk>`): `index.pb` of that Keiyoushi commit (404:
  `PINNED FILE GONE`, exit 3) → the APK URL in it (missing: wrong line, exit 1) → download (404: exit 3; other: exit 1)
  → SHA-256 (different: `HASH MISMATCH`, exit 4) → moved into the folder. `desktop_test_extensions_test.sh` (stubbed
  curl, run by `pr-check`) covers each path.

## 1. The cache

**Steps** in `extension-check`, all before the self-test step, which stays the last step:

1. `actions/cache/restore` (pinned by commit, v6.1.0 = `55cc8345863c7cc4c66a329aec7e433d2d1c52a9`; verify the tag
   commit again when writing it), `path: real-extension-cache`, `key: real-extensions-v1-<digest of the pins>`,
   `restore-keys: real-extensions-v1-`, `enableCrossOsArchive: true`.
2. `desktop_test_extensions.sh fetch <list> self-test-extensions real-extension-cache` (new optional third
   argument, the cache folder; see 2).
3. `actions/cache/save` with the same `path`, `key`, `enableCrossOsArchive: true`, only when step 1 reported no exact
   hit (`steps.<id>.outputs.cache-hit != 'true'`) and step 2 succeeded.
4. The self-test (unchanged apart from 3 below).

The `restore` and `save` sub-actions have no post step, so nothing with a runtime token runs after the extension
code: the containment rule holds. (Plain `actions/cache` saves in a post step, after the extension code; it must
not be used here.)

**Keys.** INSTRUCTION 034 asks for a key per SHA-256. One `restore`/`save` pair per pin would need a fixed number
of steps (the list has five lines today and can change). Proposed instead: one entry whose key is the SHA-256 of the
sorted pin hashes, holding files named `<sha256>.apk`, with `restore-keys: real-extensions-v1-` so that after a re-pin
the newest older entry is restored (the unchanged pins come from it, only the new ones are downloaded) and a new
entry is saved under the new key. Every file is still checked against its SHA-256 before use, so the key is only a
lookup aid. The digest is computed in a small `run` step before the restore
(`sed` the list's hash column, `sort`, `sha256sum`/`shasum -a 256`, written to `$GITHUB_OUTPUT`), or with
`hashFiles('.github/desktop-test-extensions.txt')` if the list is restored through the API first (it is: the step
"Get the pinned extension list" already runs earlier; then `hashFiles` works on the fetched file, but it also
changes when only a comment changes, which costs one download, nothing more). **Open question 1.**

**Sharing across the four systems.** `enableCrossOsArchive` exists in v6.1.0's `restore/action.yml` and
`save/action.yml` ("allows windows runners to restore caches that were saved on other platforms" / "to save caches
that can be restored on other platforms"). The action's tips page lists what needs care, and the plan meets it:

- a **relative** `path` (`real-extension-cache`, in the workspace): `${{ github.workspace }}` or `~` would expand to
  different absolute paths on Windows (`D:\a\…`) and the others, and the cache version is computed from the path
  string;
- no symlinks, only plain `.apk` files (platform-independent);
- the input must be `true` on **every** runner, the saving one included.

Remaining risk: the cache version also includes the compression method (zstd when the runner has it, gzip
otherwise). The hosted images all ship zstd today; if Windows ever lacks it, Windows simply misses and downloads.
The first CI run must show a restore hit on Windows for an entry saved on another system (the restore step logs
"Cache restored from key"). If the systems turn out not to share, the fallback is the same design with the runner's
OS in the key (four entries of about 10 MB each, still within the quota); nothing heavier.

**Scope and expiry.** Entries are scoped to the branch that saved them, readable from branches based on it and
from pull requests into it; a pull request's own entries are not visible to its base branch. Entries unused for
seven days are evicted (a restore counts as use). The weekly scheduled run keeps the default branch's entry alive
once this workflow is on `master`; on `multiplatform` any push run keeps it. A fork pull request cannot write into
the base branch's scope, and a poisoned entry would fail the SHA-256 check anyway.

## 2. `fetch` with a cache folder

`fetch <list> <dir> [<cache>]`, per line, after the existing format checks:

1. **Cache hit:** `<cache>/<sha256>.apk` exists → SHA-256 checked (different: the cached copy is deleted and the line
   continues as a miss; not an alarm, as the cache is ours). Then upstream is **probed** without downloading: the
   `index.pb` of the pinned commit (fetched once per commit, as now) and the APK's first byte
   (`curl -sSL -r 0-0`, not a HEAD request: a release asset redirects to a signed address that may refuse HEAD; 200
   and 206 both count as present).
   - both answer: nothing to say;
   - 404 for either: `::warning::<package>: upstream file gone, tested from cache; re-pin when convenient (<URL or
     commit>)` and a line in `$GITHUB_STEP_SUMMARY`; the line passes;
   - no answer / 5xx: `::notice::` that upstream could not be checked; the line passes (the file is verified).
2. **Cache miss:** today's path unchanged (`PINNED FILE GONE` exit 3, `HASH MISMATCH` exit 4, other errors exit 1);
   on success the file is also copied to `<cache>/<sha256>.apk`.
3. Files in `<cache>` that no list line names are deleted before the save, so the entry holds only current pins.
4. Without a third argument `fetch` behaves exactly as today (local use, `pin`, the existing tests).

New test cases in `desktop_test_extensions_test.sh` (curl is already stubbed): hit with upstream present (no warning,
no download), hit with the APK 404 (warning, pass), hit with `index.pb` 404 (warning, pass), hit with a corrupted
cached file (treated as a miss and re-downloaded), miss + gone (exit 3), miss + mismatch (exit 4), miss + success
(file copied to the cache), stale cache file removed.

## 3. The signing-certificate check

**Where the expected digest is recorded:** in `.github/desktop-test-extensions.txt`, one non-comment line before the
pins: `signer 9add655a78e96c4ec7a53ef89dccb557cb5d767489fac5e785d671a5a75d4da2` (the SHA-256 of the DER certificate,
`CN=AntsyLich, O=WorkshopOfAntsyLich`, as `REVIEW_STEP_REPIN_93F0.md` found for every pinned APK). It is the same
value as the Keiyoushi fingerprint in `domain/.../ExtensionStore.kt`; `desktop_test_extensions_test.sh` greps both
files and fails if they differ, so a key change upstream must be made in both places, deliberately. A per-pin
column would allow other signers later but nothing needs it now (**open question 2**).

**How it is computed, the same on all four runners:** by the packaged app, not by a runner tool. The desktop
extension runtime already verifies APK signatures (`ApkSignatures`, v1/v2/v3/v3.1: signer signature and content
digests verified, certificate SHA-256 in `ApkSignatureResult.Signed.sha256`), the same code that decides trust in
the app. The self-test gets a new option `--self-test-signer=<sha256>`; for each APK it reads the signatures before
converting or loading anything and fails the APK's check unless the result is `Signed` with exactly that digest
(`Unsigned`, `Invalid` or another signer: `FAIL <apk>: signer <digest>, expected <digest>`). The workflow passes the
`signer` value read from the list. Why not in the shell script: `apksigner` needs the Android build tools and a JDK
on each runner (present on the hosted images, but a fourth moving part and `.bat` on Windows); `openssl` on the
v1 `META-INF/*.RSA` works only if the APKs carry a v1 signature (the review saw the v2 scheme; not checked whether v1
is there too) and verifies nothing about the v2 signature; a hand-written parser in the script would
extract the certificate without verifying it. The self-test's code is in the app's runtime, already tested
(`ApkSignaturesTest`), and runs identically everywhere.

For **`pin`** (run locally by whoever re-pins, nothing loaded), the script deletes what it downloads, so the reviewer runs `fetch` into a
scratch folder after `pin`, and `CI_TEST_RELEASE.md` gives the local check
`apksigner verify --print-certs <apk>` (Android build tools) as the reviewer's step; the CI run of the re-pin commit
then proves it on all four runners.

This touches `desktopApp/.../selftest/DesktopSelfTest.kt` and `Main.kt` (option parsing): check `.git/forge/OWNERS.md`
before editing, as `Main.kt` is shared (**open question 3**).

## 4. Re-pin steps for `CI_TEST_RELEASE.md` (to replace "Re-pinning" in "A pin can vanish upstream")

Add rows to the message table: `upstream file gone, tested from cache; re-pin when convenient` (warning, the job
passes: maintenance, not urgent, before the entry expires after seven days without runs) and the self-test's
`signer …, expected …` (alarm: a different signer, never re-pin past it without finding out why). Then:

1. `bash .github/scripts/desktop_test_extensions.sh pin .github/desktop-test-extensions.txt` → new lines for the
   repo branch's head (unchanged).
2. Replace a removed extension as described today.
3. `fetch` into a scratch folder; `apksigner verify --print-certs` on each new APK: the certificate SHA-256 must equal
   the list's `signer` line. Same signer and only the hashes changed: routine. Another signer: stop, ask.
4. Commit the list (only the pin lines change), push, and let `extension-check` run: the self-test checks the signer
   on all four runners and the new cache entry is saved by the first green run.
5. Nothing to clean: the old entry is evicted after seven days unused.

## Order of the work

1. `desktop_test_extensions.sh` (cache folder, probe, warning) and its tests; `pr-check` runs them.
2. The `signer` line and the list parser accepting it; the test comparing it with `ExtensionStore.kt`.
3. The self-test option and its unit test (an APK fixture signed with the test key and one with another key, from
   `TestSigning`).
4. The workflow: digest step, restore, `fetch` with the cache folder, save, self-test with `--self-test-signer`, in
   one commit, so the workflow is never half-changed.
5. `CI_TEST_RELEASE.md`.
6. One CI run: the first run saves (miss on all four, or three misses and a cross-OS hit); a second run must show
   hits on all four, Windows included. To prove the "gone" path without waiting for Keiyoushi, the script test
   covers it; a CI proof would need a deliberately broken URL on a branch (ask first).

## Open questions

1. One cache entry keyed by the set of pin hashes (with a prefix fallback) instead of one entry per pin, as
   explained in section 1: acceptable?
2. One `signer` line for the whole list, or a per-pin signer column?
3. The self-test option needs `Main.kt` / `DesktopSelfTest.kt`: who owns them for this change?
