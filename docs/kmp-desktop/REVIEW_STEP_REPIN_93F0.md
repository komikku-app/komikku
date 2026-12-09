# Review: re-pin of the real test extensions to Keiyoushi `93f0e7273d` (`00cf18dd7d`)

Status: Reviewer — done: signer, content and upstream checks of the five re-pinned APKs — left: nothing.

**Verdict: approve.** The new hashes come from a full rebuild of the Keiyoushi repo, signed with the same key as the old
APKs, with an identical manifest and only shared core code changed. Two Lows: the commit message and the pin file
explain the 404 wrongly.

## Evidence

- **Signer:** `apksigner verify --print-certs` gives the same certificate for all five new APKs (`CN=AntsyLich,
  O=WorkshopOfAntsyLich`, SHA-256 `9add655a78e96c4ec7a53ef89dccb557cb5d767489fac5e785d671a5a75d4da2`, v2 scheme).
  The same certificate signs the old Kagane v1.6.42, MangaDex v1.6.5 and Weeb Central v1.6.27 APKs found in the
  workspace scratch folder (their SHA-256s equal the old pins), and the old Hiperdex APK. It is also the Keiyoushi
  fingerprint the app itself trusts (`ExtensionStore.kt`).
- **Content, old vs new** (Kagane v1.6.42 and Weeb Central v1.6.27; the old Shonen Jump+ and Sleepy Translations APKs
  were not found locally):
  - every APK entry except `classes.dex` has the same CRC, so the manifest (versionCode 106042 for Kagane), resources
    and icons are unchanged;
  - `classes.dex`: no class removed; both APKs gained exactly 16 R8-renamed classes, and the same new strings
    (`MangasPage(mangas=`, `UpdateStrategy`, `HttpException`, `okhttp3.Callback`, coroutine helpers);
  - no new URL or host string in either APK, and no app-namespace class (`eu.kanade.tachiyomi.source.*`) defined inside them.

  This matches shared code compiled into every extension, not a change to one source.
- **Upstream:** the repo branch was **not** rewritten. `5240c2579e` still exists and is an ancestor of `93f0e7273d`
  (GitHub compare: 12 commits ahead, 0 behind, all "Update extensions repo"; only `index.*` and `release-assets.json`
  changed). The 404 came from the release assets:
  - the old index points at the releases `b4f9106-0..3`, `0793b1b` and `14e2239`, which are gone;
  - the new index points about 1,720 APKs at `c838d42-0..3` (created 2026-12-06T12:44Z), so the whole repo was rebuilt
    from extensions-source `c838d42`.
  
  Between `b4f9106` and `c838d42`, extensions-source has 229 commits. They include shared-code changes compiled into
  every extension without version bumps: "use Core source models" (#21741), "Vendor extensions-lib as a stub module
  and drop libVersion" (#21746), "Trim network stubs: drop GET/POST and vendor await into core" (#21749), the Core
  WebView changes, and AGP / Gradle updates. These explain the new dex classes and strings above.

## Findings

1. **Low — the commit message gives the wrong cause.** `00cf18dd7d` says "the repo branch was rewritten again". It was
   not (see Upstream). "(the whole repo was rebuilt)" is right. Suggested wording:

   > The pinned commit 5240c2579e still resolves, but its index points at release assets Keiyoushi has since deleted
   > (HTTP 404 for every APK): the whole repo was rebuilt from extensions-source c838d42 (releases c838d42-0..3). New
   > pins from 93f0e7273d, downloaded and checked by desktop_test_extensions.sh. MangaDex moved to v1.6.6; Kagane,
   > Weeb Central, Shonen Jump+ and Sleepy Translations keep their versions with new SHA-256s: same signing
   > certificate (9add655a…), same manifest and resources, only shared core code in classes.dex changed.

   The commit is not pushed yet, so amending the message is cheap.
2. **Low — the pin file and docs describe the same wrong cause.** `.github/desktop-test-extensions.txt:10` ("The repo
   branch's history is rewritten, so a pinned commit stops resolving (404)"), `docs/kmp-desktop/CI_TEST_RELEASE.md:11`
   and the script's message at `.github/scripts/desktop_test_extensions.sh:65` ("its branch was rewritten?"). This
   time, and possibly before, the commit resolved and the release assets went away. Suggested fix: "Keiyoushi deletes
   older release assets when it rebuilds, so a pinned commit's APK links stop resolving (404) after a while".
3. **Low — the "do not re-pin blindly" check is manual.** A rebuild changes every hash at once, so the HASH MISMATCH
   alarm can only be cleared by hand, as here. Suggested hardening: have `desktop_test_extensions.sh` also check each
   downloaded APK's signing certificate against the Keiyoushi fingerprint (`9add655a…`, already in `ExtensionStore.kt`).
   A re-pin with new hashes but the same signer is then routine, and a different signer always fails.

## Not covered

The old Shonen Jump+ v1.6.3 and Sleepy Translations v1.6.63 APKs (not found locally; their signer was compared with the
other Keiyoushi APKs only). MangaDex v1.6.5 → v1.6.6 is a real version change; its code was not diffed.

Forge: the commit message was reworded as suggested and the list header now names both causes (`00cf18dd7d`).
