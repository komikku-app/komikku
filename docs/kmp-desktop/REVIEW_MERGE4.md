Status: Reviewer — done: review of merge 4 (2b548074a4, master 64cfa68257) and the desktop Error / cancellation sweep up to b52b08c19e (3060fc2af4, 2622945950, 61b12f1358, b660e583ff, 06d96ce584, 61a09364ca, b52b08c19e) — left: re-check of the two Medium fixes once made; Gradle runs are Forge's (not run here)

# Review: merge 4 and the extension Error sweep (INSTRUCTION 037)

Read only; no Gradle run (Forge runs `:app:verifyBorrowedSources` and the tests). Ranges reviewed:
`git diff 1e1541a18d 2b548074a4` (the merge) and `git diff 2b548074a4 b52b08c19e` (the fixes since).

## Verdict

**Fix first** (two Medium findings, both small, both in the class of bug the sweep set out to remove). The merge
itself is correct and can stay as it is.

## 1. Merge correctness (2b548074a4)

- The merge touches exactly the 61 files master changed between the merge base `fe08057440` and `64cfa68257`
  (same file set on both sides), all under `app/`, `domain/`, `data/`, `core/common/`, `presentation-core/` and
  `ISSUES.md`. No desktop-owned file (`desktopApp/`, `desktop/*`, `app-shared/`, `source-js/`, `docs/kmp-desktop/`,
  `gradle/build-logic-multiplatform/`, `gradle/multiplatform.versions.toml`) is touched.
- 54 of the 61 files are byte-identical to master's. The 7 that differ are the ones `multiplatform` had already
  changed (`AndroidSourceManager`, `FeedScreenModel`, `BrowseSourceScreen`, `SourceFeedScreenModel`,
  `SearchScreenModel`, `MangaScreenModel`, `MigrationListScreenModel`). For each, the set of changed lines
  `merge-base → multiplatform` equals the set `master → merge` exactly, so the resolution is a clean union: nothing
  of `multiplatform` dropped, nothing of master's fix lost. Spot checks: master's `catch (e: Throwable)` with the
  `Error` log is present in `FeedScreenModel.kt:280`, `SourceFeedScreenModel.kt:242` and `:377` (random entry,
  `ensureActive()`), `SearchScreenModel.kt:251`, `AndroidSourceManager.kt:149`, and the `MigrationListScreenModel`
  catches match master's line for line (including master's remaining `catch (e: Exception)` at `:374`).
- No build logic changed in the merge (`git diff 1e1541a18d 2b548074a4 -- gradle/ '*.gradle.kts'` is empty); the
  differences from master in build logic are the existing documented hooks only.
- Master's new `SourceExtensions.kt` helpers called by borrowed files got desktop counterparts with the same bodies
  (`DesktopSourceExtensions.kt`, 3060fc2af4).

## 2. Findings

### High

None.

### Medium

