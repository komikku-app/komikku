Status: macOS on-device tester — run 2 stopped when the Mac's screen locked again (2026-12-02 ~00:58): first pass,
the `android.graphics` pages, app lock, backup, tray and the tracker login dialog done; failures F2–F5 (see
"Failures"); left: offline reading, narrow window, library range selection / filter panel, a Cloudflare source,
global search, Settings search, the JavaScript source repository, quit during a long library update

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
| 5 | JavaScript source repo | locked | not tested | Ran out of screen time (screen locked) |
| 6 | Browse | locked | **passed** | Tonari no Young Jump, Magazine Pocket, MangaDex: Latest / Browse rows load with covers; a MangaDex search ("Frieren") lists results with covers. Cmd-click on a result opens it (and a stray "Tracking" dialog, see F5) instead of selecting it |
| 7 | Library | locked | **passed** | "Add to library" on a Tonari no Young Jump title (no categories yet, so no picker) → "In library" |
| 8 | Read | locked | **passed** | Paged: Tonari no Young Jump chapter 1, two pages side by side, Space / arrows turn pages, Esc goes back, details show "Page: 5" and "Resume". Long strip (MangaDex "Blank World" Vol.1 Ch.1, 57 pages): switched in the reader settings panel, mouse-wheel scrolling moves through the pages (counter 1 → 9 / 57); for a moment after switching the screen is blank white until the wheel is used. Zoom: not tried |
| 9 | Download | locked | partly | The chapter downloaded in about 4 s (67 files in a `.cbz` under `storage/downloads/Tonari no Young Jump (JA)/…`, pages whole); More → Download queue shows "No downloads" afterwards. Offline reading not testable (turning Wi-Fi off is a system setting) |
| 10 | Backup | locked | **passed** (create) / partly (restore) | Create backup → choice dialog → the native macOS Save panel ("Create backup", name `app.komikku_<date>.tachibk`, folder `backup`) → saved (1.3 kB) and "Backup created: <path>" shown. Restore backup → the native Open panel lists the file; the restore itself was not run (the panel was cancelled) |
| 11 | Settings | locked | **passed** | Theme System → Light applied at once and kept after a relaunch; a smart-update change kept; NSFW switch and language kept. Storage location → the native folder panel; **New Folder** in it shows the folder at once, choosing it sets the setting (`…/storage/newstore`, with `autobackup`, `downloads`, `local` created) |
| 12 | Tray / notifications | partly passed | partly | Menu-bar icon: a monochrome template "K" glyph matching the other menu-bar icons in a light menu bar; switched off / on in Appearance it disappears / comes back. Its menu: "Open Komikku" (brings a hidden window back) and "Exit". Notification banner: **not seen** — but a plain `osascript -e 'display notification …'` from a shell showed no banner either on this Mac, so banners from Script Editor are off here (system setting, not changed). No system prompt appeared |
| 13 | App lock | locked | **passed** | PIN set (two fields); Cmd+H then showing the app → "Unlock Komikku"; a wrong PIN → "Wrong PIN or password"; the right one unlocks. Same after minimising with the yellow button and restoring. A second start on the same data folder while hidden shows the lock screen. Turning the lock off asks for the current PIN; done at the end |
| 14 | Quit / relaunch | locked | **passed** | Cmd+Q: gone within 0.5 s each time; after relaunch library, read progress ("Page: 5"), theme and storage setting kept; the log ends without an exception |

## `android.graphics` pages (ANSWER 016 / 017)

| Item | Run 2 | Note |
|------|-------|------|
| Tonari no Young Jump (GigaViewer) | **passed** | Free chapter 1 of a free title: every page seen in the reader is whole (no shuffled tiles); page 28 of the downloaded `.cbz` is whole too |
| Magazine Pocket | **failed** (F3) | Browse works, but every title's details fail with "Could not load: HTTP error 400", so no chapter could be opened |
| A page drawn as text | **failed** (F2) | Webtoons.com fails as a whole: Latest and Browse show "android/text/TextPaint", with "Show author's notes" on or off |

