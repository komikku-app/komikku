Status: Test and release engineer — done: ANSWER 036 conditions 1–3 in the pin script with tests (`68d10dbc8d`), the workflow's cache steps in one commit (`6c2fb74b84`), CI_TEST_RELEASE.md re-pin steps and expiry, review Info 4 in the plan (`29a3246c71`) — left: wiring `--self-test-signer` into the workflow (the Desktop engineer's option is not committed yet), the CI run (PLAN_CACHED_PINS.md step 6; not triggered) UPDATE: the workflow passes --self-test-signer since 73a5b41559.

# Cached real-extension pins, step 2 (workflow, conditions of ANSWER 036)

Follows `PLAN_CACHED_PINS.md` (steps 4 and 5 of its order) and `REVIEW_STEP_CACHED_PINS_1.md`.

## The script (`68d10dbc8d`)

- **Condition 1, save only verified files.** `prune_cache` runs after every line passed and leaves in the cache folder
  only `<sha256>.apk` files a list line names, each hashed again; everything else (an old pin's file, a folder under a
  pin's name, hidden files, stray folders) is removed. A failed `fetch` (exit 1 / 3 / 4) returns before the prune,
  and the workflow saves only after `fetch` succeeded, so a failed run saves nothing. A folder found under a pin's
  name before the line is handled is removed and the line goes on as a miss.
- **Condition 2, prune on save.** The prune does not depend on how the entry was restored, so an entry restored by
  the key prefix loses the old pins' files before it is saved under the new key.
- **Condition 3, the gone pin survives a re-pin of another one.** New test cases (`re-pin: …`): pins A and B fill
  the cache; A then answers 404 upstream and B is re-pinned to a new APK; with the old folder (what the prefix
  restores) A comes from the cache with the warning, B is downloaded, and the folder to save holds exactly A and the
  new B; the next run (exact hit) takes both from the cache. Also: a re-pin to a file already gone fails with exit 3
  and leaves the restored folder unchanged.
- **Review Info 5.** `check_cache_folder` refuses a cache folder that is the fetch folder, holds it or lies inside it
  (compared as physical paths, `pwd -P`), before anything is downloaded or deleted; a folder it created for the check
  is removed again. Tested for all three, and that the fetch folder is left as it was.
- **Test stub.** `curl` now answers per URL: `GONE_APK` makes one APK answer 404, a second pin's body is its own, and
  `INDEX_EXTRA` adds URLs to the index. The stub must not read `$apk`: inside `fetch` that name is `fetch`'s local
  (bash's dynamic scope), which first made every APK look like the sample.
- The signer-line parser is the Desktop engineer's (`5d27ec778b`) and was not touched.

**Ran:** `bash .github/scripts/desktop_test_extensions_test.sh` → 46 `ok`, "all checks passed" (bash 5.3), and the same
with `/bin/bash` 3.2. No network run (step 1 had one against the real pins). Spotless does not cover `.github/` or
`docs/` (`PluginSpotless.kt` targets `src/**/*.kt`, `*.kts`, `src/**/*.xml`), so `spotlessCheck` is not relevant to this
step; `git diff --check` was clean.

## The workflow (`6c2fb74b84`, one commit)

`extension-check`, after "Get the pinned extension list", all before the self-test, which stays the last step:

1. **Key of the pinned extensions' cache** (`id: pin_key`): the list without comments and `\r`, the third column of
   four-field lines (the pins; the `signer` line has two), sorted with `LC_ALL=C`, SHA-256 (`sha256sum` or
   `shasum -a 256`) → `real-extensions-v1-<digest>`. For today's list: `real-extensions-v1-0731dc55…2337d`.
2. **Restore** `actions/cache/restore@55cc8345863c7cc4c66a329aec7e433d2d1c52a9` (v6.1.0; the tag commit checked
   again through the API on 2026-12-11, and `enableCrossOsArchive` is an input of both `restore/action.yml` and
   `save/action.yml`; neither has a post step), `path: real-extension-cache` (relative), `restore-keys:
   real-extensions-v1-`, `enableCrossOsArchive: true`.
3. **Fetch** (`timeout-minutes: 5`): `fetch <list> self-test-extensions real-extension-cache`.
4. **Save** `actions/cache/save@55cc83…` (v6.1.0), same path, key and `enableCrossOsArchive`, only when the restore was
   not an exact hit; runs only after a successful fetch (default `success()`).
5. The self-test step no longer fetches; it uses `self-test-extensions`.

Containment (ANSWER 010) holds: the two cache actions run before any extension code, and no step runs after the
self-test. When four runners save the same key at once, the first should win and the others only log a warning that
the key is being created or exists (how `actions/cache/save` treats a taken key; not read in v6.1.0's code, to be
confirmed by the first run).

## CI_TEST_RELEASE.md and the plan (`29a3246c71`)

"A pin can vanish upstream" now describes the cache, adds the message rows (upstream gone from cache, upstream not
checked, the self-test's signer mismatch, the folder refusal), the seven-day expiry (after a quiet week a lost pin
fails as `PINNED FILE GONE`; re-pin; no keep-alive job) and five re-pin steps with the `apksigner` signer check.
PLAN_CACHED_PINS.md section 2: the probe asks for the first byte, not HEAD (review Info 4).

## Open

1. **`--self-test-signer` is not in the workflow.** The Desktop engineer's option takes the list file
   (`--self-test-signer=<list>`) and is in their uncommitted `DesktopSelfTest.kt` / `Main.kt`. Wiring it before that
   lands would break the self-test, so it is a one-line follow-up in the self-test step
   (`"--self-test-signer=.github/desktop-test-extensions.txt"`) once their commit is in. The plan wanted it in the same
   commit as the cache steps; Forge to decide whether that one line may come separately.
2. **The CI run** (plan step 6) was not triggered: the first run should save (or show a cross-OS hit on Windows), a
   second must show "Cache restored from key" on all four runners, Windows included. If Windows misses an entry saved
   elsewhere, the fallback is `runner.os` in the key.
