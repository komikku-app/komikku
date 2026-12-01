Status: macOS on-device tester — run 2 in progress (screen unlocked): first pass items 1–8 and the `android.graphics`
pages done; failures F2–F3 found (see "Failures"); left: items 9–14, re-tests, merge areas, tracker login dialog

# On-device pass of the packaged macOS app (track C1)

The packaged app image (`:desktopApp:createDistributable`, `Komikku.app`) built from `multiplatform`, started on an
Apple silicon Mac with a fresh data folder per run (`JAVA_TOOL_OPTIONS=-Dkomikku.dataDir=<folder>
Komikku.app/Contents/MacOS/Komikku`). Driven through the screen, without changing any system setting. Real public
sources and extension repositories, read-only browsing, no account logged in, no NSFW content.

Result per item: **passed**, **failed** (steps, what happened, log excerpt, suspected cause, owner proposal) or **not
testable** (why).

## Build under test

Run 2 (2026-12-02): `Komikku.app` from `:desktopApp:createDistributable` on `672068192a`, not rebuilt during the run.
macOS 27.2.1 (26B131), Apple silicon, one 1920 × 1080 display at 1x, light system appearance (the app follows its own
dark default theme), a dark wallpaper. Screen unlocked; driven with synthetic mouse / keyboard events while the
maintainer's own Komikku and other roles' Gradle runs were active on the same Mac (see "Notes on the run").
Data folders: `<scratch>/data-run2a` (and later ones per item). Started from a shell
(`JAVA_TOOL_OPTIONS=… Komikku.app/Contents/MacOS/Komikku`) and, from the first relaunch on, with
`open -n -a Komikku.app --env JAVA_TOOL_OPTIONS=…` (the way Finder starts it).

Run 1 (2026-11-28): `Komikku.app` from `:desktopApp:createDistributable` on `4b8ca53b7e` (it contains the template
icon, `c3dc567f16`) plus other roles' uncommitted work in the shared tree at that moment (compat-layer `Uri` / `UniFile`
changes, `DesktopExtensionManager`, backup service), built with JDK 21 (the default JDK of this Mac is 27, whose
`jlink` lacks `jdk.random`: `createRuntimeImage` fails with "Module jdk.random not found" unless `JAVA_HOME` points to
JDK 21; the lock wrapper does not set it). macOS 27.2.1, Apple silicon, one 1920 × 1080 display at 1x, light
appearance, a dark wallpaper.

### Run 1: the screen was locked

The Mac's screen was locked during the whole run (frontmost process `loginwindow`). What that allows:
- the app's own window can be captured and clicked (app-scoped tools; it keeps drawing);
- **no keyboard input reaches it** (the app is not active, so macOS drops its key events; a focused text field stays
  empty), so nothing that needs typing (extension store address, search, PIN, names) can be done;
- the menu bar, the Dock, notification banners, native panels (Save / Open / folder) and other windows than the main one
  cannot be seen (a capture of the display shows the lock screen).

### Headless checks on this Mac (ANSWER 003 item 3)

- Packaged `--self-test` with the four pinned real extensions (`.github/desktop-test-extensions.txt`, fetched and
  SHA-256-checked by `.github/scripts/desktop_test_extensions.sh`): **passed** — runtime modules, zip FS, dex2jar,
  EC crypto, charsets, locale data, SQLite, zstd, QuickJS; Kagane (18 sources), MangaDex (62), Hiperdex (1), Weeb
  Central (1) convert, verify and create their sources (the classes they reference that the desktop lacks are the known
  `android.webkit` / `android.widget.Button` / `ActivityNotFoundException`, on paths not taken by browsing).

## TESTING_MAC.md "First test pass"

"Locked" = not testable in run 1 because the screen was locked.

