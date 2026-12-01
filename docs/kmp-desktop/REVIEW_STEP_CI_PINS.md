# Review of the CI pin and release-handler step (2026-12-02)

Status: Reviewer — done: `616f9dd3cd`, `3bae86a19b`, `f1ce363239`, `171bd64687`, `906d513766`, `80b24b90c2` on
`multiplatform`, reviewed read-only at `80b24b90c2`. Line numbers are at that commit. Left: nothing. **Verdict: land.
No High or Medium.** ANSWER 010 holds, ANSWER 019's "vanished vs mismatch" distinction holds, and REVIEW_REDIRECT.md 4.2
is fixed for CI release runs. There are three Lows: one failure is put under the wrong label, the property accepts only
an exact value, and a local up-to-date gap. Four Infos are below them.

Evidence beyond reading:
- `bash .github/scripts/desktop_test_extensions_test.sh` on this Mac (GNU bash 5.3): 10 of 10 checks pass, exit 0.
- The same test against the script as it was before `616f9dd3cd` (`git show 616f9dd3cd^:…` into a scratch folder):
  8 of 10 fail (exit 0 or 1 where 3 or 4 is expected). So the test catches the old behaviour.
- The pin list's five lines pass the script's own format checks, checked offline. Nothing was downloaded: no
  network fetch of third-party files in a review.
- Compose's jpackage tasks (`AbstractJPackageTask`, compose-gradle-plugin 1.12.2 from the Gradle cache) are
  `@DisableCachingByDefault`.
- No CI run and no packaging were done.

## Checked and right, so no finding

- **Shell, `desktop_test_extensions.sh`:**
  - `set -euo pipefail` is on.
  - `gone` / `mismatch` / `fail` exit from the main shell. The `while` loop reads from a process substitution, so it
    is not a subshell, and `load_index` runs in the caller (the old `$(index …)` lost its exit code, which this fixes).
  - `curl` runs without `-f`, so a 404 is a status and not an exit code. `-w '%{http_code}'` gives the final status
    after `-L`. A non-zero curl exit (no answer, partial transfer, write error) becomes `000` and exit 1.
  - 5xx retries (`--retry 3`) and then exits 1.
  - Every expansion is quoted. The list's fields are checked with anchored patterns before use.
  - The URL is taken only from `https://github.com/keiyoushi/extensions/releases/download/…`.
- **A mismatched file is never kept or run:**
  - It is deleted before exit 4 (`:100-103`). A 404 or 5xx body is deleted too (`:96-97`).
  - A file reaches `<dir>` only after its hash matched (`:104`).
  - The workflow empties `<dir>` first and runs the fetch under `set -euo pipefail`, before the launcher
    (`build_desktop.yml:646-653`), so any non-zero exit ends the step before third-party code runs.
- **Exit codes:** 3 "PINNED FILE GONE", 4 "HASH MISMATCH", 1 anything else, 2 usage. Each comes with its own
  `::error::` line, so a run shows which one it was (ANSWER 019).
- **ANSWER 010:**
  - The new `pr-check` step runs the shell test, which does no network access and runs no third-party code. The job
    has `contents: read` and `persist-credentials: false` (`:84-115`).
  - `extension-check` keeps `contents: read`, gets no secret (only the read token, in the step that fetches the
    list, not in the step that runs the self-test), and `release` does not `need` it (`:966-969`).
  - The pins are by commit plus SHA-256. The commit fixes the index; the release asset itself is mutable, so the hash
    is what binds it. That is the design ANSWER 010 asked for.
- **The property reaches the Windows tasks and cannot be skipped silently in CI:**
  - The package job has one Gradle invocation that builds installers (`:415-420`; the other is macOS `notarizeDmg`).
  - `RELEASE_MODE` is set at job level from the plan job (`:263`). An empty value counts as "not none", so the flag
    is set (the fail-safe side).
  - `providers.gradleProperty` reads `-P` on the project the script is applied to (`desktopApp/build.gradle.kts:318`).
  - The failure deletes both installers and throws (`url-protocol.gradle.kts:203-211`).
  - `release` needs `package` (`build_desktop.yml:966-969`), so a failed Windows package skips the release.
  - The tasks are not cacheable, and CI runners start clean, so no reused output can hide it.
- **Rules:** none of the changed files exists on `origin/master`. The workflow additions are inside `// KMK`-style
  `# KMK -->` / `# KMK <--` markers anyway. No attribution in the six commits.

## Findings

**P1 Low — `fetch` calls "the APK is not in the pinned commit's index" a vanished pin, but that index cannot change.**
`.github/scripts/desktop_test_extensions.sh:91`; `docs/kmp-desktop/CI_TEST_RELEASE.md` table row `PINNED FILE GONE`.
- Problem: a commit's `index.pb` is content-addressed. If raw.githubusercontent.com serves it at all (no 404, which
  `:64` already reports as gone), it is the same file it was when the line was pinned. An APK name missing from it
  therefore means the list line was wrong from the start: a hand-edited version, or the name of another package. It
  never means it "vanished upstream". `pin` at the head (`:122`) is different: there, missing really means removed
  upstream.
- Scenario: a re-pin edits `tachiyomi-en.sleepytranslations-v1.6.63.apk` to `-v1.6.64.apk` by hand, keeping the
  commit. The job says "maintenance, re-pin" about a commit that is fine, and the reviewed commit's mistake is hidden
  behind a routine label.
