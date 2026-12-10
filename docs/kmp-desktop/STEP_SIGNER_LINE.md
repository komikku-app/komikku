Status: Desktop engineer — done: the `signer` line in the pinned list, the pin script's parser and its test, the UPDATE: the workflow passes --self-test-signer since 73a5b41559.
packaged self-test's `--self-test-signer=<list file>` with unit tests — left: wiring the option into
`extension-check` in `build_desktop.yml` (Test and release engineer's workflow step), one CI run

# Step: the signer line and `--self-test-signer` (PLAN_CACHED_PINS.md steps 2 and 3, ANSWER 036)

## The list and the script

- `.github/desktop-test-extensions.txt` has one non-comment line before the pins:
  `signer 9add655a78e96c4ec7a53ef89dccb557cb5d767489fac5e785d671a5a75d4da2`, the SHA-256 of Keiyoushi's signing
  certificate, equal to `REPO_SIGNATURE` in `domain/src/main/java/mihon/domain/extension/model/ExtensionStore.kt`.
- `desktop_test_extensions.sh`:
  - `fetch` accepts the line once, in the form `signer <64 lowercase hex digits>`; anything else fails with exit 1
    ("the signer line must be …", "more than one signer line") before a download. It is not counted as a pin.
  - `pin` skips it: a re-pin prints only pin lines, and the signer line stays as it is.
  - The script checks only the line's form; the certificate check itself is the packaged app's.
- `desktop_test_extensions_test.sh`, 9 new cases (37 in all, pass on bash 3.2 and 5): the line accepted and not a pin,
  `pin` skips it, four malformed forms (no value, upper case, 63 digits, an extra field), two signer lines, a list with
  only a signer line. Plus one check that the real list's signer line equals `REPO_SIGNATURE` in `ExtensionStore.kt`.

## The self-test option

`Komikku --self-test --self-test-extensions=<folder> --self-test-signer=<list file>`
(`desktopApp/.../selftest/DesktopSelfTest.kt`; `Main.kt` only passes the flags on, its doc comment names the option).

- **Check `extension signer`:** reads the list's signer line, prints `list <sha256>, ExtensionStore <sha256>` and
  fails when they differ, naming both. It fails, never skips, when:
  - the option has no file (`--self-test-signer` or `--self-test-signer=`);
  - the file does not exist;
  - the line is missing, appears twice, or is malformed.
- **Each extension check, with a sound signer line:** before the APK is converted or loaded, the app's own
  `ApkSignatures.read` must report `Signed` by exactly that one certificate. Otherwise the check fails with
  `signer <found>, expected <listed>`, `unsigned, …` or `invalid signature (…), …`. A passing check's detail starts
  with `signed by <sha256>; `.
- **When the signer line is not sound,** the extension checks run without the certificate check. The signer check
  already fails the run (exit 1, `SELF-TEST FAILED`).

**Tests:** `DesktopSelfTestTest`, 5 new, 13 in all, pass:
- option and line parsing;
- the check's detail and its failures;
- the repository's real list against `REPO_SIGNATURE`;
- an APK signed by another test key, an unsigned one, and the bundled fixture through `extensionChecks`;
- a list without the line making `main` return 1.

## For the workflow (not done here)

The self-test step of `extension-check` should add `--self-test-signer=<the list file it already fetched>`. The option
takes the **list file**, not the digest the plan's section 3 proposed: the task asked the self-test to read the line
itself, so a missing line fails in the app. The rows of `CI_TEST_RELEASE.md` match the messages above.

## Gates run

- `.git/forge/gradlew-locked desktop-engineer :desktopApp:spotlessApply`, then `:desktopApp:spotlessCheck`: pass.
- `.git/forge/gradlew-locked desktop-engineer :desktopApp:test --tests 'app.komikku.desktop.selftest.DesktopSelfTestTest'`:
  13 of 13 pass.
- `bash .github/scripts/desktop_test_extensions_test.sh` (bash 3.2 and 5): all checks pass. The run used the committed
  script, isolated from the Test and release engineer's uncommitted edits at that time.