| # | Item | Run 1 | Run 2 | Note (run 2) |
|---|------|-------|-------|--------------|
| 1 | Start-up | failed (F1) | **passed** | Window "Komikku" on the library, no error dialog; `logs/komikku.log` exists from the start with the line `I/Start: Komikku 1.14.2 on Mac OS X 27.2.1 (aarch64), Java 21.0.13.1+2-LTS (Eclipse Adoptium), data folder …` (F1 fixed). Dock icon: the Komikku icon when started through LaunchServices (`open`, Finder); a generic "exec" icon when the binary inside the bundle is started from a shell (as the data-folder recipe in TESTING_MAC.md does) — minor, see notes |
| 2 | Window | locked | **passed** | Moved and resized; full screen with the green button and back with the green button (revealed at the top edge); after Cmd+Q and a relaunch the window came back at the same position and size (200, 100, 1100 × 760). Ctrl+Cmd+F does nothing (the app has no menu bar menus, only the app menu) — minor |
| 3 | Extension repo | locked | **passed** | Keiyoushi's `index.min.json` address typed into "Extension stores" → listed as "Keiyoushi" (`…/repo/index.pb`), the Available list fills at once |
| 4 | Extension | locked | **passed** | MangaDex, Weeb Central, Webtoons.com, Magazine Pocket and Tonari no Young Jump installed (a few seconds each, no trust prompt); each shows under Browse → Sources. No search field on the Extensions tab: finding an entry among about 1,400 means scrolling — see notes |
| 5 | JavaScript source repo | locked | | |
| 6 | Browse | locked | **passed** (Tonari no Young Jump, Magazine Pocket) | Latest / Browse rows load with covers. Search, Cmd-click: not yet |
| 7 | Library | locked | **passed** | "Add to library" on a Tonari no Young Jump title (no categories yet, so no picker) → "In library" |
| 8 | Read | locked | **passed** (paged) | Tonari no Young Jump chapter 1 opens in the paged reader, two pages side by side, Space and the arrow keys turn pages (right-to-left order for this source), Esc goes back; details then show "Page: 5" and "Resume". Webtoon mode, zoom: not yet |
| 9 | Download | locked | partly | The chapter downloaded in about 4 s (67 files in a `.cbz` under `storage/downloads/Tonari no Young Jump (JA)/…`); queue view and offline reading: not yet |
| 10 | Backup | locked | | |
| 11 | Settings | locked | partly | "Show NSFW sources" off and the Japanese language switch kept after a relaunch |
| 12 | Tray / notifications | partly passed | | |
| 13 | App lock | locked | | |
| 14 | Quit / relaunch | locked | partly | Cmd+Q with nothing running: the process was gone within 0.5 s; library and settings kept |

## `android.graphics` pages (ANSWER 016 / 017)

| Item | Run 2 | Note |
|------|-------|------|
| Tonari no Young Jump (GigaViewer) | **passed** | Free chapter 1 of a free title: every page seen in the reader is whole (no shuffled tiles); page 28 of the downloaded `.cbz` is whole too |
| Magazine Pocket | **failed** (F3) | Browse works, but every title's details fail with "Could not load: HTTP error 400", so no chapter could be opened |
| A page drawn as text | **failed** (F2) | Webtoons.com fails as a whole: Latest and Browse show "android/text/TextPaint", with "Show author's notes" on or off |

## TESTING_MAC.md "Re-test after M2"

| # | Item | Run 1 | Run 2 | Note (run 2) |
|---|------|-------|-------|--------------|
| 1 | APK extension | locked | **passed** | See item 4 above; the log has no `cant find zipfs support` |
| 2 | Narrow window | locked | | |
| 3 | Folder picker | locked | | |
| 4 | Library update notification | locked | | |

## TESTING_MAC.md "Re-test after M3"

| # | Item | Run 1 | Run 2 | Note (run 2) |
|---|------|-------|-------|--------------|
| 1 | APK extensions (Hiperdex, Kagane, MangaDex) | locked | partly | MangaDex installs and its sources show (Multi and English); Hiperdex / Kagane not tried |
| 2 | Quit during a library update / backup | locked | | |
| 3 | App lock and Cmd+H | locked | | |
| 4 | Folder panel and notification (from M2) | locked | | |

## HANDOVER.md "Done" screens

| Screen | Run 1 | Run 2 | Note (run 2) |
|--------|-------|-------|--------------|
| Library | passed (empty state) | | |
| Manga details | locked | **passed** | Cover, title, author, description, Add to library / Set categories / Tracking, chapter list with download buttons, Resume with the page |
| Reader, paged | locked | **passed** | See item 8 |
| Reader, webtoon | locked | | |
| Updates | passed (empty state) | | |
| History | passed (empty state) | | |
| Browse → Sources | passed (empty state) | **passed** | Groups by language, "Last used", pin and settings buttons; every source shows a globe instead of its extension's icon (minor) |
| Browse → Extensions | passed (empty state) | **passed** | Installed / Available sections, settings and Uninstall buttons |
| Browse → JavaScript sources | passed (empty state) | | |
| Browse → Migrate | passed (empty state) | | |
| Browse → Feed | passed (empty state) | | |
| Global search | locked | | |
| Downloads | locked | | |
| Backup and restore | locked | | |
| Trackers screens (no login) | passed | | |
| Settings pages | partly passed | partly | Browse, Advanced open; the language filter (Browse → Sources → filter) works |
| Settings search | locked | | |
| App lock | locked | | |
| Settings → Advanced | partly passed | | |
| Tray | partly passed | | |

## Failures

### F1 — a fresh start writes no log file (all desktop OSes) — fixed

Seen in run 1. Run 2 (`672068192a`): the log file exists from the start and begins with the start-up line (app version,
OS, architecture, Java, data folder).

### F2 — Webtoons.com (and every source using the text-interceptor library) cannot be used at all — high

- **Steps:** install Webtoons.com (Keiyoushi, 1.6.5) → Browse → Sources → Webtoons.com. Same with "Show author's notes"
  switched on or off in its settings, and after the refresh button.