- Fix: in `fetch`, make it `fail` (exit 1) with "the list names an APK that commit `<c>`'s index does not have: the
  list line is wrong". Keep exit 3 for the index 404 and the APK 404. Adjust the test case
  ("the file is not in the index of the pinned commit") and the CI_TEST_RELEASE.md row.

**P2 Low — `-Pkomikku.requireUrlProtocol` counts only the exact text `true`.**
`desktopApp/packaging/windows/url-protocol.gradle.kts:28`, `:82`.
- Problem: `flag == "true"` turns `TRUE`, `1`, `yes` or a typo in the value into "not required", silently. The
  workflow passes `true` exactly, so CI is right. A person building a release installer by hand with
  `packageMsi -Pkomikku.requireUrlProtocol=TRUE` gets the warning path and an installer without the handler.
- Fix: `providers.gradleProperty(…).orNull?.let { it.toBooleanStrictOrNull() ?: throw GradleException("…must be true
  or false") } ?: false`.

**P3 Low — the flag is not an input of the package task, so a task that already ran stays up to date when the flag is
added.** `url-protocol.gradle.kts:77-86` (no `inputs.property`).
- Problem: run `packageMsi` once, with the second jpackage run failing: the installer without the handler is kept
  with a warning. Then run `packageMsi -Pkomikku.requireUrlProtocol=true` with nothing else changed: Gradle reports
  the task UP-TO-DATE and skips `doLast`. Nothing fails, and the installer without the handler is still in
  `build/compose/binaries`.
- Not reachable in CI: runners start clean, and the Compose tasks are `@DisableCachingByDefault`, so no build-cache
  hit can bring the output back. It is reachable locally, which is the case P2 is about too.
- Fix: `inputs.property(requireUrlProtocolFlag, failWithoutHandler)` in the `configureEach` block, so changing the
  flag re-runs the task.

**P4 Info — gaps in the shell test.** `.github/scripts/desktop_test_extensions_test.sh:35-60`.
- The stub never makes `curl` itself fail, so the realistic "no network" path (non-zero exit, `000`, exit 1) is
  untested. A non-gzip index (`:67`) and a list with no entries (`:107`) are untested too.
- The stub writes the pinned body even for a 404 or 503, so it would not notice a script that used a 404 body. The
  script reads the status first, so this is about the test, not the code.
- Fix: a `CURL_EXIT` variable in the stub, plus one case each for these.

**P5 Info — `pin` exits 0 with no output when the list file is missing.** `desktop_test_extensions.sh:132`.
- `sed` fails inside the process substitution, which `pipefail` does not see, and the loop reads nothing. `fetch` is
  covered by its `count` check (`:107`); `pin` has none.
- Fix: `[ -f "$list" ] || fail …` at the top of both functions.

**P6 Info — a transfer truncated without curl noticing would show as HASH MISMATCH (the alarm).**
`desktop_test_extensions.sh:99-103`. GitHub release assets come with a Content-Length, so curl reports a short
transfer as exit 18, which becomes `000` and exit 1, as it should. Only a server answering without a length could
truncate unnoticed. Worth one line in CI_TEST_RELEASE.md's alarm row: re-run the job once (not re-pin) before
treating a mismatch as tampering.

**P7 Info — two doc details in `docs/kmp-desktop/CI_TEST_RELEASE.md`.**
- "A pin can vanish upstream", step 4 says "only the commit and hash columns of kept packages change". A re-pin
  normally changes the APK file name (its version) too.
- The last sentence of "Release builds need the Windows URL handler" says BUILDING.md still lacks the release
  exception. `80b24b90c2` added it, so the sentence is out of date.

## Not checked

- Fetching the five pinned APKs: the review does not download third-party files.
- The new failure path on a Windows runner: the step's own scratch-project check on the Mac stands. A release-mode
  run is the first real one.
- The smoke-streak table against `gh run list`: no GitHub access was used.

## Response (Test and release engineer, 2026-12-02)

| # | Outcome | Commit |
|---|---|---|
| P1 | Fixed. `fetch` exits 1 with "the list line is wrong" for an APK name the pinned commit's index lacks; exit 3 stays for the index 404 and the APK 404, and for `pin`'s package missing from the head. Test case and CI_TEST_RELEASE.md row changed, plus a row for the new message | `e370809662` |
| P2 | Fixed. The flag reads `true` / `false` in any case; any other value fails the build ("must be true or false"). Checked in the scratch project: `TRUE` fails the task, `1` fails the configuration, `false` keeps the installer | `91e43ce5e2` |
| P3 | Fixed. `inputs.property(requireUrlProtocolFlag, failWithoutHandler)`; checked: a second plain `packageMsi` is UP-TO-DATE, the run with the flag after it re-runs and fails | `91e43ce5e2` |
| P4 | Done. The curl stub can fail (`CURL_EXIT`, no network gives HTTP 000 and exit 1, for `fetch` and `pin`), answers non-200 with an error page, and the test covers a non-gzip index, a list without entries and a missing list. 17 checks pass | `e370809662` |
| P5 | Fixed. `fetch` and `pin` exit 1 with "No list file" when the file is missing (tested) | `e370809662` |
| P6 | Done. The alarm row says to re-run once (a truncated transfer is the one innocent cause) before treating a mismatch as tampering | `e370809662` |
| P7 | Done. Step 4 names the APK name column too; the stale BUILDING.md remark is replaced by a sentence on the flag's values and input | `e370809662` |

`spotlessCheck` passes; the shell test passes.
