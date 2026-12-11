Status: Desktop engineer — done: sweep of the 71 `catch (… : Exception)` sites, the `runCatching` sites and the unguarded extension calls for master #2068 (354246c79e) in desktopApp/src/main, desktop/extension-runtime/src/main, app-shared/src/desktopMain and source-js/src; fixes, tests and this file committed — left: the sites listed under "Left" below (not extension calls, or no crash on desktop)

# Merge 4: extension calls that catch only `Exception` (master #2068 on desktop)

Master #2068 makes every call into an extension catch `Throwable`, not `Exception`: an extension can throw an `Error`
(`NotImplementedError` from `TODO()`, `StackOverflowError`, a `LinkageError` such as `NoClassDefFoundError` when it
reaches a class the app lacks). Its two rules: rethrow only the coroutine's own cancellation (the `isActive` check,
`ensureActive()`), not every `CancellationException`, since an extension's own timeout is one too; log an `Error` with
its stack trace, since the UI shows only the message.

The first desktop pass (2622945950) covered `ExtensionRuntime.load`, the extension manager's load, the catalogue,
the source feed, global search, the source settings, the manga screen, the WebView headers and the one-line
"needs ... which the desktop app lacks" message. This sweep covers the rest.

## Counts

| | Sites |
|---|---|
| `catch (… : Exception)` sites seen (desktopApp/src/main 47, desktop/extension-runtime/src/main 8, app-shared/src/desktopMain 5, source-js/src 11) | 71 |
| of them calls into an extension | 4: 2 into an APK extension, 2 into a JavaScript source on iOS |
| fixed | 2 (`TrackingScreenModel.registerEnhanced`, `DesktopTrackerLogin.logout`) |
| left | 69: 67 not extension calls, 2 JavaScript source calls on iOS that cannot throw an extension's `Error` (see below) |
| `runCatching` sites around an extension call | 1 (`ExtensionCookies.clear`: changed to `baseUrlOrNull` / `getHomeUrlOrNull`, which log the `Error`); the others are smoke, UI focus, file and parse helpers |
| unguarded extension calls found (no catch at all) | 0: the source manager, delegated sources, filters, URLs, headers, preference screens, reader, library update and covers already catch `Throwable` (Coil 3 turns a fetcher's `Throwable` into an error result) |
| `catch (e: CancellationException) { throw e }` before a `Throwable` catch around an extension call, where the extension's own `CancellationException` left a screen stuck | 7, fixed with `ensureActive()` |

## Changed sites

| Site | Extension call | Before | After | Test |
|---|---|---|---|---|
| `desktopApp/…/ui/manga/TrackingScreenModel.kt` `registerEnhanced` | Komga / Suwayomi `match` + `register` (the extension's client and headers) | `catch (e: Exception)` | `catch (e: Throwable)` (runs `NonCancellable`, so a `CancellationException` there is a failure) | none (needs a Komga server and an extension); master's Komga matching itself catches `Throwable` and is borrowed |
| `desktopApp/…/track/DesktopTrackerLogin.kt` `logout` (MDList) | MangaDex source's `logout` (wraps the extension's client and headers) | `Exception`, rethrows every `CancellationException` | `Throwable`, `ensureActive()`, so the tracker is still logged out | none (needs the MangaDex delegate); `TrackingTest` still passes |
| `desktopApp/…/ui/browse/ExtensionDetailsScreen.kt` `ExtensionCookies.clear` | `baseUrl`, `getHomeUrl()` | `runCatching` (no log) | `baseUrlOrNull()` / `getHomeUrlOrNull()` (log an `Error`) | `ExtensionDetailsUiTest` |
| `desktopApp/…/ui/browse/SourceFeedScreen.kt` `loadRow` | `getPopularManga` / `getLatestUpdates` / `getSearchManga` | rethrows every `CancellationException`: the row loads forever | `ensureActive()`: the row shows the error | `ExtensionCancellationUiTest` (times out with the old rethrow) |
| `desktopApp/…/ui/browse/FeedPane.kt` row load | the same, for the global feed | same | same | covered by the same pattern; `FeedUiTest` passes |
| `desktopApp/…/ui/browse/CatalogueScreen.kt` `loadMore` | `getPopularManga` / `getLatestUpdates` / `getSearchManga` | rethrow: the catalogue stays loading | `ensureActive()` | `BrowseCatalogueUiTest` passes; no dedicated test (opening a source shows its feed first) |
| `desktopApp/…/ui/manga/MangaDetailsScreenModel.kt` `refresh` | `UpdateMangaFromRemote` (returns the extension's `CancellationException` as the failure) | rethrow: the screen stays refreshing | `ensureActive()` | none (the model needs most of the app) |
| `desktopApp/…/ui/reader/ReaderModel.kt` `init`, `loadAdjacent` | `getPageList` through `ChapterLoader` | rethrow: the reader stays loading | `ensureActive()` | none |
| `app-shared/src/main/…/library/LibraryUpdateRunner.kt` `updateOne` | `UpdateMangaFromRemote` via the desktop runner | rethrow: the entry ends without counting as failed | `ensureActive()`: the entry is failed, the update goes on | `LibraryUpdateRunnerTest` (fails with the old rethrow) |
| `desktop/extension-runtime/…/ExtensionRuntime.kt` `load` | source constructors | message `…: java.lang.reflect.InvocationTargetException` | unwraps it: message and cause name the `LinkageError` | `DexPipelineTest` (`NoClassDefFoundError`, `NoSuchMethodError`) |

Commits: b660e583ff (runtime), 06d96ce584 (cancellation, enhanced tracking, cookies), 61a09364ca (MDList logout).

## ExtensionRuntime: every LinkageError at instantiation

`load` already caught `Throwable` around `instantiateSources` (since 2622945950), so every `LinkageError`
(`NoClassDefFoundError`, `NoSuchMethodError`, `IncompatibleClassChangeError`, `VerifyError`, …) and an
`ExceptionInInitializerError` fail only that extension. Finding: reflection's `newInstance` wraps a constructor's
failure in an `InvocationTargetException` (an `Exception`), so even the old `catch (e: Exception)` caught it, but the
message named only the wrapper. Fixed and tested (b660e583ff). `MissingOnDesktop.of` already walked the causes.

## Left, and why

- Not extension calls (67): smoke harness (3), app lock / instance / single-instance / owner-only files / log file
  (10), notifiers (4), backups (4), tracker login and account (2), FlareSolverr (2), browser backends (2), system
  browser (2), updater, extension store fetch and install flow (load errors arrive as `ExtensionLoadException`), cookie
  clearing, Injekt lookups, Skia decodes (3), the local source's info edit, cover file actions, MangaDex session
  notice (2), the image decoder, the cover disk cache, `DesktopHttpLog` (rethrows; an `Error` passes unlogged to
  `UncaughtExceptionInterceptor`, which catches `Throwable` since master), APK inspection and signatures, dex
  conversion (5: `load` catches `Throwable` around the conversion, so a `StackOverflowError` there fails that
  extension; `StackMapFrames` per class and `DexTranslator` per class catch only `Exception`, so such an `Error` fails
  the whole extension instead of one class: a degradation, not a crash), the JavaScript bridges (DOM, crypto, engine
  memory).
- `source-js/src/iosMain/…/IosJsSourceStore.kt` `extension.metadata()` (2): a call into a JavaScript source on iOS. A
  JavaScript source cannot throw a Kotlin `Error`; the engine turns its throws into `JsSourceException`. Left for the
  iOS engineer; nothing here can compile or run it.
- `CatalogueScreen.filterListOrEmpty` still rethrows a `CancellationException` from the synchronous `getFilterList()`;
  it is not a suspend function, so it cannot tell its own cancellation apart. Callers run it inside `sourceCall`, which
  already uses `ensureActive()`.
- `ReaderModel` `preload`, `ReaderPageContent` decode and `ReaderModel` progress sync keep their rethrow: no state is
  left stuck (the transition item shows the chapter's state), or no extension is called.
- `TrackingScreenModel` tracker search: `runCatching` inside `withIOContext` swallows the screen's own cancellation,
  then rethrows it; not an extension call (tracker APIs).

## ISSUES.md (master's entries about remaining Error and cancellation sites)

Master #2068 removed its `Error` crash entries (all fixed there) and added one entry: "An extension's own
`CancellationException` silently stops migration, merging, merged updates, MangaDex tracking and downloads". Desktop
siblings:

| Place in the entry | Desktop |
|---|---|
| `migrateMangas` in `MigrationListScreenModel` | Same code: the file is borrowed (`app-shared/borrowed-app-sources.gradle.kts`), so desktop migration has the same issue and gets master's fix when it lands |
| `launchDownloadJob` / `getOrDownloadImage` in `Downloader` | Same code: borrowed, same issue |
| `mergeWithAnother` in `MangaScreen` | No sibling: desktop has no merge UI |
| `MergedSource.fetchChaptersAndSync` | No sibling: `MergedSource` is a placeholder type on desktop |
| MangaDex initial track in `LibraryUpdateJob.updateChapterList` | Desktop's library update is `CoroutineLibraryUpdateRunner` (no MangaDex initial-track step); its per-entry catch had the same rethrow and is fixed here (`LibraryUpdateRunner.updateOne`) |

The desktop-only screens with the same rethrow (source feed, feed, catalogue, manga refresh, reader, MDList logout)
are fixed here, so no new ISSUES.md entry is needed for them.

## Tests run

`:desktop:extension-runtime:test` `DexPipelineTest` (5), `ExtensionClassLoaderTest` (5); `:desktopApp:test`
`LibraryUpdateRunnerTest` (9), `ExtensionCancellationUiTest` (1), `MissingClassSourceUiTest` (3),
`ExtensionDetailsUiTest` (5), `DesktopExtensionManagerTest` (11), `SourceFeedUiTest` (6), `FeedUiTest` (10),
`BrowseCatalogueUiTest` (1), `TrackingTest` (32): all pass. With the old rethrow put back, `LibraryUpdateRunnerTest`
and `ExtensionCancellationUiTest` fail. Spotless check passes for `:desktopApp`, `:app-shared`,
`:desktop:extension-runtime`.
