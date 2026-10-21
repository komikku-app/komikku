# Known issues

Problems found in Komikku's code that are known but not fixed yet, usually because they are rare, minor or need a bigger change than the work that found them. Each entry says where the problem is, how to hit it, what a fix looks like, and whether upstream (mihon / TachiyomiSY) has fixed it.

When you fix an entry, delete it in the same commit. When you find a problem you won't fix now, add it here instead of leaving it in a review or a commit message. Keep each entry self-contained: name files and functions rather than line numbers, which go stale. Entries are grouped by area (downloads, WebView, Cloudflare): add a new one next to the entries it relates to, the same file or class first, and only at the end when it relates to none.

Severity: **race** = only under a thread-timing window, **minor** = small user impact, **leak** = resources kept longer than needed, **convention** = breaks a rule in `AGENTS.md` without a user-visible bug.

---

## `DownloadCache.addChapter` doesn't link source ids that share a download folder

- **Severity:** minor (needs a manga with the same title under two sources with the same folder name)
- **Where:** `addChapter` in `app/src/main/java/eu/kanade/tachiyomi/data/download/DownloadCache.kt`.
- **What happens:** a stored stub source and an installed source can share a download folder name. `renewCache` (mihon `deeb9b2584`, picked as `df0bb4e5c3`) and the disk-cache load (`e7879d8219`) map every id that shares a folder to one `SourceDirectory`. When neither id has a folder at renew time, `addChapter` creates a `SourceDirectory` for `manga.source` alone. The other id stays unmapped until the next renew, and `getTotalDownloadCount` (`distinctBy { it.dir?.uri }`) counts only one copy if the two ever end up as separate objects for the same folder.
- **How to hit it:** have a stub and an installed source with the same name, neither with downloads yet. Download a chapter under the installed one, then look at a same-titled manga of the stub before the cache renews.
- **Fix:** in `addChapter`, before creating a `SourceDirectory`, reuse an existing one whose `dir.uri` matches the folder `provider.findSourceDir(source)` returned, or register the new one for every source id with the same folder name.
- **Upstream:** not fixed; mihon/main and SY master have the same `addChapter`.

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

## `CloudflareInterceptor.hostLocks` is never pruned

- **Severity:** leak (small)
- **Where:** the per-host lock map in `core/common/src/main/kotlin/eu/kanade/tachiyomi/network/interceptor/CloudflareInterceptor.kt` (mihon `5a5ff22c37`, picked as `cd262d11d9`).
- **What happens:** `intercept` creates an entry for every host the shared client contacts, before knowing whether a challenge happens, and nothing removes it. Every CDN and image host the app ever reaches keeps a lock object for the life of the process.
- **Fix:** only keep state for hosts that returned a challenge (take the lock only when an entry exists, create it on the first challenge), or use a bounded or weak-valued map.
- **Upstream:** not fixed in mihon/main.

## A chapters-only update can overwrite a delegated source's metadata with the extension's

- **Severity:** minor (needs a delegated extension built on extension lib 1.6 that returns details it wasn't asked for)
- **Where:** `getMangaUpdate` in `source-api/src/commonMain/kotlin/exh/source/DelegatedHttpSource.kt` (SY `27a276465e`, Fix delegated sources not saving metadata), and `UpdateMangaFromRemote.invoke` in `app/src/main/java/mihon/domain/source/interactor/UpdateMangaFromRemote.kt`, which saves `update.manga` whatever `fetchDetails` was.
- **What happens:** when `fetchDetails` is false, `getMangaUpdate` passes the request to the extension's own `getMangaUpdate` and returns `update?.manga` ahead of the manga it was given. The lib 1.6 contract lets an extension return changed details regardless of the flags, so its plain fields (description, tags) replace the metadata the delegated source (NHentai, 8muses, Pururin, LANraragi) parsed. Before this pick, Komikku returned the manga it was given.
- **How to hit it:** turn off automatic metadata refresh, have a delegated entry whose extension is on lib 1.6 and returns details with its chapters, and run a library update.
- **Fix:** in `getMangaUpdate`, fall back to `update?.manga` only when `fetchDetails` is true: `asyncManga?.await() ?: update?.manga?.takeIf { fetchDetails } ?: manga`.
- **Upstream:** not fixed; SY master has the same `getMangaUpdate`.

## The cherry-pick log's copy check treats app names in code as the same name

- **Severity:** minor (only the cherry-pick log tooling; needs an SY copy whose only difference is an app name in code)
- **Where:** `APP_NAME_RE` and its use in `diff_lines`, in `.claude/skills/cherrypick-log/update_cherrypick_log.py`.
- **What happens:** `diff_lines` replaces Mihon, Tachiyomi, TachiyomiSY and Komikku with one placeholder on every changed line, so that strings such as "… stored in Mihon" match their SY copy. It also does so in code, and the pattern has no word boundary at the end, so `MihonSettings` and `TachiyomiSettings` compare as the same identifier. `copy_check` can then find no difference between an SY copy and its mihon original that differ only in such a name, and the SY row becomes `O` without review. The README says the names count as one only in strings.
- **How to hit it:** an SY copy of a mihon commit that keeps a `Tachiyomi…` class or function where mihon renamed it to `Mihon…`, with no other difference. `update` marks the SY row `O` once master has the mihon commit.
- **Fix:** replace the names only in user-facing text: in string resources (`i18n*/**/strings.xml`, `plurals.xml`) and inside string literals of code lines, leaving identifiers alone.
- **Upstream:** not applicable (Komikku's own tooling).

## `sync_log_rows.py` can put the rows a pick touched in the wrong order

- **Severity:** minor (only the cherry-pick log's order; the next full `update` corrects it)
- **Where:** `place` in `.claude/skills/cherry-pick/sync_log_rows.py`.
- **What happens:** `place` moves each row the pick touched to just above the next row that follows it in the order `update` computed, and leaves every other row where it was. When that `update` also moved rows the pick didn't touch (for example the SY-only commits that follow an SY copy which a pick detached from its mihon original), the untouched rows keep their old order, which can disagree with the computed one. The touched rows are then placed against neighbors in that old order, and two of them can end up swapped: with rows `a, b, c, d`, touched rows `a, b` and computed order `a, d, b, c`, the result is `b, c, a, d`.
- **How to hit it:** pick a commit whose `mark` changes a row that anchors other rows (an SY copy whose mihon original becomes `O`), so that `update --no-fetch` moves rows the pick didn't touch, then run `sync_log_rows.py`.
- **Fix:** keep the touched rows in their computed order among themselves: place them as one sequence, each relative to the nearest untouched row that keeps its relative position in both orders, or also move the untouched rows `update` moved because of the touched ones.
- **Upstream:** not applicable (Komikku's own tooling).