## Tracker login dialog (no real login)

| Step | Run 2 | Note |
|------|-------|------|
| Settings → Tracking → MyAnimeList → Login | **passed** | The browser opens MyAnimeList's "Allow Komikku" page (not used, no credentials typed); the dialog explains the flow and offers a paste field |
| `komikku://myanimelist-auth?code=test` with the dialog waiting (app hidden first) | **passed** | The window came to the front once; red message under the field: the service sent the login back without its login check, copy the address and paste it; no login happened. Log: `W/DesktopTrackerLogin: … redirect without a state …` |
| `komikku://myanimelist-auth?error=access_denied` | **passed** | Message "MyAnimeList sent no login code back: the login was refused or cancelled. Open the login page to try again." |
| Cancel, then `komikku://myanimelist-auth?code=x` with no login waiting (app hidden) | **passed** | Nothing visible, the app stayed hidden (did not raise); log `W/OAuthRedirectInbox: … ignored …, no login for it is in progress` |

The redirects were sent by starting the packaged binary with the address as argument on the same data folder (the
single-instance hand-over that `open` uses); log `I/SingleInstance: … asked it to open an address`. `open 'komikku://…'`
itself was not used, because LaunchServices could hand it to the maintainer's own Komikku (same bundle id).

## Areas the merge of `master` touched

| Item | Run 2 | Note |
|------|-------|------|
| MDList in Settings → Tracking | **passed** | Listed with Login |
| Library range selection | not tested | Screen locked before it (needs several entries) |
| Library filter panel | not tested | Same |
| A Cloudflare-protected source | not tested | Same |

## TESTING_MAC.md "Re-test after M2"

| # | Item | Run 1 | Run 2 | Note (run 2) |
|---|------|-------|-------|--------------|
| 1 | APK extension | locked | **passed** | See item 4 above; the log has no `cant find zipfs support` |
| 2 | Narrow window | locked | not tested | Screen locked before it |
| 3 | Folder picker | locked | **passed** | See item 11 (native panel, New Folder, chosen) |
| 4 | Library update notification | locked | not testable | The update ran ("Updating library (1 / 1) · +1", a new chapter added); no banner, but none from a plain `osascript` either (see item 12) |

## TESTING_MAC.md "Re-test after M3"

| # | Item | Run 1 | Run 2 | Note (run 2) |
|---|------|-------|-------|--------------|
| 1 | APK extensions (Hiperdex, Kagane, MangaDex) | locked | partly | MangaDex installs and its sources show (Multi and English); Hiperdex / Kagane not tried |
| 2 | Quit during a library update / backup | locked | partly | Cmd+Q right after "Update library" (one entry): gone within 0.5 s, no exception; the update may already have finished — a long update was not available |
| 3 | App lock and Cmd+H | locked | **passed** | See item 13 |
| 4 | Folder panel and notification (from M2) | locked | partly | Folder panel passed; notification not testable here |

## HANDOVER.md "Done" screens

