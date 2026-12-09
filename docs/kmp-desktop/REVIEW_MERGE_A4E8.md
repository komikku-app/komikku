# Review: second merge of `master` (`a4e8a62831`) into `multiplatform`

Status: Reviewer — done: review of `31973e66b9..fce9908bd1` (merge `1bcecc7518`, re-sync `fce9908bd1`), focus areas
1–5; 0 High, 0 Medium, 6 Low, 4 Info; re-review of the fixes `6232c03627` / `77085892bd`: all six approved, one new
Info — left: the items under "Not covered" at the end.

Scope: our side of the merge (the desktop edits inside merge commit `1bcecc7518` and Forge's re-sync `fce9908bd1`),
against `master` `a4e8a62831` and the previous merge state (`75966120e7` / `31973e66b9`). `master`'s own four commits were
read only where the desktop borrows or copies them. Gradle use: one targeted run through the lock wrapper,
`:desktopApp:test --tests app.komikku.desktop.source.DelegatedSourcesTest --tests app.komikku.desktop.track.TrackingTest`
(result under "Runs").

## Summary

| # | Severity | Area | Finding |
|---|----------|------|---------|
| 1 | Low | Tests | The desktop's enhanced-tracker ID matching (`enhancedAvailable`, `accept` in the tracking sheet) has no positive test |
| 2 | Low | Tests | `publishSourceIds` now adds `PURURIN_IDS` to `LIBRARY_UPDATE_EXCLUDED_SOURCES`; no test checks it |
| 3 | Low | Tests | No test wraps a source whose class is *not* named like the extension, the case the change is for |
| 4 | Low | Docs | `DesktopTrackerLogin.kt` is now a 7.1 copy but carries no "follows / synced to" header |
| 5 | Low | Docs | Stale "class name" wording: MangaDex test double KDoc, PROGRESS.md P4 entry; one unwrapped KDoc line |
| 6 | Low | Docs | UPSTREAM_AUDIT.md 7.1 misses desktop counterparts that do carry or need a header (pre-existing) |
| 7 | Info | Re-sync | `DesktopDelegatedSources` against `master` `a4e8a62831`: verified equal; remaining differences intended |
| 8 | Info | Sweep | No desktop code still matches delegated or tracker sources by class, package or display name |
| 9 | Info | Borrowed | Kavita / Komga / Suwayomi / `EnhancedTracker` changes behave on desktop; no iOS target compiles them |
| 10 | Info | Hooks | `master`-owned files: same 53 divergent files, same divergence, before and after the merge |

## Findings

### 1. Low — the desktop's enhanced-tracker ID matching has no positive test

**Where:** `desktopApp/src/main/kotlin/app/komikku/desktop/track/DesktopTrackerLogin.kt:256-259` (`enhancedAvailable`,
changed in `1bcecc7518`); `desktopApp/src/main/kotlin/app/komikku/desktop/ui/manga/TrackingScreenModel.kt:74` (the
tracking sheet's `it.accept(source)`); `desktopApp/src/test/kotlin/app/komikku/desktop/track/TrackingTest.kt:167`;
`desktopApp/src/test/kotlin/app/komikku/desktop/track/FakeTracker.kt:121`.

**What is wrong:** the merge moved `enhancedAvailable` from `it::class.qualifiedName in accepted` to `it.id in accepted`
and `FakeEnhancedTracker` to `setOf(FakeHttpSource.ID)`, but the only desktop assertion on it is
`enhancedAvailable(komga, …) shouldBe false` (no Komga source installed), which holds for any implementation that
returns `false`, including a broken lookup. Nothing checks that an installed accepted source makes it `true`, and the
"add tracking with an enhanced tracker" test calls `startSearch(enhanced, …)` directly, so the tracking sheet's filter
(`accept` by ID, and `master`'s new `StubSource` exclusion, which the desktop reaches through `getOrStub`) is not
exercised either. UPSTREAM_AUDIT.md 7.1 (the paragraph under the table) says "both copies follow (`DelegatedSourcesTest`
...)", but that test covers only `DesktopDelegatedSources`.

**Suggested fix:** in `TrackingTest`, assert `enhancedAvailable(enhanced, FixedSourceManager(listOf(FakeHttpSource(...))))`
is `true` and `false` with an empty source manager; and that `TrackingScreenModel(manga.id).state.value.items` contains
`enhanced` for a manga of `FakeHttpSource.ID` and does not for a manga whose source is only a stub (same ID, source not
installed). Then let the UPSTREAM_AUDIT.md sentence name `TrackingTest` for the second row.

### 2. Low — `PURURIN_IDS` in the library-update exclusions is not tested

**Where:** `desktopApp/src/main/kotlin/app/komikku/desktop/source/DesktopDelegatedSources.kt:98`;
`desktopApp/src/test/kotlin/app/komikku/desktop/source/DelegatedSourcesTest.kt:124-125`.

**What is wrong:** `publishSourceIds` overwrites `LIBRARY_UPDATE_EXCLUDED_SOURCES` on every source rebuild, so the
domain default that `3c8cbe7536` extended (`DomainSourceHelpers.kt`) only holds until the first rebuild; after that the
desktop's list is what this line builds. `fce9908bd1` changed the line from `PURURIN_SOURCE_ID` to `PURURIN_IDS`, but the
test only checks that the NHentai ID is in the list and the MangaDex ID is not. Dropping or narrowing the Pururin part
again (the bug `3c8cbe7536` fixed: "all" / "ja" Pururin galleries were updated) would pass every desktop test.

**Suggested fix:** in `an extension source with a delegate is wrapped, others are not`, add
`LIBRARY_UPDATE_EXCLUDED_SOURCES shouldContainAll PURURIN_IDS + EH_SOURCE_ID + EXH_SOURCE_ID`.

### 3. Low — no test wraps a source of an unrelated class by ID

**Where:** `DesktopDelegatedSources.kt:62-83` (`delegateFor` and `wrap` each do the lookup);
`DelegatedSourcesTest.kt:139-152` (new test) and `:233-238`.

**What is wrong:** the change is for extensions whose class names R8 has renamed (MAC_SESSION_HANDOVER.md already saw a
minified `v0` class in a real extension). The new test proves the lookup by ID on `delegateFor`, which production code
does not call (only tests and the KDoc use it); `wrap` repeats the lookup inline. The manager-level tests go through
`wrap`, but with the test doubles `eu.kanade.tachiyomi.extension.all.nhentai.NHentai` and `.mangadex.MangaDex`, whose
class names are still the real ones. The "Broken" delegate test wraps `FakeHttpSource` by ID, but it expects
`plainSource` back, which is also what a failed lookup returns, so it does not show the lookup matched. So the two lookups
can drift apart and no test shows that `wrap` delegates a source whose class is not named like the extension.

**Suggested fix:** have `wrap` and `delegateFor` share one private lookup (`fun List<Delegate>.forSource(source)`), and
add a `wrap` test with an `HttpSource` of an unrelated class (e.g. a `FakeHttpSource` subclass, or an object, with
`id = NHENTAI_SOURCE_ID`), expecting an `EnhancedHttpSource` whose `enhancedSource` is the NHentai delegate.

### 4. Low — `DesktopTrackerLogin.kt` has no "follows / synced to" header

**Where:** `docs/kmp-desktop/UPSTREAM_AUDIT.md:370` (new 7.1 row); `desktopApp/src/main/kotlin/app/komikku/desktop/track/DesktopTrackerLogin.kt:256`.

**What is wrong:** 7.1 says "Each copy carries a header naming the `master` file it follows and the `master` commit it
was last synced to". `fce9908bd1` added the row for `DesktopTrackerLogin.kt` (`enhancedAvailable` only, synced to
`a4e8a62831`), but the file and the function name only "Android" in the KDoc; the commit is not there. Whoever re-syncs
from the file (rather than from the table) will not see it is a tracked copy.

**Suggested fix:** extend the KDoc of `enhancedAvailable` with "Follows `master`'s `SettingsTrackingScreen` (the enhanced
trackers' partition), synced to `a4e8a62831`", as `DesktopDelegatedSources` does.

### 5. Low — stale "class name" wording

**Where:** `desktopApp/src/test/kotlin/eu/kanade/tachiyomi/extension/all/mangadex/MangaDex.kt:5`;
`docs/kmp-desktop/PROGRESS.md:1825`, `:1841`, `:1874`; `DesktopDelegatedSources.kt:32`.

**What is wrong:**
- The MangaDex test double's KDoc still says it is "only the class name the SY delegate is chosen by". It now matches
  only because its generated ID (`"mangadex/en/1"` → `2499283573021220255`) happens to be the real English MangaDex ID
  in `MANGADEX_IDS`; nothing says so, unlike the NHentai double, which sets its ID explicitly (the generated
  `"nhentai/all/1"` would be `1167260633771718851`, not `NHENTAI_SOURCE_ID`, so the override there is needed).
- PROGRESS.md's P4 entry describes Android and the desktop as matching "class names" and `DelegatedSourcesTest` as
  "wrapping by class name"; no later note says this changed at the `a4e8a62831` merge.
- `DesktopDelegatedSources.kt:32` was edited without reflowing (137 columns; ktlint's line-length rule is off, so no gate
  catches it).

**Suggested fix:** in `MangaDex.kt`, say the ID is the generated one and equals the real English source's, or set
`override val id = 2499283573021220255L` like the NHentai double. Forge adds a one-line "since the `a4e8a62831` merge:
by source ID" note to the P4 entry. Reflow line 32.

### 6. Low — UPSTREAM_AUDIT.md 7.1 is not the full list of desktop counterparts (pre-existing)

**Where:** `docs/kmp-desktop/UPSTREAM_AUDIT.md:362-371`; `app-shared/src/desktopMain/kotlin/eu/kanade/tachiyomi/AppInfo.kt:6`;
`app-shared/src/desktopMain/kotlin/eu/kanade/tachiyomi/data/track/TrackerManager.kt:5`;
`desktopApp/src/main/kotlin/app/komikku/desktop/source/DesktopSourceManager.kt:38`;
`desktopApp/src/main/kotlin/app/komikku/desktop/ui/more/TrackingSettingsScreen.kt:87`.

**What is wrong:** INSTRUCTION 032 point 2 asks the merge to find every desktop-only copy and re-sync it, and 7.1 is the
list the merge works from. `AppInfo.kt` carries a header ("follows `master` at `d126f2779f`") but is not in the table;
the desktop `TrackerManager` ("same members, ids and tracker order"), `DesktopSourceManager` ("modelled on
`AndroidSourceManager`": blacklist, stub registration) and `TrackingSettingsScreen` (Android `SettingsTrackingScreen`)
copy `master` behaviour without a header or a row. None of their `master` files changed in this range in a way that
needs porting (`TrackerManager.kt` and `AppInfo.kt` did not change; `AndroidSourceManager`'s change is the delegate lookup,
which `DesktopDelegatedSources` covers; `SettingsTrackingScreen`'s is the partition, covered by finding 4's row), so
nothing was missed this time. The next merge may not be so lucky.

**Suggested fix:** add rows (and headers) for these four, or a sentence in 7.1 saying why a counterpart is left out.

### 7. Info — `DesktopDelegatedSources` against `master` `a4e8a62831`: verified

- **ID sets:** the desktop uses the same shared constants (`PURURIN_IDS`, `MANGADEX_IDS`, `EIGHTMUSES_IDS`, `NHENTAI_IDS`,
  `LANRARAGI_IDS` from `source-api/.../exh/source/SourceIds.kt`) as `AndroidSourceManager.DELEGATED_SOURCES`, so the
  multi-language MangaDex ID (`6404943692147160087`), the four NHentai IDs and the ten LANraragi IDs come with them.
- **Order:** Pururin, MangaDex, 8Muses, NHentai, LANraragi, as on `master`.
- **Lookup:** `delegates.firstOrNull { source.id in it.originalSourceIds }`, only for `HttpSource`, as `toInternalSource`.
  `factory` is gone on both sides.
- **`handleSourceLibrary`:** metadata sources (Pururin, 8Muses, NHentai, LANraragi), NHentai / MangaDex / LANraragi ID
  lists and `LIBRARY_UPDATE_EXCLUDED_SOURCES = [EH, EXH] + PURURIN_IDS + nHentaiSourceIds` match `SourceHelper.kt`.
- **Intended differences, unchanged by this merge:** the desktop recomputes the lists from the current sources on every
  rebuild (so `master`'s new ISSUES.md entry "Delegated source IDs are kept after their extension is uninstalled" does
  not apply to the desktop); the blacklist is checked before wrapping instead of after (same result); a failing delegate
  keeps the plain source; the log line names the delegate by its display name instead of its class.
- The new test would fail without the fix: with class-name matching, `delegateFor(StubSource(id = <MangaDex ID>))` is
  `null`, and the manager test would not wrap `NHentai` without its real ID.

### 8. Info — sweep for name, class or package matching: none left

Searched `desktopApp/src/main`, `app-shared/src`, `desktop/*/src/main`, `source-js/src`, `.github/scripts` for
`qualifiedName`, `getAcceptedSources`, `.accept(`, `EnhancedTracker`, `getEnabledMangaDex`, extension package strings
and source display names:
- `TrackingScreenModel` uses the borrowed `EnhancedTracker.accept` (by ID, `StubSource` excluded; the desktop's
  `getOrStub` returns `tachiyomi.domain.source.model.StubSource`, the class `accept` tests for).
- `DesktopTrackerLogin.enhancedAvailable` is by ID since `1bcecc7518`.
- `MdUtil.getEnabledMangaDex` (borrowed) finds MangaDex through `getMainSource<MangaDex>()`, the *delegate* class
  (our own code, not obfuscated), so it follows the ID-based wrapping.
- JavaScript source IDs are MD5 of `mangayomi-js/<id>` (`JsSourceIds.komikkuId`), so they cannot coincide with the
  accepted or delegated IDs, which hash `<name>/<lang>/<versionId>` keys.
- Remaining `qualifiedName` uses are log text only. `ScrambledPageCheck` keys by extension package name, which R8
  does not rename and which has nothing to do with this change. `master`'s other class-name match
  (`exh/recs/BrowseRecommendsScreenModel.kt:53`) is not borrowed or copied on the desktop.

### 9. Info — borrowed Kavita / Komga / Suwayomi / `EnhancedTracker`: fine on desktop

- `EnhancedTracker.accept` excludes `StubSource`, which the desktop's `getOrStub` returns for a missing source (see 8).
- `Kavita.loadOAuth` now skips a missing source (`as? ConfigurableSource ?: continue`), so the desktop no longer throws
  there when the Kavita extension is missing or sources are still loading. Locks (`synchronized`, `AtomicIntegerArray`)
  and `MessageDigest` are JVM APIs. `KavitaInterceptor`'s new `IOException` message names only the server's base URL
  up to `/api` (`getApiFromUrl`), no API key.
- No iOS target compiles any of it: `:source-api` applies `mihon.library.kmp` (Android + desktop, `commonMain` sources
  compiled through `jvmSharedMain`), `:source-js` takes `:source-api` only in `jvmSharedMain`, and `:app-shared` (where
  the trackers are borrowed) has Android and desktop targets only. So `java.security.MessageDigest` in
  `SourceIds.kt` is safe.
- `master`'s `SourceIdsTest` (pins the generated Komga / LANraragi / Kavita / Suwayomi IDs) lives in `app/src/test` and
  runs only on `master`'s Android CI, not on this branch; the file it pins is shared unchanged, so that is enough.
  `master`'s ISSUES.md entry "Kavita and Suwayomi source IDs are computed in two places" applies to the desktop too,
  through the borrowed files; it is fixed on `master` or not at all.

### 10. Info — `master`-owned files: no new divergence

`git diff --name-only --diff-filter=M 75966120e7 31973e66b9` and `git diff --name-only --diff-filter=M a4e8a62831
fce9908bd1` list the same 53 files, and for each one the changed lines are identical before and after the merge. Of the
files `master` changed in `75966120e7..a4e8a62831`, only `AndroidSourceManager.kt` diverges here, by the existing,
KMK-marked JavaScript-sources hook, unchanged. The merge's own edits (`DesktopTrackerLogin.kt`, `FakeTracker.kt`) and
`fce9908bd1` touch only desktop files, which need no markers. Both commit messages carry no trailer.

## Runs

`:desktopApp:test --tests app.komikku.desktop.source.DelegatedSourcesTest --tests app.komikku.desktop.track.TrackingTest`
(through the lock wrapper, JDK 21, on `fce9908bd1`): BUILD SUCCESSFUL; `DelegatedSourcesTest` 8 tests, `TrackingTest` 32
tests, 0 failures, 0 skipped.

## Not covered

- The previous review's open findings (REVIEW_MERGE_EF838.md) were not re-checked.
- The hook list itself (UPSTREAM_AUDIT.md 7.2) was not re-read against the 53 files; only that the set and the
  divergence did not change.
- Kavita's new concurrency (`tokenLocks`, `tokenAttempts`) was read for desktop compatibility, not reviewed for
  correctness (it is `master` code).
- Not run against real extension APKs (Komga, Kavita, Suwayomi, MangaDex, NHentai with R8-renamed classes).
- The full `:desktopApp:test` (Forge was running it); only the two classes above.

## Response (Forge)

| # | Status | Commit | Response |
|---|--------|--------|----------|
| 1 | Fixed | `6232c03627` | `TrackingTest`: `enhancedAvailable` is `true` with the accepted source installed and `false` without; `EnhancedTracker.accept` takes the source by ID and refuses a `StubSource` with the same ID. The tracking sheet's filter is that same `accept`, so it is not driven through `TrackingScreenModel`. UPSTREAM_AUDIT.md names `TrackingTest`. |
| 2 | Fixed | `6232c03627` | `LIBRARY_UPDATE_EXCLUDED_SOURCES shouldContainAll PURURIN_IDS + EH_SOURCE_ID + EXH_SOURCE_ID`. |
| 3 | Fixed | `6232c03627` | `wrap` and `delegateFor` share one lookup (`forSource`); a `wrap` test with `ObfuscatedNHentai` (an unrelated class, NHentai's ID) expects an `EnhancedHttpSource` over the NHentai delegate. |
| 4 | Fixed | `6232c03627` | `enhancedAvailable`'s KDoc names `master`'s `SettingsTrackingScreen` and `a4e8a62831`. |
| 5 | Fixed | `6232c03627` | MangaDex double sets the real English ID and says so; PROGRESS.md P4 says matching is by ID since this merge; KDoc reflowed. |
| 6 | Listed | `6232c03627` | UPSTREAM_AUDIT.md 7.1 lists the four counterparts to check at each merge; headers and rows when one of their `master` files changes in a way that needs porting. |

Gates after the fixes: `spotlessCheck`, `:desktopApp:test --tests '*DelegatedSourcesTest' --tests '*TrackingTest'` (8 and 32, 0 failures). Before them, on `fce9908bd1`: the full `:desktopApp:test` (652, 1 skipped), `:data:desktopTest` (6), `:domain:desktopTest` (122), `:app:compileDebugKotlin`, `:app:testReleaseUnitTest` (`master`'s `SourceIdsTest` 3, `DelegatedSourcesTest` 2), `:app:verifyBorrowedSources`, `:build-logic-multiplatform:spotlessCheck` and `checkMultiplatformCatalog`.

## Re-review

Of `6232c03627` (fixes) and `77085892bd` (Forge's response table above). Each new assertion was checked against a
temporary mutation of the code it guards, all three at once in one targeted run through the lock wrapper
(`:desktopApp:test --tests app.komikku.desktop.source.DelegatedSourcesTest --tests app.komikku.desktop.track.TrackingTest`),
then reverted (the two source files copied back from a saved copy; `git status` clean afterwards):

| Mutation | Result |
|----------|--------|
| `enhancedAvailable` always `false` (`accepted.isEmpty() && …`) | `TrackingTest` "oauth authorize urls build on desktop" fails at `TrackingTest.kt:172` (the new `… shouldBe true`) |
| `publishSourceIds` with `listOf(PURURIN_SOURCE_ID)` instead of `PURURIN_IDS` | "an extension source with a delegate is wrapped, others are not" fails at `DelegatedSourcesTest.kt:131`: missing the "all" and "ja" Pururin IDs |
| `wrap` not using `forSource`, matching by class simple name instead | "sources are matched by source ID, not by class name" fails: `ObfuscatedNHentai` is not wrapped |

40 tests ran, exactly these 3 failed, each at the new assertion. Without the mutations the same two classes pass
(Forge's gates: 8 and 32, 0 failures).

| # | Verdict | Reason |
|---|---------|--------|
| 1 | Approved | `enhancedAvailable` is now checked `true` with the accepted source installed and `false` without; with the existing `komga` check against a non-empty source manager, a lookup that ignores IDs fails either way. `accept` by ID and its `StubSource` refusal are checked. Not driving the tracking sheet through `TrackingScreenModel` is acceptable: its filter is that same `accept` call. UPSTREAM_AUDIT.md now names `TrackingTest`. |
| 2 | Approved | `shouldContainAll PURURIN_IDS + EH_SOURCE_ID + EXH_SOURCE_ID` runs after the manager published its IDs, so it checks the desktop's own list, not the domain default; the mutation above fails it. |
| 3 | Approved | `wrap` and `delegateFor` share `forSource`; `ObfuscatedNHentai` (a nested test class, NHentai's ID) is wrapped over the NHentai delegate; the mutation above fails it. |
| 4 | Approved | `enhancedAvailable`'s KDoc names `master`'s `SettingsTrackingScreen` and `a4e8a62831`, matching the 7.1 row. |
| 5 | Approved | The MangaDex double sets `2499283573021220255L` and says why; KDoc line reflowed; PROGRESS.md P4 says matching is by ID since this merge. Two older lines of the same entry still say "class names" (`PROGRESS.md:1841` "same class names and order", `:1876` "wrapping by class name"); with the new parenthetical in the entry's first paragraph this is a historical record, not misleading, so no change is asked for. |
| 6 | Approved | The suggested fix allowed "a sentence in 7.1 saying why a counterpart is left out"; the new paragraph lists the four with what they follow and when they get a header and a row. |

New:

- **Info — mutation runs leave failing test reports in the worktree.** The mutated run wrote
  `desktopApp/build/test-results/test/TEST-*DelegatedSourcesTest.xml` / `*TrackingTest.xml` with 3 failures. The
  sources are back byte-identical (their timestamps changed, so Gradle recompiles and reruns them on the next
  `:desktopApp:test`); anyone reading those two reports before then sees the mutated run, not the branch.