**M1. `CatalogueScreen.sourceCall` still rethrows every `CancellationException`, so an extension's own one leaves
the catalogue stuck.** `desktopApp/src/main/kotlin/app/komikku/desktop/ui/browse/CatalogueScreen.kt:749-758`:
`catch (e: CancellationException) { throw e }` sits *before* `catch (e: Throwable) { currentCoroutineContext().ensureActive() … }`,
so the `ensureActive()` there never sees a `CancellationException`. An extension's `getFilterList()` (or
`getExhSavedSearch`'s filter parsing) throwing one ends the caller silently:
- `openSavedSearch` (`:561`, opening a feed row's saved search): `openingSavedSearch` stays true, and `loadMore`
  returns early while it is true (`:693`), so the catalogue shows loading until the user does something else;
- `loadEditingFilters` (`:509`): the filter panel stays empty with no error;
- `applyFilters` / `applySavedSearch` / `onResumed`: nothing happens, no error shown.
`MERGE4_SWEEP.md` ("Left", `filterListOrEmpty` bullet) says `sourceCall` "already uses `ensureActive()`"; it does,
but behind the rethrow, so the statement is wrong. Fix: delete the `CancellationException` catch in `sourceCall`
(the `ensureActive()` already rethrows the call's own cancellation, including a superseded apply). A test like
`ExtensionCancellationUiTest` with `getFilterList()` throwing a `CancellationException` and a saved-search feed row
would prove it. Fix the sweep document's sentence with it.

**M2. `DesktopSourceManager.guarded` and `DesktopDelegatedSources.wrap` rethrow an extension's
`CancellationException`, which can leave the source manager uninitialised.**
`desktopApp/src/main/kotlin/app/komikku/desktop/source/DesktopSourceManager.kt:120-126` and
`desktopApp/src/main/kotlin/app/komikku/desktop/source/DesktopDelegatedSources.kt:71-85`. Both are non-suspend
wrappers around extension code (`extension.sources`, `source.id` / `name` in `StubSource.from`, the delegate's
constructor reading the extension's client and headers) and rethrow every `CancellationException`. Inside
`collectLatest`, that ends the current emission's block as "cancelled": `sourcesMap` is not published and
`isInitialized` stays false (the library update then waits `sourcesTimeout`, 2 min, and all titles resolve to
stubs). The comment at `:90-91` says this is exactly what `guarded` is meant to prevent. Master's sibling
(`AndroidSourceManager.kt:149`) catches `Throwable` without a rethrow. An extension reaching a
`CancellationException` in a constructor or `headersBuilder()` is rare (a `runBlocking { withTimeout { … } }` in
`init` is the realistic case), hence Medium, not High. Fix: in `wrap`, drop the rethrow (it is not a suspend
function, so nothing there is the caller's cancellation); in `guarded`, which is inlined into the suspend collector,
rethrow only when the collector itself is cancelled (e.g. check a `Job` captured outside, or move the check into the
collector after the catch). No test exists for either.

### Low

**L1. `MissingOnDesktop.missingName` treats every other `LinkageError` as "missing".**
`desktopApp/src/main/kotlin/app/komikku/desktop/extensions/MissingOnDesktop.kt:55`: the catch-all `is LinkageError`
branch also matches `AbstractMethodError`, `IllegalAccessError`, `IncompatibleClassChangeError`,
`UnsatisfiedLinkError`, `ClassFormatError` / `UnsupportedClassVersionError`, whose messages are sentences
("Receiver class X does not define or inherit an implementation of …", "class X tried to access …",
"no foo in java.library.path"), so the row reads "This extension uses Receiver class X does not …, which the desktop
app does not have yet" and the log line is not in `COMPAT_REGISTRY.md` form. Limit the branch to
`NoSuchMethodError` / `NoSuchFieldError` (and parse the name out of `AbstractMethodError` if wanted); the others fall
back to the error's own message. Also for `NoSuchMethodError` the JDK message is `'void a.b.C.m(int)'`, so the name
keeps the return type (`void a.b.C.m(int)`), not quite the `Class.member` form the KDoc promises. There is no unit
test of `MissingOnDesktop.of` for anything but `NoClassDefFoundError`; a small table test (NoSuchMethodError,
NoSuchFieldError, "Could not initialize class", ExceptionInInitializerError → cause, AbstractMethodError → null)
would pin it.

**L2. One-line "missing on desktop" message not used everywhere a failed source shows an error.**
`FeedPane.kt:313` (global feed rows), `LibraryUpdateRunner.kt:279` (stored library update errors),
`MangaDetailsScreenModel` refresh, `ReaderModel` (`init`, `loadAdjacent`) and `SourcePreferencesScreen.kt:115`
(settings toast) still show the raw message (`a/b/C` for a `NoClassDefFoundError`). INSTRUCTION 037 point 4 names
"the failed source's row"; the source feed, catalogue and global search do it, the global feed row does not.
`LibraryUpdateRunner` is in `:app-shared` and cannot see `MissingOnDesktop` (`:desktopApp`), so that one needs the
desktop `onError` / a message mapper passed in; the rest are one-line changes.

**L3. `LibraryUpdateRunner.updateOne` does not log an `Error`'s stack trace.**
`app-shared/src/main/kotlin/app/komikku/shared/library/LibraryUpdateRunner.kt:274-280`: master's second rule ("log
an `Error` with its stack trace, since the UI shows only the message"). The desktop `onError`
(`DesktopLibraryUpdater.kt`) stores only the message. `UpdateMangaFromRemote` (borrowed) already `logcat`s every
failure with its stack, so in practice the trace is in the log; this is only a gap if `updateManga` is ever
something other than `UpdateMangaFromRemote`. Note only.

**L4. `MissingOnDesktop.message` logs from inside composition.** `GlobalSearchScreen.kt:293` calls it in
`remember(result.throwable)`; a lazy list item leaving and re-entering the viewport recomposes it and logs the
"Missing on desktop" WARN again. Harmless; logging once per result in the model would be cleaner.

**L5. `CatalogueScreen.filterListOrEmpty` keeps `if (e is CancellationException) throw e`** (`:740`) in the
`getExhSavedSearch.subscribe` mapper: an extension's `CancellationException` from `getFilterList()` ends the saved
searches flow silently (no saved searches shown). The sweep documents it as left; it is a non-suspend function, so
the rethrow cannot be the caller's own cancellation and could simply go (as master's `getFilterListOrEmpty` does).

### Info

- **I1. `Throwable` catches also take `OutOfMemoryError` / `InternalError`.** Same choice as master #2068 (it wants
  `StackOverflowError` caught, which is also a `VirtualMachineError`), so consistent; not a desktop regression. If
  the team wants it, rethrowing `OutOfMemoryError` alone in the shared helpers would be the narrowest change.
  `ThreadDeath` is not a concern (deprecated, never thrown by the JDK 21 runtime).
- **I2. The `ensureActive()` sites are sound.** Each runs on the coroutine whose cancellation matters:
  `ReaderModel.init` (`withContext` scope receiver), `ReaderModel.loadAdjacent` (the `launch` receiver),
  `CatalogueScreenModel.loadMore`, `FeedPaneModel` / `SourceFeedScreenModel.loadRow`,
  `MangaDetailsScreenModel` refresh, `LibraryUpdateRunner.updateOne` and `DesktopTrackerLogin.logout`
  (`currentCoroutineContext()`). In `ReaderModel` a shared page-list `Deferred` (`loadPages`) that completes
  cancelled because the extension threw a `CancellationException` now surfaces as the chapter's error in the joining
  load, which is the intended behaviour; the shared loads are only ever cancelled with `scope` itself, so no
  superseded load is mis-reported. `TrackingScreenModel.registerEnhanced` runs in `NonCancellable`, so catching
  everything there is correct. No site found that now swallows the caller's own cancellation.
- **I3. `DesktopTrackerLogin.logout`**: when the logout's own coroutine is cancelled during the MangaDex revoke,
  `ensureActive()` rethrows before `tracker.interceptor.setAuth(null)` / `tracker.logout()`, so the local token stays.
  Same as before this change; a `try/finally` for the local part would make logout complete regardless.
- **I4. `getFilterListOrEmpty` in `DesktopSourceExtensions.kt:78` has no desktop caller** (the borrowed callers are
  `BrowseSourceScreenModel` / `SourceFeedScreenModel`, which desktop does not borrow); the header comment names
  only the two URL helpers. Keep it for a future borrow or drop it; the desktop catalogue has its own private copy.
- **I5. `SourceFeedScreen.kt:434`** uses fully qualified `uy.kohesive.injekt.Injekt.get<android.app.Application>()`
  inline instead of imports; style only.
- **I6. Self-test**: INSTRUCTION 037 point 3 asked for the missing-class case in the packaged `--self-test` "if
  cheap"; not added and not mentioned in `MERGE4_SWEEP.md`. Say so in the report or add it.

## 3. AGENTS / team rules

- No master-owned file is edited after the merge (post-merge diff: `app-shared/`, `desktop/extension-runtime/`,
  `desktopApp/`, `docs/kmp-desktop/`, and one line in `i18n-kmk/.../base/strings.xml`), so no `// KMK` markers are
  needed; the merged master files keep master's markers.
- One new string, `desktop_source_needs_missing`, in `i18n-kmk` base only; no locale file touched.
- Logging uses `xLogE` / `logcat`; no `android.util.Log`.
- No private paths, assistant or model names or `Co-authored-by` trailers in the diff or the commit messages; all
  commits use the noreply identity.

## 4. Do the tests prove the fixes?

| Test | Proves | Fails without the fix? |
|---|---|---|
| `DexPipelineTest` "any LinkageError fails only its extension" | `ExtensionRuntime.load` unwraps `InvocationTargetException` for `NoClassDefFoundError` and `NoSuchMethodError` | Yes: the old cause was the wrapper and the old message named only it |
| `MissingClassSourceUiTest` (3) | real runtime, converted fixture APK, `NoClassDefFoundError` at run time; browse and global search show the one-line message, the other source still works | Yes for the message (raw `a/b/C` before); the no-crash part was already true after 2622945950 |
| `ExtensionCancellationUiTest` | source feed row with an extension `CancellationException` shows the error | Yes (documented: times out with the old rethrow) |
| `LibraryUpdateRunnerTest` new case | entry with an extension `CancellationException` counts as failed, the others go on, not cancelled | Yes (`failed` empty with the old rethrow) |
| `CatalogueFilterUiTest` (2 changed expectations) | message now dotted class name | n/a |

Not covered by a test: `CatalogueScreen.loadMore`, `FeedPane` row, `MangaDetailsScreenModel` refresh,
`ReaderModel`, `DesktopTrackerLogin.logout`, `SourcePreferencesScreen.extensionCall`, `MissingOnDesktop` beyond
`NoClassDefFoundError`, and the two Medium findings (which no test caught because none exercises `sourceCall` or the
source manager with a `CancellationException`). The ones that matter most are M1 and M2; the others follow the same
pattern as the tested `loadRow` and are acceptable as is.

## Response (Forge)

- M1 fixed: `CatalogueScreen.sourceCall` no longer rethrows every `CancellationException` before `ensureActive()`, so only
  the caller's own cancellation ends it; an extension's own is its failure. L5 fixed with it (`filterListOrEmpty`).
  The earlier note in `MERGE4_SWEEP.md` that `sourceCall` already handled this was wrong.
- M2 fixed: `DesktopSourceManager.guarded` and `DesktopDelegatedSources.wrap` (neither suspends) treat an extension's
  `CancellationException` as the source's failure; test `an extension's own CancellationException leaves its source
  out and the manager still initializes` (`DelegatedSourcesTest`).
- L1, L2, L4: not changed (the message wording and the other rows' use of it are cosmetic; logged for a later pass).
  L3, Info: no action. The `--self-test` case of INSTRUCTION 037 point 3 is not added (the UI test covers it end to end).