| Screen | Run 1 | Run 2 | Note (run 2) |
|--------|-------|-------|--------------|
| Library | passed (empty state) | **passed** | One entry with unread count and language badges; Update library / Update category; progress line under the search bar |
| Manga details | locked | **passed** | Cover, title, author, description, Add to library / Set categories / Tracking, chapter list with download buttons, Resume with the page |
| Reader, paged | locked | **passed** | See item 8 |
| Reader, webtoon | locked | **passed** | See item 8 |
| Updates | passed (empty state) | | |
| History | passed (empty state) | | |
| Browse → Sources | passed (empty state) | **passed** | Groups by language, "Last used", pin and settings buttons; every source shows a globe instead of its extension's icon (minor) |
| Browse → Extensions | passed (empty state) | **passed** | Installed / Available sections, settings and Uninstall buttons |
| Browse → JavaScript sources | passed (empty state) | | |
| Browse → Migrate | passed (empty state) | | |
| Browse → Feed | passed (empty state) | | |
| Global search | locked | | |
| Downloads | locked | partly | Empty queue screen |
| Backup and restore | locked | partly | See item 10 |
| Trackers screens (no login) | passed | **passed** | MDList is listed (with Login) after the merge of `master`; Komga disabled with its reason |
| Settings pages | partly passed | partly | Browse, Advanced open; the language filter (Browse → Sources → filter) works |
| Settings search | locked | | |
| App lock | locked | **passed** | See item 13 |
| Settings → Advanced | partly passed | | |
| Tray | partly passed | **passed** | See item 12 |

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
- **Diagnosed 2026-12-02** (`f98c2dea3e` makes the Extra / Extreme log levels log the traffic): only
  `POST …/episode/list` fails, HTTP 400 "request parameter is invalid" (response_code 1001); Latest and the details
  work. The request is the extension's own (its form body and headers, nothing from the compat layer). Upstream:
  keiyoushi/extensions-source#21608, the same on Android; the site now requires an `X-Manga-Client-Id` header. **Not a
  desktop defect:** re-test when Keiyoushi updates the extension. Its page unscrambling stays unchecked until then.
