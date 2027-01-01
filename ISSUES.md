# Known issues

Problems found in Komikku's code that are known but not fixed yet, usually because they are rare, minor or need a bigger change than the work that found them. Each entry says where the problem is, how to hit it, what a fix looks like, and whether upstream (mihon / TachiyomiSY) has fixed it.

When you fix an entry, delete it in the same commit. When you find a problem you won't fix now, add it here instead of leaving it in a review or a commit message. Keep each entry self-contained: name files and functions rather than line numbers, which go stale. Entries are grouped by area (downloads, WebView, Cloudflare): add a new one next to the entries it relates to, the same file or class first, and only at the end when it relates to none.

Severity: **race** = only under a thread-timing window, **minor** = small user impact, **leak** = resources kept longer than needed, **performance** = slow or unresponsive under load, **convention** = breaks a rule in `AGENTS.md` without a user-visible bug.

---

## `DownloadCache.addChapter` doesn't link source ids that share a download folder

- **Severity:** minor (needs a manga with the same title under two sources with the same folder name)
- **Where:** `addChapter` in `app/src/main/java/eu/kanade/tachiyomi/data/download/DownloadCache.kt`.
- **What happens:** a stored stub source and an installed source can share a download folder name. `renewCache` (mihon `deeb9b2584`, picked as `df0bb4e5c3`) and the disk-cache load (`e7879d8219`) map every id that shares a folder to one `SourceDirectory`. When neither id has a folder at renew time, `addChapter` creates a `SourceDirectory` for `manga.source` alone. The other id stays unmapped until the next renew, and `getTotalDownloadCount` (`distinctBy { it.dir?.uri }`) counts only one copy if the two ever end up as separate objects for the same folder.
- **How to hit it:** have a stub and an installed source with the same name, neither with downloads yet. Download a chapter under the installed one, then look at a same-titled manga of the stub before the cache renews.
- **Fix:** in `addChapter`, before creating a `SourceDirectory`, reuse an existing one whose `dir.uri` matches the folder `provider.findSourceDir(source)` returned, or register the new one for every source id with the same folder name.
- **Upstream:** not fixed; mihon/main and SY master have the same `addChapter`.

## `PagePreviewCache` flushes the DiskLruCache before committing, so a concurrent put is dropped

- **Severity:** performance (needs two concurrent puts of the same preview)
- **Where:** `putImageToCache` and `putPageListToCache` in `app/src/main/java/eu/kanade/tachiyomi/data/cache/PagePreviewCache.kt`, which call `diskCache.flush()` before `editor.commit()`.
- **What happens:** `commit()` flushes the journal itself, so the `flush()` only adds a grab of the cache-global monitor and a synchronous `trimToSize()` eviction per put. `DiskLruCache.edit(key)` rejects a second concurrent writer with `null`: `putImageToCache` throws `IOException`, which `PagePreviewFetcher.writeResponseToPagePreviewCache` logs before falling back to the network source, so the image still shows; `putPageListToCache` returns silently, so that list is not cached until the next request. The same pattern in `ChapterCache` opened the `.0` file before the first writer committed, which was the ENOENT reader crash fixed alongside its stripe locks; here the cost is a redundant fetch, not a missing image.
- **How to hit it:** `PagePreviewFetcher` and `GetPagePreviews` requesting the same preview at the same time, for example two page-preview cells, or page 1 scrolling into view while its list is fetched.
- **Fix:** the `ChapterCache` treatment: a per-key stripe lock around puts and checks, `commit()` alone, no extra `flush()`.
- **Upstream:** TachiyomiSY has the same flush-before-commit; mihon has no page-preview cache.

## Komikku's WebView renderer-crash handlers log with `logcat`, not `xLogE`