- **What happened:** the Latest and Browse rows show only "android/text/TextPaint"; nothing of the source can be
  browsed, so no chapter (and no author's note page) can be reached.
- **Log:**
  ```
  E/SourceFeedScreenModel: Failed to load the feed row -1 of source 2522335540328470744
  java.lang.NoClassDefFoundError: android/text/TextPaint
  	at y.b(Unknown Source)
  	at d0.invoke(Unknown Source)
  	at kotlin.SynchronizedLazyImpl.getValue(LazyJVM.kt:86)
  	at y.getClient(Unknown Source)
  	at y.getLatestUpdates(Unknown Source)
  	at eu.kanade.tachiyomi.ui.browse.feed.FeedItemsKt.fetchSourceFeedPage(FeedItems.kt:146)
  Caused by: java.lang.ClassNotFoundException: android.text.TextPaint
  	at app.komikku.desktop.extension.loader.ExtensionClassLoader.loadClass(ExtensionClassLoader.kt:72)
  ```
- **Suspected cause:** the source's `client` (a lazy) adds Keiyoushi's text interceptor when it is built, and loading
  that interceptor class needs `android.text.TextPaint`. So the failure is not limited to the pages drawn as text, as
  HANDOVER.md assumes ("Only those pages fail; the rest of each source works"): the whole source fails as soon as
  its HTTP client is built. Probably the same for the other text-interceptor users listed there (tapastic, xkcd, SMBC,
  comicfury, …), not checked.
- **Owner proposal (Forge, compat layer):** provide loadable `android.text.TextPaint` / `StaticLayout` / `Layout` /
  `Typeface` classes (constructors and members that throw `UnsupportedOperationException` only when text is actually
  measured or drawn) so the interceptor can be created and only the text pages reach the "drawn as text" state; add a
  test that loads the Webtoons APK and builds its client. Correct HANDOVER.md's statement.

### F3 — Magazine Pocket: every title's details fail with HTTP 400 — severity unknown

- **Steps:** install Magazine Pocket (Keiyoushi, 1.6.3, Japanese) → Browse → Sources → Magazine Pocket → any title
  (tried ブルーロック and two titles from Latest), also after the refresh button.
- **What happened:** the browse rows load with covers; the details show "Unknown author" and "Could not load: HTTP error
  400" under Chapters.
- **Log:** `E/UpdateMangaFromRemote: eu.kanade.tachiyomi.network.HttpException: HTTP error 400` (no request line: the
  "Extreme (network inspection)" log level, set during the run, logged no network traffic — see notes).
- **Suspected cause:** not known. Either the source's API refuses the request as the desktop sends it (a header or
  body difference of the compat layer, e.g. the user agent `…Android 10…` combined with something else), or the site
  refuses this network (the Mac is outside Japan). The unscrambling of its pages could not be checked.
- **Owner proposal (Forge):** compare with the same extension version on Android from the same network; if Android
  works, log the failing request (URL, headers) on desktop to find the difference.

## Notes on the run

- **Focus taken by other processes:** while the pass ran, Java processes of other roles' Gradle test runs
  (`jdk-21…/bin/java`, a new short-lived pid each time) became the frontmost app for a moment now and then, and Safari
  came to the front with up to three MyAnimeList "Allow Komikku" authorisation tabs that this pass did not open (they
  appeared before the tracker item was started). Every input of this pass checks that its own Komikku is frontmost
  first and retries otherwise, so no input went to another app. Forge: worth checking whether a test opens the real
  browser (tracker login) during `:desktopApp:test`.
- **Cmd+1…5 could not be tested:** on this Mac, Cmd+4 brings Safari to the front and Cmd+2 another app, before
  Komikku sees the key (a system-wide shortcut of this Mac, outside the app). The tabs were switched with clicks.
- **Extensions tab has no search** (Android has one in the toolbar) and no language filter of its own (it follows
  Browse → Sources → filter, which is not discoverable from the Extensions tab). With NSFW shown, the list is about 1,400
  rows long.
- **NSFW off hides installed NSFW extensions completely** (MangaDex, Weeb Central vanish from Installed and from Sources;
  log `W/DesktopExtensionManager: NSFW extension … not allowed`), as on Android.
- **Error-level log noise:** `E/GetManga: kotlinx.coroutines.flow.internal.ChildCancelledException: Child of the scoped
  flow was cancelled` (also `GetChaptersByMangaId`) for normal navigation — cancellations logged as errors.
- **"Extreme (Network inspection mode)" log level** logged no request in the session it was set (maybe it needs a
  relaunch; to check).

## Fixed during the pass

None (the template icon of C2 was finished before the pass: `c3dc567f16`; F1 was fixed between run 1 and run 2).

## Unit tests

`:desktopApp:test` on this Mac after the last change (shared tree at `2ee84bfca1` plus other roles' uncommitted work):
461 tests, 459 passed, 1 skipped, 1 failed. The failure is `DesktopSingleInstanceTest` "a second start logs under the
single-instance tag" (expected tag `SingleInstance`, got `Companion`), a new test another role had written but not
yet committed in the shared tree; it is not part of this pass. (Run 2 does not run Gradle.)

## System prompts for the maintainer

Run 1: none. Run 2 so far: none.