- **Added to the on-device list for the next run:** Webtoons.com (browse, open a title, read a chapter, open an
  author's-note page and see "This page is drawn as text…"), and the Extreme log level showing `D/HttpLog` request and
  response lines without a relaunch.

### F4 — a moved downloads folder is not picked up; the downloaded chapter shows as not downloaded — low (unclear)

- **Steps:** download a chapter; Settings → Data and storage → Storage location → a new folder; move the existing
  `downloads/<source>` folder into the new location by hand; relaunch.
- **What happened:** the chapter's row shows the download button again (not "downloaded").
- **Note:** the move was done by hand outside the app, so this may be expected (Android also does not move downloads);
  "Reindex downloads" in Advanced was not tried. Recorded so Forge can decide.

### F5 — Cmd-click on a browse result opens the entry (and an empty "Tracking" dialog) — low

- **Steps:** MangaDex → search "Frieren" → Cmd-click two results.
- **What happened:** the first Cmd-click opened the entry; the second landed on the entry's Tracking button and opened
  an empty "Tracking" dialog (title and Close only, no trackers listed although none is logged in — an empty list
  without a hint). TESTING_MAC.md step 6 expects Cmd-click to select in lists; browse results have no selection.
- **Owner proposal:** decide whether browse grids should support selection; give the empty Tracking dialog a "log in to
  a tracker in Settings → Tracking" line.

## Notes on the run

- **Screen locked again at about 00:58** while the pass waited for the usage reset: the capture is black,
  `CGSSessionScreenIsLocked` true, the app's window list empty to System Events. The app (my own pid) was ended with
  SIGTERM (no keyboard reaches a locked session): gone after 5.5 s; the rest of the pass needs the screen unlocked.
- **A shell-started binary shows a generic Dock icon**, the `open`-started app the Komikku icon (item 1).
- **Log tags of the single-instance pair differ:** the second start logs `I/SingleInstance: …`, the running one
  `I/Server: Single instance: …` (tag from the inner class name) — minor, same family as the test failure noted under
  "Unit tests".
- **Safari MyAnimeList tabs:** several "Allow Komikku" tabs were open in the maintainer's Safari before this pass reached
  the tracker item (one more came from this pass's Login). They were left alone (not closed: the maintainer's browser).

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

Run 1: none. Run 2: none (no permission prompt appeared; nothing was allowed).

## Run 3 (2026-12-02): text drawing step 1

Build: `Komikku.app` from `:desktopApp:createDistributable` on `6e8962ee64` (a clean checkout), copied and started
from a shell with a fresh data folder (`JAVA_TOOL_OPTIONS=-Dkomikku.dataDir=<scratch>/pass3/data …/Contents/MacOS/Komikku`),
never through `open`. Same Mac as run 2 (macOS 27.2.1, Apple silicon, 1920 × 1080 at 1x), screen unlocked, the app's
dark default theme. Checks from ATLAS_INSTRUCTIONS.md ANSWER 023 ("done means seen"). Screenshots stay in the
scratchpad (`pass3/shots/`), not committed. System prompts: none.

| Check | Result | Notes |
|-------|--------|-------|
| `--self-test` (fresh data folder `pass3/data-selftest`) | **passed** | `OK   text drawing (Skia paragraph): Latin and CJK laid out in 9 lines, Latin broken at its space; fonts for Latin, Han, Kana, Hangul, Cyrillic, Arabic, Hebrew, Thai, Devanagari`; every other line OK; `SELF-TEST PASSED`, exit 0 |
| Keiyoushi repository, install Webtoons.com (1.6.5) and xkcd (1.6.2) | **passed** | `index.min.json` address typed into Extension stores → "Keiyoushi"; both installed in a few seconds, no prompt; both listed under Browse → Sources (English) |
| Webtoons.com: "Show author's notes" on | **passed** | Switch in the source settings; read back as on when reopened from the browse screen |
| Webtoons.com: Browse (F2) | **passed — F2 fixed** | Latest and Browse rows load with covers; no "android/text/TextPaint"; search ("Cat Bird Dog") works |
| Webtoons.com: author's-note page drawn as text | **passed** | Cat Bird Dog Ep. 126, page 18 / 18: white page, bold heading "Author's Notes from Eggbug Studio" and the one-line note (`webtoons-author-note.png`). Primoral Descent Ep. 14, last page: a 9-line note wrapped to the page width, nothing cut off, with a two-line heading; the Canadian syllabics of a kaomoji (ᕙ ᕗ), a colour emoji (❤️), a Greek ε and a long URL broken after `https://` all drawn, no boxes (`webtoons-author-note-long.png`). Daybreak Ep. 338 has no note on the site, and the reader shows none (correct) |
| xkcd: alt-text page drawn as text | **passed** | 3331 "Home Advice", page 2 / 2: heading "Home Advice" and the alt text wrapped onto two lines within the width (`xkcd-alt-text.png`) |
| CJK / right-to-left note (optional) | not tested | No CJK or RTL note found in the time; the self-test covers the CJK layout, and the Arabic / Hebrew fonts are found |
| Tapas / SMBC (optional) | not tested | Skipped for time |
| Settings → Advanced → Log level description | **passed** | Subtitle: "Minimal (Critical errors only). Extra and Extreme write the address and headers of every request the app sends to the log file (passwords, keys and cookies are hidden): check the file before you attach it to a bug report." The level dialog itself lists the three levels without descriptions. Not changed |
| Cmd+Q and the log | **passed** | Gone within 2 s. `logs/komikku.log` (47 lines): no `NoFontForScript`, `UnsupportedOnDesktop`, `TextPaint` or any other exception except the known `ChildCancelledException` lines logged as `E/` on navigation (run 2 notes) |

### F6 — an installed multi-language extension shows "all • KEI", the same entry under Available "English • Keiyoushi" — low

- **Steps:** Browse → Extensions; compare the Installed rows of Webtoons.com / xkcd with their Available rows before
  installing.
- **Expected:** the same language and repository label in both sections.
- **Seen:** Available: "1.6.5 • English • Keiyoushi"; Installed: "1.6.5 • all • KEI" (the language code `all` raw and the
  repository's short name).
- **Severity:** low (cosmetic). Owner proposal: show the installed row's language and repository the way the Available
  row does (Android shows the language name, "Multi" for `all`).

### Notes on run 3

- The reader's default here is paged, right to left: Left arrow is the next page, Right the previous one, and End jumps
  to the last spread (it stopped at 17 / 18 with two pages side by side in Cat Bird Dog). As on Android; noted because
  run 2 describes the arrows without the direction.
- In one screenshot taken 1 s after clicking the "Show author's notes" switch, the switch still drew as off; reopened
  later it showed on and the notes came. Not reproduced; a redraw lag at most.
- Run 3 typed nothing but the store address and a search; no login, no system setting changed. The other Komikku
  running on the Mac was not touched.
