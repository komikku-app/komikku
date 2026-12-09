# Review: re-pin of the real test extensions to Keiyoushi `b61a260dd3` (`a6f698cd82`)

Status: Reviewer — done: signer, content and upstream checks of the re-pin, commit message and list header — left:
nothing (see "Not covered").

**Verdict: approve.** Only MangaDex changes (v1.6.6 → v1.6.7). The new APK is signed with the same Keiyoushi key as v1.6.6
and the other pins. Its manifest differs only in the version, and its code differs in 11 of 453 methods inside the
extension, with no new class, host or URL. `b61a260dd3` is the current head of the repo branch and descends from
`93f0e7273d`. The commit message gives the right cause. Two Lows (wording, re-pin churn) and one open item from the
previous re-pin review.

## Evidence

- **Signer:** `apksigner verify --print-certs` (build-tools 36.1.0) on the new `tachiyomi-all.mangadex-v1.6.7.apk`, the
  four unchanged APKs, the old v1.6.6 (found in a workspace data folder, SHA-256 `c2ff9f25…`, equal to the old pin) and
  v1.6.5: all verify, v2 scheme, one signer, `CN=AntsyLich, O=WorkshopOfAntsyLich`, certificate SHA-256
  `9add655a78e96c4ec7a53ef89dccb557cb5d767489fac5e785d671a5a75d4da2` (the Keiyoushi fingerprint `ExtensionStore.kt`
  trusts).
- **Hashes:** the five APKs Forge fetched match the new list line for line. Kagane, Weeb Central, Shonen Jump+ and
  Sleepy Translations keep their file names and SHA-256s, and `b61a260dd3`'s index still points them at the same
  rebuild releases (`c838d42-0/1/2`).
- **Content, v1.6.6 → v1.6.7:**
  - only two APK entries change their CRC: `AndroidManifest.xml` and `classes.dex`. Resources and icons are identical;
  - manifest (`aapt2 dump badging` / `xmltree`): only `versionCode` 106006 → 106007 and `versionName`;
  - `classes.dex` (`dexdump`): the same 154 classes and the same 453 methods, none added or removed. The only classes
    in app-like namespaces are `eu.kanade.tachiyomi.extension.all.mangadex.MangaDex`, `keiyoushi.source.Generated` and
    `keiyoushi.source.UrlActivity`, as before; none in `eu.kanade.tachiyomi.source.*`. 11 method bodies change, all
    MangaDex logic or its serializers (manga-DTO conversion, a list fetch, `headersBuilder`, three coroutine bodies, a
    network helper), and some DTO fields became `final`;
  - strings: only the User-Agent `MangaDex/1.6.6 Keiyoushi` → `1.6.7`, the R8 map id, and one Kotlin `Result` helper
    name removed. The URL strings are the same (`api.mangadex.org`, `uploads.mangadex.org`, `mangadex.org`).

  This is a small source-level update of MangaDex itself, with nothing that reaches new hosts.
- **Upstream:** GitHub compare `93f0e7273d...b61a260dd3`: `ahead`, 2 ahead, 0 behind, both "Update extensions repo",
  touching only `index.html`, `index.json`, `index.pb`, `release-assets.json`. `b61a260dd3...repo`: `identical`
  (`b61a260dd3` is the branch head, 2026-12-08T21:07Z). The branch was not rewritten.
- **Why v1.6.6's file is gone:** `93f0e7273d`'s `index.pb` points MangaDex at
  `releases/download/c838d42-0/tachiyomi-all.mangadex-v1.6.6.apk`. That URL now answers 404, while Kagane's URL in the
  same release still answers 200. The release `c838d42-0` lists no MangaDex asset any more. The next repo commit,
  `aa6c8ade90` (2026-12-08T06:39Z), already points at `releases/download/5cd0de3/tachiyomi-all.mangadex-v1.6.7.apk`,
  whose assets were created at 2026-12-08T06:39:33Z. So when Keiyoushi publishes an update, it deletes the previous
  APK of that one extension from the old release. The commit message says the same: "was replaced by v1.6.7 and its
  release file deleted (HTTP 404)".
- **Commit message:** accurate (cause, which pin moves, which keep their APKs and hashes, same certificate); it names
  the new commit and the run that failed. No trailer.

## Findings

1. **Low — the list header's wording.** `.github/desktop-test-extensions.txt:10-11`:
   - "A pinned commit stops resolving (404)": in both recent cases the commit still resolves; its APK links stop
     resolving.
   - "an updated extension's previous APK, 2026-12-10": 2026-12-10 is when run 21 found it. Keiyoushi published
     v1.6.7 and dropped v1.6.6 on 2026-12-08 (06:39Z).
   - Line 11 is now over 250 characters, while the rest of the header wraps at about 120.

   Suggested wording, wrapped like the rest:

   > A pin stops working (HTTP 404) after a while: Keiyoushi deletes the previous APK of an extension it updates
   > (MangaDex v1.6.6, 2026-12-08), deletes an older rebuild's release files (found 2026-12-08), drops extensions (Hiperdex,
   > 2026-11-28), or rewrites the repo branch's history: the script then fails with "PINNED FILE GONE" (maintenance:
   > re-pin).

2. **Low — MangaDex will keep breaking the pin.** Any update of a pinned extension now deletes the pinned APK, and
   MangaDex has had two releases within days (v1.6.6 in the rebuild released 2026-12-07, v1.6.7 on 2026-12-08), so the `extension-check` job turns red for
   maintenance reasons every few days. Suggested fix: cache the downloaded APKs in the workflow (`actions/cache`, key =
   the list file's hash), so a pin keeps working from the cache after upstream deletes the file. The SHA-256 check stays
   in place, so the cache cannot slip in another file, and a re-pin is needed only when the cache is evicted or the list
   changes. Alternatively, pin a less frequently updated multi-language source in MangaDex's place. MangaDex is also the
   delegated source the desktop tests most, so the cache is the better option.

3. **Info — open from REVIEW_STEP_REPIN_93F0.md (finding 3):** `desktop_test_extensions.sh` still does not check the
   signing certificate, so this re-pin's "same certificate" again rests on a manual `apksigner` check. With finding 2's
   churn, an automated check against `9add655a…` would make these re-pins routine.

## Not covered

- MangaDex v1.6.7's changed method bodies were compared structurally (which methods, which strings), not read
  line by line; no extensions-source diff for MangaDex between the two versions was read.
- The four unchanged APKs were not re-diffed; their SHA-256s equal the pins reviewed in REVIEW_STEP_REPIN_93F0.md.

## Response (Forge)

| # | Status | Response |
|---|--------|----------|
| 1 | Fixed | The list header uses the suggested wording, wrapped at 120. |
| 2 | Asked | Proposed to the Architect (cache the downloaded APKs keyed by the list's hash, SHA-256 check kept, or pin a less often updated source); MangaDex stays pinned until then because it is the delegated source the self-test covers. |
| 3 | Open | The signing-certificate check in `desktop_test_extensions.sh` is approved (INSTRUCTION 032) for after the three merges. |

