Status: Reviewer — done: review of `5d27ec778b..HEAD` (`68d10dbc8d`, `6c2fb74b84`, `29a3246c71`, `02db42d91f`, `6d8df54207`, `7ca48b939d`, `73a5b41559`) against ANSWER 036 and INSTRUCTION 034 — verdict: approve (no High or Medium finding; two Low to fix when convenient; ANSWER 036 condition 5 still needs the CI run) — left: nothing for the Reviewer

# Review: cached real-extension pins, step 2, and the signer check

Scope: the pin script and its test (`.github/scripts/desktop_test_extensions.sh`, `_test.sh`), the `signer` line of
`.github/desktop-test-extensions.txt` (added in `5d27ec778b`, read here as the input of this range), the self-test's
`--self-test-signer` (`DesktopSelfTest.kt`, `Main.kt`, `DesktopSelfTestTest.kt`), the cache steps and the signer flag
in `extension-check` of `build_desktop.yml`, `CI_TEST_RELEASE.md`, `PLAN_CACHED_PINS.md`, `STEP_CACHED_PINS_2.md`,
`STEP_SIGNER_LINE.md`. Checked against `ATLAS_INSTRUCTIONS.md` INSTRUCTION 034 and ANSWER 036 and
`PLAN_CACHED_PINS.md`.

## What was run

- `bash .github/scripts/desktop_test_extensions_test.sh`: 46 checks `ok`, "all checks passed", exit 0, among them the
  re-pin case of condition 3 (five `re-pin:` checks), the cache-folder refusals, the stray-file pruning and the check
  that the list's `signer` equals `REPO_SIGNATURE` in `ExtensionStore.kt`.
- `.git/forge/gradlew-locked reviewer :desktopApp:test --tests "app.komikku.desktop.selftest.DesktopSelfTestTest" --rerun --max-workers=2`
  (JDK 21 through the wrapper): BUILD SUCCESSFUL, 13 tests, 0 failures, 0 skipped.
- `gh api` on `actions/cache`: tag `v6.1.0` is commit `55cc8345863c7cc4c66a329aec7e433d2d1c52a9`; at that commit
  `restore/action.yml` and `save/action.yml` both run `node24` with `main:` only (no `post:`), and both declare
  `enableCrossOsArchive`.
- `git diff --check 5d27ec778b..HEAD`: clean. No commit in the range carries a `Co-authored-by` line. No secret,
  token, personal address or private path in the diff.

## ANSWER 036, condition by condition

1. **Save only verified files — met.** A cached copy is used only after `sha256` equals the list's hash; another hash
   is deleted and downloaded again (a notice, as planned). A download with another hash exits 4 before anything is
   copied to the cache. After every line passed, `prune_cache` re-hashes each remaining file and removes anything that
   is not a named `<sha256>.apk` with that SHA-256 (also folders and dot files). The save step is the next step after
   `fetch` and has the implicit `success()`, so a failed `fetch` saves nothing; the self-test (the extension code)
   comes after it.
2. **Prune on save — met**, and more than asked: pruning runs on every cached run, not only after a prefix restore.
   Tested ("files of old pins are removed", "a folder under a pin's name, stray files and folders are removed").
3. **Gone pin survives a re-pin of another — met, as a script test.** `re-pin:` A gone upstream and only in the
   restored entry, B re-pinned: the run passes with the warning, B is downloaded, the folder to save holds A and the new
   B (not the old B), and the next exact-hit run still has A. A failed run (a new pin already gone) leaves the restored
   folder unchanged. The workflow side matches: a re-pin changes the key, `restore-keys: real-extensions-v1-` restores
   the newest older entry, `cache-hit` is not `true` for a prefix match, so the save runs.
4. **Expiry — met.** `CI_TEST_RELEASE.md` "Expiry" says an entry unused for seven days is evicted, that after a quiet
   week a gone pin fails as `PINNED FILE GONE` and to re-pin then; no keep-alive job was added (the weekly `schedule`
   trigger is the workflow's existing one, not new machinery). The five re-pin steps are there, with the signer check.
5. **Cross-system sharing — built as proposed, not yet proven.** One key without the OS, a relative `path`,
   `enableCrossOsArchive: true` on both restore and save on all four runners. The digest step is the same on every
   system (`sed` drops comments, `tr -d '\r'`, `awk 'NF == 4'` takes only pin lines, `LC_ALL=C sort`, `sha256sum` or
   `shasum -a 256`, first field), so all four compute the same key. Proof is the CI run, which has not happened
   (Info 4).

## The other points asked

- **Containment.** Order in `extension-check`: download artifact → unpack → list through the API → key (`run`) →
  `actions/cache/restore` → `fetch` (`run`) → `actions/cache/save` → self-test (`run`, the last step). No action step
  after the extension code; neither cache sub-action has a post step (checked at the pinned commit). The job comment
  above it says so. A poisoned entry (from any scope this run can read) cannot get past the SHA-256 check against the
  list fetched at `$GITHUB_SHA`.
- **Action pins.** Both cache actions are pinned to the full commit of `v6.1.0`, verified above.
- **Self-test fails, never skips.** `--self-test-signer` alone gives `""` and the check fails ("needs the list file");
  a missing file, no `signer` line, two lines, uppercase, short or extra fields all fail the `SIGNER_CHECK` check, and
  with it the run (`main` returns 1). The check's detail prints both fingerprints ("list …, ExtensionStore …"), the
  per-APK failure prints both ("signer …, expected …"). Each APK's signature is read with the app's own `ApkSignatures`
  (verifies, not only extracts) before `ensureAppGraph` and conversion. `Signed` with more than one certificate fails
  (`== listOf(signer)`).
- **The flag path from the step's cwd.** All `run` steps of the job use the default working directory (the
  workspace; no `working-directory` in the job), the list is written there by "Get the pinned extension list" as
  `.github/desktop-test-extensions.txt`, and the self-test step passes that relative path, exactly like the
  `--self-test=self-test-report.txt` and `--self-test-extensions=self-test-extensions` paths that earlier green runs
  proved on all four launchers (no `user.dir` override in `desktopApp/build.gradle.kts` or the packaging). Forward
  slashes are fine for `java.io.File` on Windows, and Git Bash does not rewrite a relative path. `--self-test-signer=…`
  does not match `--self-test=` in `isRequested`/`reportFile`, so the report path is unaffected; `StartArguments`
  passes it through as a flag.