- **Severity:** convention
- **Where:** `onRenderProcessGone` in `app/src/main/java/eu/kanade/presentation/webview/EhLoginWebViewScreen.kt` (inside a `// KMK` block) and in `app/src/main/java/eu/kanade/tachiyomi/ui/setting/connections/DiscordLoginScreen.kt` (a Komikku-only file). Both were added by `d67b3b39b5` when picking mihon `649fc83ffa`, which only had the handlers in `WebViewScreenContent` and `CloudflareInterceptor`.
- **What happens:** nothing user-visible; `AGENTS.md` says "Logging – Komikku code: `xLogE()` / `xLog()` from `exh.log`. Mihon code: `logcat { }`".
- **Fix:** use `xLogE(...)` in both handlers. `DiscordLoginScreen` uses `logcat` elsewhere too (it came from Anikku), so switch those at the same time or leave the file consistent and note why.
- **Upstream:** not applicable (Komikku's own code). SY's `EhLoginWebViewScreen` has no renderer-crash handler.

## The WebView screen never destroys the WebViews of popup windows

- **Severity:** leak (pre-existing, from mihon)
- **Where:** the `WebView` `onDispose` and the `windowStack` in `app/src/main/java/eu/kanade/presentation/webview/WebViewScreenContent.kt`.
- **What happens:** every window a page opens with `window.open` (`onCreateWindow`) gets its own `WebView`, kept in `WebViewWindow.webView` so it can be shown again after going back. Only the WebView currently composed gets `onDispose`, and it is destroyed only when its window is no longer in `windowStack`. When the screen closes with popups open, the window is still on the stack, so no WebView is destroyed. They keep their page, clients and renderer resources until they are garbage collected. Because they stay alive with the shared `webClient`, all of them also get `onRenderProcessGone` when the renderer dies, so that handler must act only once per screen.
- **Fix:** when the composable leaves composition (a `DisposableEffect` over the screen), destroy every window's `webView`.
- **Upstream:** not fixed; mihon/main's dispose logic is unchanged, including after its Navigation 3 rewrite (`c0d3aeaeb5`).

## Other apps on the device can tunnel through the WebView proxy while it's on

- **Severity:** minor (only while a Cloudflare solve or the WebView screen is open, and the other app gains only Komikku's network identity)
- **Where:** `TunnelServer` in `core/common/src/main/kotlin/eu/kanade/tachiyomi/network/WebViewProxy.kt`.
- **What happens:** while `WebViewProxy` is held, `TunnelServer` listens on a random port of `127.0.0.1` and accepts a `CONNECT` to nearly any host and port from any local client, with no authentication. Loopback, link-local and multicast targets are refused, and at most 128 connections are open at a time, so it can't use up Komikku's threads and file descriptors. Another app on the device that finds the port can relay its own connections through Komikku, to the internet, to servers on the local network and to servers on the device's own network address. Its traffic then leaves as Komikku's: per-app firewall, VPN or data-saver rules meant for it apply Komikku's instead.
- **How to hit it:** open a source's site in WebView, find the listening port (for example by trying the ports of `127.0.0.1`), and send it `CONNECT example.com:443`.
- **Why it isn't fixed:** decided on 2026-12-21 and again on 2026-12-26 (review of komikku-app/komikku#2127). An app needs the `INTERNET` permission to reach the port at all, so it can already make every one of these connections directly and gains only Komikku's network identity. Each way to close it breaks something users need, while the proxy is on:
  - Refusing local addresses, the device's own included: self-hosted servers there stop loading in the WebView screen.
  - Accepting only `CONNECT` to port 443: HTTPS sites on other ports stop loading in the WebView screen.
  - Asking for a `Proxy-Authorization` secret: every WebView of the app has to answer the proxy's challenge, and ones that extensions create don't, so their HTTPS pages fail.
- **Fix:** none planned, for the reasons above. The connection limit stays: it stops another app from crashing Komikku, and normal use stays well below it.
- **Upstream:** not applicable; the proxy is Komikku's own, ported from Anikku `ad80399b` (komikku-app/anikku#376, for komikku-app/anikku#375), and neither mihon nor SY has one.

## Cookies removed with `AndroidCookieJar.remove` come back if the app is killed right after

- **Severity:** minor (only when the app is killed within moments of clearing cookies)
- **Where:** `remove` in `core/common/src/main/kotlin/eu/kanade/tachiyomi/network/AndroidCookieJar.kt`, called by "Clear cookies" in `WebViewScreenModel`, `WebViewActivity` and `ExtensionDetailsScreenModel`, by `DiscordLoginScreen` and by `CloudflareInterceptor`.
- **What happens:** `remove` expires the cookies in `CookieManager` but never calls `CookieManager.flush()`, so the change stays in memory until the WebView's cookie store writes to disk on its own schedule. If the app is killed before that, the next start reads the removed cookies back from disk.
- **How to hit it:** open a source's site in WebView, choose "Clear cookies", force-stop the app right away and open the site again: its cookies, `cf_clearance` included, are back.
- **Fix:** call `CookieManager.flush()` after removing. It blocks on disk I/O, and the WebView screen calls `remove` on the main thread, so flush from a background thread there.
- **Upstream:** not fixed; mihon/main and SY master don't flush in `remove` either.

## Source login cookies are written to logcat with Extra logging, in release builds too

- **Severity:** minor (only with the EH log level set to Extra, which release builds default to Minimal for, and only if a full logcat or an Android bug report is then shared)
- **Where:** the `HttpLoggingInterceptor` in `clientBuilder` in `core/common/src/main/kotlin/eu/kanade/tachiyomi/network/NetworkHelper.kt`, which Komikku adds under `EHLogLevel.isExtraLogging()` rather than only in debug builds.
- **What happens:** it logs every request's headers. `Authorization` and the token query parameters are redacted, but `Cookie` and `Set-Cookie` aren't, so session cookies such as E-Hentai's `ipb_pass_hash` and other sources' login cookies reach logcat. They don't reach the log files in the storage folder, as OkHttp's default logger writes to logcat and not to XLog, nor the crash logs users share from the app, which only hold error lines (`logcat *:E`).
- **How to hit it:** in a release build, set the log level to Extra, restart the app, browse ExHentai, and read `adb logcat`: the requests' `Cookie` lines hold `ipb_member_id` and `ipb_pass_hash`.
- **Fix:** none planned: the cookies are kept on purpose, as they show whether `cf_clearance` was sent or replaced when a Cloudflare solve fails. `redactHeader("Cookie")` and `redactHeader("Set-Cookie")` outside debug builds would close it, at the cost of that detail in logcats from users on release builds.
- **Upstream:** not applicable; mihon and SY log headers only in debug builds.

## A clearance earned in the WebView screen is lost if a background solve's challenge fails meanwhile

- **Severity:** race (only when the site is solved by hand during the up to 30 s of a background solve whose own challenge then reports a failure)
- **Where:** the end of `resolveWithWebView` in `core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareInterceptor.kt`.
- **What happens:** when a background solve gives up, a new `cf_clearance` is kept and tried, as the WebView screen may have earned it. When Cloudflare reports the background challenge as failed (`challengeFailed`), any clearance is removed instead, whoever earned it, so the source stays blocked although the user just solved it.
- **How to hit it:** let a source on a challenged site load in the background, solve the challenge by hand in the WebView screen meanwhile, and have the background challenge fail after that.
- **Fix:** send the request with the new clearance first, and only remove it if the site challenges it again. That has to happen after the host's write lock is released, or a source's interceptor waiting for its own request can hang (see `intercept`), the Android user agent attempt then has to compare with the new clearance instead of the old one, and requests that wait for the solve must not each solve it again when the clearance turns out to be bad.
- **Upstream:** not fixed; mihon/main and SY master remove the clearance after any failed solve, and Anikku has the same code as Komikku.

## `CloudflareInterceptor.hostLocks` is never pruned

- **Severity:** leak (small)
- **Where:** the per-host lock map in `core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareInterceptor.kt` (mihon `5a5ff22c37`, picked as `cd262d11d9`).
- **What happens:** `intercept` creates an entry for every host the shared client contacts, before knowing whether a challenge happens, and nothing removes it. Every CDN and image host the app ever reaches keeps a lock object for the life of the process.
- **Fix:** only keep state for hosts that returned a challenge (take the lock only when an entry exists, create it on the first challenge), or use a bounded or weak-valued map.
- **Upstream:** not fixed in mihon/main.

## The cherry-pick log's copy check treats app names in code as the same name

- **Severity:** minor (only the cherry-pick log tooling; needs an SY copy whose only difference is an app name in code)
- **Where:** `APP_NAME_RE` and its use in `diff_lines`, in `.claude/skills/cherrypick-log/update_cherrypick_log.py`.
- **What happens:** `diff_lines` replaces Mihon, Tachiyomi, TachiyomiSY and Komikku with one placeholder on every changed line, so that strings such as "… stored in Mihon" match their SY copy. It also does so in code, and the pattern has no word boundary at the end, so `MihonSettings` and `TachiyomiSettings` compare as the same identifier. `copy_check` can then find no difference between an SY copy and its mihon original that differ only in such a name, and the SY row becomes `O` without review. The README says the names count as one only in strings.
- **How to hit it:** an SY copy of a mihon commit that keeps a `Tachiyomi…` class or function where mihon renamed it to `Mihon…`, with no other difference. `update` marks the SY row `O` once master has the mihon commit.
- **Fix:** replace the names only in user-facing text: in string resources (`i18n*/**/strings.xml`, `plurals.xml`) and inside string literals of code lines, leaving identifiers alone.
- **Upstream:** not applicable (Komikku's own tooling).

## The cherry-pick log's `update` can overwrite a `mark` made while it runs

- **Severity:** race (only the cherry-pick log tooling; needs two processes writing `cherrypick_log.md` at once)
- **Where:** `cmd_update` and `cmd_mark` in `.claude/skills/cherrypick-log/update_cherrypick_log.py`.
- **What happens:** `cmd_update` reads the log's rows at the start, spends seconds to minutes fetching and detecting, then rewrites the whole file from that snapshot. A `mark` (or another `update`) that writes the file in between is lost: its status and note disappear with no warning. Two agents working in the same checkout hit this: one `update` rewrote the log while another session amended the commit holding it, dropping 576 rows' statuses and notes until the file was restored from git.
- **How to hit it:** start `update` (with a fetch, so it runs long), and run `mark <hash> --note …` from another shell before it finishes. The note is gone afterwards.
- **Fix:** take an exclusive lock (`fcntl.flock` on a lock file next to the log) around read-modify-write in both commands, or have `cmd_update` re-read the file just before writing and refuse (or merge Status and Notes) when it changed since the start.
- **Upstream:** not applicable (Komikku's own tooling).

## The cherry-pick log's `added_by` can't find a library declared with `group =` and `name =`

- **Severity:** minor (only the cherry-pick log tooling; neither mihon's nor TachiyomiSY's catalogs use that form today)
- **Where:** `name_pattern` and `Builder.added_by` in `.claude/skills/cherrypick-log/update_cherrypick_log.py`.
- **What happens:** `added_by` finds the upstream commit that first added a missing dependency by searching for `group:artifact` as a whole name. A catalog line written as `x = { group = "g", name = "a", version.ref = "v" }` never contains `g:a`, so the search finds nothing (or only an older build-script line), and Details say ``added by: not found`` instead of naming the commit and its status. `catalog_entries` itself reads that form fine, so the dependency is still reported missing.
- **How to hit it:** an upstream commit adds a library in the `group =` / `name =` form, and a later Renovate bump of it, co-authored by a person, is missing here.
- **Fix:** also search with a pattern that matches both fields on one line, such as `group *= *"g".*name *= *"a"` (and the reverse order), and take the oldest commit either search finds.
- **Upstream:** not applicable (Komikku's own tooling).

## `sync_log_rows.py` can put the rows a pick touched in the wrong order

- **Severity:** minor (only the cherry-pick log's order; the next full `update` corrects it)
- **Where:** `place` in `.claude/skills/cherry-pick/sync_log_rows.py`.
- **What happens:** `place` moves each row the pick touched to just above the next row that follows it in the order `update` computed, and leaves every other row where it was. When that `update` also moved rows the pick didn't touch (for example the SY-only commits that follow an SY copy which a pick detached from its mihon original), the untouched rows keep their old order, which can disagree with the computed one. The touched rows are then placed against neighbors in that old order, and two of them can end up swapped: with rows `a, b, c, d`, touched rows `a, b` and computed order `a, d, b, c`, the result is `b, c, a, d`.
- **How to hit it:** pick a commit whose `mark` changes a row that anchors other rows (an SY copy whose mihon original becomes `O`), so that `update --no-fetch` moves rows the pick didn't touch, then run `sync_log_rows.py`.
- **Fix:** keep the touched rows in their computed order among themselves: place them as one sequence, each relative to the nearest untouched row that keeps its relative position in both orders, or also move the untouched rows `update` moved because of the touched ones.
- **Upstream:** not applicable (Komikku's own tooling).

## What's new from the just-updated dialog is lost if the activity is recreated during the lookup

- **Severity:** minor (only while the release notes are being fetched, usually under a second)
- **Where:** `onOpenWhatsNew` of the `WhatsNewDialog` in `MainActivity.onCreate` (`app/src/main/java/eu/kanade/tachiyomi/ui/main/MainActivity.kt`), which calls `AboutScreen.getReleaseNotes`.
- **What happens:** the lookup runs on `Migrator.scope`, not the activity, and its result pushes `WhatsNewScreen` with `navigator?.push`, the field of the activity that started it. If the activity is recreated (rotation, theme change) before the lookup ends, the screen goes to the old activity's navigator and never shows. `isCheckingWhatsNew` is only remembered, so the new activity also forgets the lookup; a pending app update then shows right away.
- **How to hit it:** update the app, tap "What's new" in the just-updated dialog and rotate the device before the screen opens.
- **Don't just save `isCheckingWhatsNew`:** making it `rememberSaveable` (suggested in review of komikku-app/komikku#2051) is worse than the bug. `Migrator.scope` is an app-wide `CoroutineScope(Dispatchers.IO + Job())`, so the lookup outlives the activity, and its `onFinish` clears the `isCheckingWhatsNew` state of the composition that started it. The recreated activity restores its own copy as `true`, and nothing ever sets that copy back to `false`. `CheckForUpdates` waits on that flag (`isShowingWhatsNew`) before pushing a pending update, so the update screen would never show while the app process lives, instead of showing too early.
- **Fix:** run the lookup in the composition (`rememberCoroutineScope`) or keep its result in saved state (as `CheckForUpdates` does with `pendingUpdate`), and push `WhatsNewScreen` from the current navigator.
- **Upstream:** not applicable (the What's new flow is Komikku's own).

## A replaced or cancelled app update download keeps writing to `update.apk`

- **Severity:** race (needs a download replaced while it runs, then a network error in the old one)
- **Where:** `downloadFileWithResume` in `core/common/src/main/kotlin/eu/kanade/tachiyomi/network/NetworkHelper.kt` (Komikku's `5a893927a3`), called from `downloadApk` in `app/src/main/java/eu/kanade/tachiyomi/data/updater/AppUpdateDownloadJob.kt`.
- **What happens:** the function is blocking code: it never checks whether its worker was cancelled, never cancels the OkHttp call, and `exponentialBackoff` sleeps the thread. When WorkManager cancels the worker (`AppUpdateDownloadJob.stop`, `cancelScheduled`, or `start` replacing it with `ExistingWorkPolicy.REPLACE`), the old download keeps running until its stream ends or it runs out of retries. Each retry reopens `outputFile` by path and resumes from its length. If the new worker downloads another URL, it has deleted `update.apk` and started the new APK there, so the old worker appends bytes of the old release at the new file's length and the install fails as an invalid package. A replacement of the same URL writes the same bytes at the same offsets, which is harmless.
- **How to hit it:** while an auto-download of a stable release runs, tap Download in What's coming (a preview APK). Lose the network briefly so the old download fails and retries before the new one finishes.
- **Fix:** make the loop cancellable: pass the worker's `isStopped` (or make the function `suspend` and use `ensureActive`), check it between reads and before each retry, and cancel the call when it is set. Or download each URL to its own temporary file and rename it to `update.apk` when complete.
- **Not fixed in komikku-app/komikku's feat/app-update:** the trigger is rare and the fix changes the shared network helper in `core/common`, which is beyond that branch's update-check changes.
- **Upstream:** not applicable (Komikku's own resume download; mihon and SY download the update without it).

## A resumed app update download is corrupted when the server ignores `Range`

- **Severity:** minor (GitHub's release downloads honor `Range`; needs a server or proxy that doesn't)
- **Where:** `downloadFileWithResume` and `saveResponseToFile` in `core/common/src/main/kotlin/eu/kanade/tachiyomi/network/NetworkHelper.kt`.
- **What happens:** a resumed request sends `Range: bytes=<length>-`, and any successful response is written from that offset. A server that ignores the header answers 200 with the whole file, which is then written after the bytes already there: the APK grows by the part already downloaded and fails to install. `downloadApk` keeps a partial `update.apk` of the same URL on purpose so that it resumes, so every interrupted download goes through this path.
- **How to hit it:** interrupt an app update download, then resume it through a proxy or mirror that strips `Range` or answers 200.
- **Fix:** write from the offset only for a 206. For a 200 with `downloadedBytes > 0`, truncate the file (`setLength(0)`) and write from 0.
- **Not fixed in komikku-app/komikku's feat/app-update:** unlikely with GitHub, and the small fix belongs with the cancellation fix above in the shared helper.
- **Upstream:** not applicable (Komikku's own resume download).

## Kavita and Suwayomi source IDs are computed in two places

- **Severity:** minor (no user impact today; the copies can drift apart)
- **Where:** `KAVITA_IDS` and `SUWAYOMI_IDS` in `source-api/src/commonMain/kotlin/exh/source/SourceIds.kt` (used by `Kavita.getAcceptedSources` and `Suwayomi.getAcceptedSources`), and the ID computations in `Kavita.loadOAuth` (`app/src/main/java/eu/kanade/tachiyomi/data/track/kavita/Kavita.kt`) and `SuwayomiApi` (`app/src/main/java/eu/kanade/tachiyomi/data/track/suwayomi/SuwayomiApi.kt`).
- **What happens:** the trackers accept sources by ID, and the accepted IDs come from `sourceIdOf` in `SourceIds.kt`. The tracker code still hashes the same keys (`kavita_<n>/all/1`, `tachidesk/en/1`) with its own MD5 code to find the source it reads preferences from. If one side changes its key (an extension renames its source or bumps `versionId`) and the other doesn't, the tracker accepts a source it can't log in to, or logs in to one it no longer accepts. `SourceIdsTest` pins both constants to today's values, so only a change to `SourceIds.kt` is caught.
- **Fix:** have `Kavita.loadOAuth` loop over `KAVITA_IDS.withIndex()` (the set keeps the order of instances 1 to 3, which `oauth.authentications` is indexed by) and `SuwayomiApi` use `SUWAYOMI_IDS.single()`, deleting their MD5 code.
- **Not fixed in komikku-app/komikku's chore/source-id-matching:** that branch only replaces class-name matching with ID matching, and both files are mihon code; changing how they find their source is a separate change to upstream code.
- **Upstream:** not applicable (mihon matches these trackers by class name and computes the IDs only in the tracker code).

## Delegated source IDs are kept after their extension is uninstalled

- **Severity:** minor (until the app restarts)
- **Where:** `toInternalSource` and `currentDelegatedSources` in `app/src/main/java/eu/kanade/tachiyomi/source/AndroidSourceManager.kt`, and `handleSourceLibrary` in `app/src/main/java/exh/source/SourceHelper.kt`.
- **What happens:** `toInternalSource` adds an entry to `currentDelegatedSources` for every delegated extension source, and nothing removes one. When a delegated extension (MangaDex, NHentai, Pururin, 8Muses, LANraragi) is uninstalled, its IDs stay in `mangaDexSourceIds`, `nHentaiSourceIds`, `lanraragiSourceIds` and `metadataDelegatedSourceIds` until the process restarts, so its manga are still treated as delegated (for example by the MangaDex follows sync in `LibraryUpdateJob`, or `isMetadataSource`).
- **How to hit it:** uninstall the MangaDex extension while the app runs, then run a library update with MangaDex follows sync on.
- **Fix:** rebuild `currentDelegatedSources` from the delegated sources of each extension-list emission (replace its contents in one step, so `handleSourceLibrary` runs once), instead of only adding to it.
- **Not fixed in komikku-app/komikku's chore/source-id-matching:** the problem predates that branch (class-name matching had it too), and the fix changes how the map is filled, beyond replacing class names with IDs.
- **Upstream:** not fixed; SY master fills the map the same way.

## A cold start loads every installed extension on the main thread, twice

- **Severity:** performance (grows with the number of installed extensions; with 272 of them a Galaxy Note 10+ took 36 s from process start to the first frame, about 30 s of it here)
- **Where:** `init` and `initExtensions` in `app/src/main/java/eu/kanade/tachiyomi/extension/ExtensionManager.kt`, `loadExtensions` in `app/src/main/java/eu/kanade/tachiyomi/extension/util/ExtensionLoader.kt`, and `checkForUpdates` in `app/src/main/java/eu/kanade/tachiyomi/extension/api/ExtensionApi.kt`, called from the "Extensions updates" `LaunchedEffect` in `MainActivity`.
- **What happens:** `ExtensionManager`'s `init` calls `initExtensions()`, so the thread that first asks Injekt for it, the main thread on a normal start, runs `ExtensionLoader.loadExtensions`. That function is `runBlocking { extPkgs.map { async { loadExtension(...) } }.awaitAll() }`: `async` without a dispatcher runs on the blocked thread, so the extensions load one after another (class loader, sources, icon). Then `MainActivity` calls `ExtensionApi().checkForUpdates(context)` on the main dispatcher on every cold start (since `79c978898f`), and only its `findExtensions()` moves to IO: its own `ExtensionLoader.loadExtensions(context)` loads everything again on the main thread, after the first frame was requested. Any process death in the background (see the storage provider one fixed in `EnhancedFilePrinter`, a crash, a trim) therefore shows as a long freeze when the app is reopened.
- **How to hit it:** install a few hundred extensions, force-stop the app and open it. `adb logcat` shows `Displayed .../MainActivity: +36s` and `Davey! duration=14750ms`, with the `Unsupported class loader` lines of every extension on the main thread, in two runs.
- **Fix:** pick mihon `5fa5f7e159` (below). For the second pass, take the installed extensions from `ExtensionManager.installedExtensionsFlow` in `checkForUpdates` instead of loading them again, or at least wrap the call in `withIOContext`.
- **Upstream:** mihon `5fa5f7e159` "Load extensions off the main thread (#3788)" (SY `b884b203a1`) fixes the first pass and is not picked yet; its follow-up `270b78ba95` "Wait for extensions to load before the list is propagated (#3841)" goes with it. The second pass is removed by mihon `fdc2d40a1d` "Reload extensions when relevant settings are updated (#3954)", which passes the extensions `ExtensionManager` already loaded to `checkForUpdates`; that commit sits on a chain of unpicked ones (Metro DI `b2015d1ef3`, `5fadea61e7`, `7f342ca076`, `0fbaa1ecec`, `0e0bc6972a`, `e6d8efe6f8`), so only its `checkForUpdates` part can be taken early. mihon/main has since reworked the loader further (`b15af71b94` loads the icons through Coil) and no longer has `ExtensionApi`.

## Switching the global search filter refetches results that were waiting for the next batch

- **Severity:** minor (a few extra network requests)
- **Where:** `search` and `collectResults` in `app/src/main/java/eu/kanade/tachiyomi/ui/browse/source/globalsearch/SearchScreenModel.kt`.
- **What happens:** sources send their results through a channel to one collector, which adds them to the state at most every 200 ms. Switching between Pinned and All with the same query cancels the running search, and the results still queued in its channel are dropped, so `search` sees those sources as loading and fetches them again.
- **How to hit it:** search with the Pinned filter and tap All while results are still arriving.
- **Why the results are batched:** each source used to add its result and re-sort the whole result map inside `mutableState.update`. With hundreds of sources finishing together, `update` reran the sort for every concurrent write: up to 62 threads in `sortComparator`, the app at 700–880% CPU, and an ANR while the main thread recomposed the list once per source. One collector that sorts once per batch removes the retries and caps recomposition at five times a second. The refetch is the price: up to 200 ms of finished results can be lost on a filter switch, against a CPU storm on every search with many sources.
- **Fix:** keep the running search's channel in a field and, when `search` reuses the previous results for the same query, drain that channel into them before it builds the new item map.
- **Upstream:** mihon/main doesn't refetch here because it adds each result as soon as it arrives, so nothing is queued when the search is cancelled. But it pays for that by re-sorting the whole result map inside `update` in `SearchViewModel` for every result, which is exactly what causes the CPU storm and ANR described above.

## An extension's own `CancellationException` silently stops migration, merging, merged updates, MangaDex tracking and downloads

- **Severity:** minor (needs an extension that throws a `CancellationException` itself, such as its own `withTimeout` firing)
- **Where:** the catches that rethrow every `CancellationException` around extension calls: `migrateMangas` in `app/src/main/java/mihon/feature/migration/list/MigrationListScreenModel.kt`, `mergeWithAnother` in `app/src/main/java/eu/kanade/tachiyomi/ui/manga/MangaScreen.kt`, `fetchChaptersAndSync` in `app/src/main/java/eu/kanade/tachiyomi/source/online/all/MergedSource.kt`, the MangaDex initial-track catch in `updateChapterList` in `app/src/main/java/eu/kanade/tachiyomi/data/library/LibraryUpdateJob.kt`, and the catches in `launchDownloadJob` and `getOrDownloadImage` in `app/src/main/java/eu/kanade/tachiyomi/data/download/Downloader.kt`.
- **What happens:** `if (e is CancellationException) throw e` can't tell the coroutine's own cancellation from a `CancellationException` the extension throws, so the extension's one ends the coroutine it runs in as if the user had cancelled it, without an error: the migration stops and closes its dialog, the merge does nothing, a merged title's chapter update ends, the library update stops adding the initial MangaDex track to the rest of that source's titles, and a download's job ends while the chapter stays marked as downloading, so the downloader waits on it and starts no other chapter of that source until the queue changes.
- **How to hit it:** use an extension whose `getChapterList` or `getPageList` wraps its request in `withTimeout`, and let it time out during a migration, a merged title's update or a download.
- **Fix:** replace the rethrow with `ensureActive()` (or `currentCoroutineContext().ensureActive()` in a plain `suspend fun`), so only the coroutine's own cancellation is rethrown and the extension's one is handled as a failure, as global search, the deep link screen and MangaDex Random do since komikku-app/komikku#2068.
- **Not fixed in komikku-app/komikku#2068:** that PR fixes crashes; these stop an operation without crashing, mostly in upstream code, and each needs its own check of what a failure there should do.
- **Upstream:** not fixed; `Downloader` rethrows the same way in mihon/main and SY master, and so do `MergedSource` and the merge in `MangaScreen` in SY master.

## Sync can take an entry's library state from a stale time after migration 49

- **Severity:** minor (needs conflicting changes made on two devices before they updated, with one of them not synced before then)
- **Where:** `data/src/main/sqldelight/tachiyomi/migrations/49.sqm`, and the merge in `mergeMangaLists` in `app/src/main/java/eu/kanade/tachiyomi/data/sync/service/SyncService.kt`, which takes the library state from the side with the newer `favoriteModifiedAt`.
- **What happens:** migration 49 can't recover every real library time from the stored data, so the first sync after updating can settle three cases the wrong way:
  - **Migrated entries:** migration 49 replaces the refresh-stamped times of library entries with their `date_added`, but `MigrateMangaUseCase` keeps the old entry's `dateAdded` when migrating with replace. So the new entry's time is the date it was first added on the old source, not the migration time, and a removal made on the other device in between wins and drops the entry from this device's library once that removal has reached the sync file (migration 49 clears one that hasn't, see the next case).
  - **Removals made before updating:** migration 49 clears the time on every entry outside the library, since before migration 48 opening a page stamped one there too, and those stamps can't be told apart from removals. Sync doesn't send an entry without a time, so a removal not synced before updating comes back from a device that still has the entry in its library. This also clears the real times of removals made since migration 48 on v1.14.2 and preview builds, and stops syncing the reading progress of entries outside the library until they're added or removed again.
  - **Page opens already synced:** the clear only reaches this device's database. The sync file keeps every entry a past sync wrote to it, stale times included, and the merge keeps entries that only the file has, so a page-open stamp that a sync uploaded before updating, or that a device not updated yet still sends, can still be newer than this device's add time (from `date_added`, see migrated entries) and drop the entry from its library. With sync running on app start or library update, most stamps made before updating are already in the file.
- **How to hit it:**
  - Migrated entries: on device 1, migrate an entry to X with replace and don't sync. On device 2, remove X after its original add date but before the migration, and sync. Update device 1 and sync: X leaves its library.
  - Removals: on device 1, remove X and don't sync, while device 2 still has X in its library. Update both and sync: X is back in device 1's library.
  - Page opens: on device 1, add X and don't sync. On device 2, still on v1.14.1, open X's page without adding it, then sync (or sync later from v1.14.2, which no longer stamps opens but still sends the old stamp). Update device 1 and sync: X leaves its library.
- **Fix:** none from stored data, which doesn't record the migration time or tell a page open from a removal, and the sync file doesn't record which build wrote a time either. Only times stamped before migration 49 runs on every syncing device are affected: since then the trigger stamps the time of each add and removal, a migration included.
- **Upstream:** not applicable; `favorite_modified_at` sync is Komikku's.

## A waiting Discord request keeps the closed reader in memory

- **Severity:** leak (one closed `ReaderActivity` for up to about 30 s, only while Discord is slow to answer)
- **Where:** `updateDiscordRPC` in `app/src/main/java/eu/kanade/tachiyomi/ui/reader/ReaderActivity.kt`, which passes `this@ReaderActivity` as `context` to `DiscordRPCService.setReaderActivity` and `setScreen`.
- **What happens:** `setReaderActivity` holds the context while it waits for the cover's Discord address in `discordScope`, which isn't tied to the activity, and the request in `RPCExternalAsset.getDiscordUri` can't be cancelled. If the reader is closed meanwhile, it stays in memory until the request ends, at most OkHttp's 30 s read timeout. `DiscordThumbnailCache` makes this rarer, since a cover already known isn't asked for again.
- **How to hit it:** with Rich Presence on and a slow connection to Discord, open a chapter of an entry not opened before in this run of the app and close the reader right away; a heap dump within 30 s still has the `ReaderActivity`.
- **Fix:** not simply `applicationContext`: the context is used for the presence texts, and on Android 12 and older the app's own language (`AppCompatDelegate.setApplicationLocales`) only applies to activities, so the texts would fall back to the system language. Resolve the texts with the activity before launching, or pass a context made with `createConfigurationContext` for the app's locales. The service's own context, used after a start or restart, has the same language problem on those versions.
- **Upstream:** not fixed; Anikku has the same leak in its player (komikku-app/anikku#387 logged it there), and mihon and SY have no Rich Presence.