- **Secrets and private paths.** None.

## Findings

### Low 1 — docs still say the signer flag is not wired in

`73a5b41559` wired `--self-test-signer` into the workflow, but:
- `CI_TEST_RELEASE.md`, message table: the row reads "`signer …, expected …` (self-test, once `--self-test-signer` is
  wired in)";
- `STEP_CACHED_PINS_2.md`: the status line ("left: wiring `--self-test-signer` into the workflow") and "Open" item 1;
- `STEP_SIGNER_LINE.md`: the status line ("left: wiring the option into `extension-check`").
Drop the "once … wired in" and update the two status lines and "Open" 1 (done in `73a5b41559`).

### Low 2 — the "missing signer line fails the whole run" test proves only the exit code

`a missing signer line fails the whole run` asserts `DesktopSelfTest.main(report = null, signerList = …) shouldBe 1`.
Any other failing base check would also give 1 (today they pass: the same class asserts `main(report) shouldBe 0`, so
the test is right now, but it would stay green if the signer check stopped failing and something else broke). Also,
the path through `main` that hands the parsed signer to `extensionChecks` (`signerList` → `parseSigner` →
`extensionChecks(it, signer)`) is not covered; the unit tests call `extensionChecks` and `signerCheck` directly.
Suggested: write a report file and assert it has `FAIL extension signer` with "no 'signer"; add one `main` call with a
sound list (signer = the fixture's) and the fixture in an extensions folder, expecting 0 and "signed by" in the report,
and one with another signer expecting 1.

### Info 3 — an unreadable signer line still lets the extensions load unchecked

When the list's `signer` line is missing or malformed, `main` sets `signer = null` and still runs the extension checks
without the per-APK signer check, so the extension code runs although its signer was never compared. The run fails
anyway (the signer check fails), and the files are SHA-256-pinned, so nothing unknown runs; but a check that is meant to
gate loading could simply not load: when `--self-test-signer` is given and the line cannot be read, make each extension
check fail with "signer unknown" instead of loading it. Not required by ANSWER 036.

### Info 4 — condition 5 waits for the CI run; expect "unable to reserve" warnings on the first one

Plan step 6 was not run. On the first run all four runners miss and race to save the same key; one wins and the save
action of the others ends with a warning that the cache is being created by another job (the step does not fail).
Worth one line in `CI_TEST_RELEASE.md` so that these annotations are not read as a pin problem. Note too that the cache
version includes the compression method, so a Windows runner that saved with another one would get an entry of its
own under the same key rather than nothing; the "system in the key" fallback may never be needed. The second run must
show "Cache restored from key" on all four runners, Windows included.

### Info 5 — `prune_cache` misses names starting with `..`

The glob `"$1"/* "$1"/.[!.]*` does not match a name like `..x`, which would then be saved. Only the restore and this
script write into the folder, so it cannot happen in practice; `shopt -s dotglob nullglob` (or `find -mindepth 1
-maxdepth 1`) would make "only named, verified files are saved" hold without exceptions.

### Info 6 — pre-existing: the runtime token is in the runner's worker process for the whole job

The containment rule (ANSWER 010) rests on "no action step after the extension code, so its runtime token cannot be
read". The job's runtime token is however held by the runner's worker process for the whole job, and on hosted Linux
runners a step has passwordless `sudo`, so code running in the self-test step could in principle read it from that
process's memory and write cache entries in this run's scope. Not introduced or widened by this change (the cache
entry it saves is verified before the extension code, and the extension files are SHA-256-pinned third-party files),
so not a finding against this step; recorded for Forge to decide whether the Architect should hear it. A poisoned
`real-extensions-v1-` entry would still fail the SHA-256 check; the exposure is to other cache keys of the same scope.

### Info 7 — small consistency points

- `signerList` takes the last `--self-test-signer` (`lastOrNull`), the other self-test options the first.
- The workflow comment above `extension-check` opens a second `# KMK -->` inside the block that is already open from
  "M3:"; harmless (nesting is allowed), only redundant.

## Verdict

**Approve.** All five conditions of ANSWER 036 are met in code, docs and tests, with condition 5 built as agreed and
waiting for its proof in the first two CI runs. The containment rule holds (no action after the extension code, no post
step in the pinned cache actions, only verified files saved), the action pins are the verified `v6.1.0` commit, the key
is the same on all four systems, the self-test fails rather than skips on a missing or malformed `signer` line and prints
both fingerprints, and the flag's relative path resolves from the step's working directory like the two paths already
proven. Fix Low 1 (stale docs) and preferably Low 2 (test strength) when convenient; neither blocks the CI run.
