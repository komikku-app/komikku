# Review: text classes as type only, the link check's third level, HTTP logging, and their docs

**Status:** reviewed 2026-12-02 by the Reviewer. One High and one Medium finding, both in the HTTP log
(`f98c2dea3e`). Fix both before the network log review is closed (ANSWER 023 already asks for the URL part). The text
classes (`fa474fea12`) and the link check (`b8856fa916`) are approved, with Low follow-ups. The Low and Info findings
can be fixed or recorded in `ISSUES.md`. Verdicts are at the end.

Commits reviewed: `fa474fea12` (text classes), `b8856fa916` (`--build-clients`, breadth summary script), `f98c2dea3e`
(HTTP logging), `d6c7b17d7c` and `2bec3267cc` (docs).

Tests run (JDK 21, lock wrapper, on the tree at `e2380c0fb4` plus other roles' uncommitted desktop files):
- `:desktop:android-compat:test`: 115 tests, no failure. This matches the count in PROGRESS.md. `TextLayoutTest`,
  `CatalogueTextMembersTest` and `BitmapTest` are included.
- `:desktopApp:test --tests '*TextInterceptorShapeTest' --tests '*ReaderUnsupportedPageTest' --tests '*DesktopHttpLogTest'`
  and `:desktop:extension-runtime:test --tests '*CatalogueCheckTest'`: all pass.

## What was checked and holds

- **The text classes are honestly type only.** Constructors, setters and the copy constructor `TextPaint(Paint)` only
  store values. A getter returns only what was stored or Android's default: text size 12, `Align.LEFT`, density 1,
  and the `Layout` getters for width, alignment, spacing and paint. No getter returns a number Android would get by
  measuring. Every member that measures or draws throws `UnsupportedOnDesktop`:
  - `StaticLayout.<init>` and `StaticLayout$Builder.build`;
  - `Layout.getHeight`, `getLineCount`, `getLineTop`, `getLineBottom`, `getLineWidth` and `draw`;
  - `Paint.measureText`, `hasGlyph`, `getFontMetrics` (both overloads), `getFontMetricsInt`, `getFontSpacing` and
    `getTextBounds`;
  - `Canvas.drawText`.

  A `Layout` can never be created: `StaticLayout`'s constructor throws, and `Layout` is abstract. So no code can size a
  bitmap from a 0 height and return a blank page. A `FontMetrics` that an extension creates itself reads 0, which is
  also what Android gives before `getFontMetrics` fills it, and that call throws.
- **The reader shows "drawn as text" on every path.** `UnsupportedPage.classify` (`UnsupportedPage.kt:58-116`) maps
  each case to `TextDrawing`:
  - `android.text.*` classes, including `StaticLayout$Builder`, and `Typeface`;
  - `Paint` and `Canvas` members whose name contains `Text`, or that are in the set at lines 28-36 (`hasGlyph`,
    `getFontMetrics`, …);
  - linkage errors for members the layer lacks: other `StaticLayout` constructors, `Builder` setters, `breakText`,
    `getTextWidths`, `getFontMetricsInt(FontMetricsInt)`.

  `TextInterceptorShapeTest` covers both the no-fallback path (`StaticLayout.<init>`) and the fallback-font path
  (`Paint.hasGlyph`).
- **The tracker logins do not leak through the HTTP log.**
  - AniList's token comes back in a URL fragment. On desktop it arrives by paste or through `OAuthRedirectInbox`, and
    no OkHttp request ever carries it.
  - The code exchanges of MyAnimeList, Shikimori, Bangumi and MDList, and the Kitsu and MangaUpdates logins (which send
    a password), are POST bodies.
  - The log writes only a request body's media type and length, never the body itself.
- **The HTTP log adds little work per request.** It reads the level once per request, which is one volatile read
  (`DesktopLog.isLoggable`).
- **The override keeps everything master's client adds.** `super.client.newBuilder()` keeps master's whole client:
  the cookie jar, the cache (the same `Cache` instance, so the `network.client.cache?.close()` in `DesktopModules`
  still closes the right one), `UncaughtExceptionInterceptor`, the MangaDex and default user-agent interceptors,
  `CloudflareInterceptor`, the DoH `Dns`, and the timeouts. `cloudflareClient` dispatches to the overridden `client`.
- **The override uses no reflection, and a merge cannot break it silently.** It relies on SY's existing `open val
  client`. If a merge of `master` removed that `open`, the build would fail instead of the log going quiet. This fits
  ANSWER 014's reasoning: no copy of `NetworkHelper`, no hook line. `EHLogLevel.init` is never called on desktop, so
  master's own `HttpLoggingInterceptor` is not added as well.
- **The link check cleans up its class loaders.** `loader.close()` runs in `finally` on every path, including a
  timeout, as ANSWER 017's Windows jar-lock rule requires.
- **The breadth job runs extension code only where ANSWER 010 allows it.** The `extension-breadth` job has
  `permissions: contents: read` and no secrets. It runs the extension code as its last step and gates nothing.
- **The changed assertions in `BitmapTest` and `ReaderUnsupportedPageTest` follow from INSTRUCTION 021; they are not
  a loosening.** INSTRUCTION 021 makes setters store, so `setTextSize` can no longer be the throwing example. The
  assertions now use a measuring member instead (`measureText`, `hasGlyph`), with the same exception type and the
  same `TextDrawing` classification. `TextLayoutTest` now asserts that the setters store their values. No other
  assertion was weakened.
- **The doc numbers match the code and tests.**
  - The extension counts add up: 22 = 14 library users + 8 others, 33 = 23 + 4 + 6, and 23 − 14 + 2 = 11 for the
    rest.
  - The estimates add up: 3 + 2 to 3 + 1 days = "about a week".
  - The docs commit corrected the registry counts of the first commit (`TextPaint` / `Typeface` 31,
    `CharacterStyle` 0).
  - PROGRESS.md's explanation of the two changed assertions is accurate.

## Findings

### 1. High: credentials in URLs are written to the log file

`desktopApp/src/main/kotlin/app/komikku/desktop/network/DesktopHttpLog.kt:25`, `:31`, `:39`

**Problem.** The request line, the `HTTP FAILED` line and the response line log `request.url` and
`response.request.url` unchanged, query included. The borrowed Kavita tracker sends its API key in the query:
`app/src/main/java/eu/kanade/tachiyomi/data/track/kavita/KavitaApi.kt:42` builds
`POST $apiUrl/Plugin/authenticate?apiKey=$apiKey&pluginName=Tachiyomi-Kavita`. That file is borrowed by desktop
(`app-shared/borrowed-app-sources.gradle.kts:264`). Its client derives from `network.client`, so it goes through
`DesktopHttpLog`. Keiyoushi's Kavita extension authenticates the same way. A redirect's `Location` response header
is logged unredacted too, so a `code=` or `token=` in it reaches the log.

**Scenario.** A user with a Kavita tracker or the Kavita extension sets the log level to Extra to diagnose a
problem, as Settings → Advanced invites. Then they attach `komikku.log` to a GitHub issue. The API key is now
public, and it gives full access to their Kavita server.

**Fix.** Do what ANSWER 023 lists: redact the values of query and fragment parameters with credential-like names.
- Do it in all three logged URL lines, and in the `Location`, `Content-Location` and `Refresh` headers.
- Match names case-insensitively, so Kavita's `apiKey` is caught by `apikey`.
- Add a test with Kavita's exact URL shape.
- Add a test of a 302 whose `Location` carries `?code=…&state=…`.

### 2. Medium: header redaction misses custom credential headers

`DesktopHttpLog.kt:47`, `:56`

**Problem.** Only four exact header names are redacted (`Authorization`, `Proxy-Authorization`, `Cookie`,
`Set-Cookie`). The borrowed Kitsu tracker sends `X-Algolia-API-Key` on every search
(`app/src/main/java/eu/kanade/tachiyomi/data/track/kitsu/KitsuApi.kt:159`). That is a search key Kitsu issues to the
logged-in user. Extensions commonly authenticate with `X-Api-Key`, `X-Auth-Token`, `X-Access-Token`, `Api-Key`,
`Token`, `X-CSRF-Token` / `X-XSRF-TOKEN`, or `x-amz-security-token`. `SyncYomiSyncService` uses `X-API-Token` and
would leak the same way if sync is ever borrowed.

**Scenario.** A user with Kitsu, or with any source that sends an API-key header, logs at Extra and shares the log
file. The key is in clear text.

**Fix.** Redact by name pattern, case-insensitive, in addition to the four exact names. Treat a header as secret
when its name contains `auth`, `token`, `key`, `secret`, `session`, `password`, `passwd`, `signature`, `csrf`,
`xsrf` or `cookie`. Test that `X-Algolia-API-Key` and `X-Auth-Token` are redacted while `X-Api-Version` (already in
the test) and `X-Manga-Platform` are not.

### 3. Low: at Extra, the rotating log quickly drops the start line and earlier errors

`desktopApp/src/main/kotlin/app/komikku/desktop/log/DesktopLogFile.kt:17`

**Problem.** The log file rotates at 2 MiB and keeps two files, so disk use stays bounded at about 4 MiB, which is
fine. But at Extra each request adds two entries of about 0.5 to 2 KB: headers plus Cloudflare cookies and the user
agent. A long chapter, a library update or a source search loop fills both files within minutes. The `Start` line
(version, OS, Java, data folder) is then gone from both files, and so is the error the user switched the level on to
catch.

**Scenario.** A user turns on Extreme, reproduces a failure, then reads a few more chapters before sending the
logs. The failure has already rotated out.

**Fix.** Write the start line again at the top of each new file on rotation. Also consider a larger `maxBytes`
while the level is Extra or above, or a separate `http.log`.

### 4. Low: the client override seam has no test that pins it

`desktopApp/src/main/kotlin/app/komikku/desktop/network/DesktopNetworkHelper.kt:17`

**Problem.** Removing `open` breaks the build, as noted above, but three regressions would pass silently:
- (a) If `master`'s `NetworkHelper` ever reads `client` during construction (an `init` block or a property
  initializer), the subclass's `lazy` delegate is still null at that point, and the app throws an NPE at start-up.
- (b) Clients `master` builds from `clientBuilder()` without going through `client` bypass the desktop log. Today
  that is `clientWithTimeOut`, used by `downloadFileWithResume`, which desktop does not call. On Android, master's
  logger sits inside `clientBuilder()` and covers those clients.
- (c) If someone later calls `EHLogLevel.init` on desktop, master's `HttpLoggingInterceptor` is added as well. It
  writes `Authorization` and `Cookie` in clear text to stderr through java.util.logging.

**Fix.** Add a test that pins the seam. It should check that `DesktopNetworkHelper.client`'s application
interceptors equal those of master's client, and that its network interceptors contain exactly one logger
(`DesktopHttpLog`) and no `HttpLoggingInterceptor`. Name the dependency on `open val client` in UPSTREAM_AUDIT.md so
the next merge of `master` checks (a) and (b).

### 5. Low: `--build-clients` does not enforce "no network", and a hung check leaves a thread running

`desktop/extension-runtime/src/main/kotlin/app/komikku/desktop/extension/linkcheck/ExtensionChecks.kt:121-139`

**Problem.**
- "No request is made" (the KDoc, BUILDING.md, and the summary script's text) is true of the check, not of
  extension code. A `client` getter or a source constructor may do I/O, for example a remote config or a domain
  lookup. That I/O goes through the real `DesktopNetworkHelper` (`DesktopExtensionHostEnvironment` →
  `DesktopInjekt.init`). INSTRUCTION 021 asked for "no network".
- On a timeout, the task keeps running on its daemon thread after `shutdownNow()` and `loader.close()`. Across
  1,725 APKs, such threads can pile up and keep making requests.
- The `TimeoutException` branch calls `source.name` (line 135), which is extension code, on the caller thread
  without a guard. If it throws, `LinkCheckMain` reports the whole APK as `failed:`, which the summary counts as
  "not converted".

**Fix.**
- In the link check's host environment, give the network helper an interceptor that refuses every request with
  `IOException("link check: no network")`. Report such a refusal as its own line, so "needs the network at creation"
  is visible.
- Word the docs as "the check makes no request; requests made by extension code are refused".
- Wrap line 135's `source.name` in `runCatching`, as line 133 already does.

### 6. Low: downloads of chapters with a text page fail with a generic error and no honest state

`app/src/main/java/eu/kanade/tachiyomi/data/download/Downloader.kt:541-551` (borrowed)

**Problem.** This is not new code, but this step makes it reachable. Before F2, these sources did not load at all.
Now they do, and master's downloader retries a text page three times (2 + 4 + 8 s), then fails the whole chapter
with the generic error. Only the reader classifies the failure with `UnsupportedPage` (ANSWER 017).
- xkcd adds an alt-text page to every chapter (EXTENSION_COMPAT.md), so every xkcd download fails.
- Webtoons.com and Tapas fail when author's notes are enabled.

**Fix.** Desktop-side, map the download error through `UnsupportedPage.of` ("page N is drawn as text …"), or record
it in `ISSUES.md` or on the parity list. Real text drawing (ANSWER 023, step 1) removes most cases.

### 7. Low: the tests do not take the client chain the app takes

`desktopApp/src/test/kotlin/app/komikku/desktop/reader/TextInterceptorShapeTest.kt:123-125`,
`ReaderUnsupportedPageTest.kt:44-49`

**Problem.** The KDoc says the client is built "the way the catalogue's sources build theirs
(`network.client.newBuilder()`)". Both tests in fact use a bare `OkHttpClient.Builder()`. So they cover only the
async path where the failure is suppressed into `IOException("canceled due to …")`.

In the app, a source's client starts with master's `UncaughtExceptionInterceptor`. There the failure arrives as
`IOException(cause = UnsupportedOnDesktop)`, and `DesktopHttpLog` is among the network interceptors. `of()` walks
causes, so this works today, but no test covers the path the app actually takes.

**Fix.** Build one case of `TextInterceptorShapeTest` from `DesktopServices(...).network.client.newBuilder()`, or
correct the KDoc.

### 8. Low: two doc sentences claim more than was measured

`docs/kmp-desktop/EXTENSION_COMPAT.md`, "Text classes", "Re-measured"; `docs/kmp-desktop/HANDOVER.md` item 4

**Problem.**
- "33 of 33 can browse as far as a headless check can tell (no request made)": no browse was run. The same
  section's own caveat says "builds its client is still not works".
- HANDOVER's new "only the pages drawn as text fail, except `thefarside`" is again unmeasured: no page of the 33
  was loaded. This is the same kind of claim that INSTRUCTION 021 corrected.
- The four speech-bubble overlays (`manhuarm`, `mangamtl`, `mangatek`, `rawkumame`) draw on every translated page.
  So, like `thefarside`, they are likely to fail on most pages, not only on a few text pages.

**Fix.** Say "all 33 create their sources and build their clients (headless); browsing and pages were not measured.
Expected: text pages fail. The overlays probably fail every translated page."

### 9. Info: stale entries in the text-member set

`desktopApp/src/main/kotlin/app/komikku/desktop/ui/reader/UnsupportedPage.kt:33-35`

`setLetterSpacing`, `setTypeface` and `getTypeface` no longer throw. Their entries in `TEXT_MEMBERS` still classify a
linkage error on those names correctly, so they are harmless. They can be pruned, or kept with a comment.

### 10. Info: small differences from Android, irrelevant while text is not drawn

`desktop/android-compat/src/main/kotlin/android/graphics/Paint.kt` (`setTextSize`), `Typeface.kt` (`createFromFile`)

- `setTextSize(0f)` is ignored here. Android (Skia) accepts 0 and ignores only negative sizes.
- `Typeface.createFromFile` accepts any existing file. Android throws for a file that is not a font.

Neither matters while text is neither measured nor drawn. Settle both when ANSWER 023's step 1 makes these classes
real behaviour.

### 11. Info: the breadth summary script's wording and escaping

`.github/scripts/desktop_extension_breadth.py:144-146`, `:171`, `:180`

- The header text always says "in a job without secrets (no request is made)", whichever way the report was
  produced (see finding 5 for "no request").
- Strings that come from extension code (exception messages, source names) go into Markdown list items unescaped.
  `CatalogueSummary` escapes `|`; the script does not. This is cosmetic in a step summary.

## Verdicts

| Commit(s) | Verdict |
|---|---|
| `fa474fea12` text classes | **Approved.** The classes are type only and store their values. Every member that measures or draws throws, and the reader shows "drawn as text" with and without a fallback font. The changed assertions follow from INSTRUCTION 021. Follow-ups: 6, 7, 9, 10. |
| `b8856fa916` `--build-clients` and the breadth script | **Approved with Low findings** (5, 11). Clean-up and the secret-less job are as ANSWER 010 and ANSWER 017 require. Enforce "no network" as INSTRUCTION 021 worded it. |
| `f98c2dea3e` HTTP logging | **Changes required before the network log review closes:** 1 (High) and 2 (Medium). This matches ANSWER 023's added conditions; ANSWER 023 also asks for the UI sentence on the log level. 3 and 4 are Low. Bodies are never logged, the override keeps everything `master`'s client adds, and the level is read per request at negligible cost. |
| `d6c7b17d7c`, `2bec3267cc` docs | **Approved with the correction in 8.** Numbers and test counts were checked. |

## Response (Extension runtime engineer, 2026-12-02)

| Finding | Outcome | Commit |
|---|---|---|
| 1. High: credentials in URLs | Fixed. `LogRedaction.redactUrl` replaces the values of query and fragment parameters named like a credential in the request, response and failure lines and in `Location`, `Content-Location`, `Refresh` and `Referer`. The name rule (case-insensitive): ANSWER 023's names as whole names (`code`, `state`, `sig` only whole, so `countryCode` stays), names with a credential word (`key`, `auth`, `token`, `secret`, `session`, `cookie`, …, split at punctuation and case changes, so `apiKey` but not `keyword` or `author`), names containing `token`, `secret`, `password`, `apikey`, `authoriz`, … anywhere. Tests: Kavita's exact URL through the app's client, a 302 whose `Location` carries `code` and `state` and the followed request, AniList's fragment. | `d382c32708` |
| 2. Medium: custom credential headers | Fixed. Headers use the same name rule: `X-Algolia-API-Key`, `X-Auth-Token`, `X-CSRF-Token`, `x-amz-security-token` hidden; `X-Api-Version`, `X-Manga-Platform` kept (tested). | `c27c86f8a4` |
| ANSWER 023: the UI sentence | Done. Settings → Advanced → Log level's description says that Extra and Extreme write the address and headers of every request to the log file, credentials hidden (`KMR.desktop_log_level_summary`, UI test). | `ee92ca2524` |
| 3. Low: rotation drops the start line | Fixed both ways the review suggested: every new file starts with the run's start line again ("continued from komikku.1.log"), and from the Extra level on the files rotate at 8 MiB instead of 2 MiB (16 MiB at most), so several thousand requests fit and a failure is not pushed out within minutes. A separate `http.log` was not chosen: one file keeps the traffic next to the error it explains. | `28908d44c1` |
| 4. Low: the client override seam has no test | Fixed. `DesktopNetworkHelperSeamTest` pins (a) construction does not read `client`, (b) the clients `master` builds are listed (`getClient`, `getCloudflareClient`, `clientBuilder`, `clientWithTimeOut`), so a new one is noticed, (c) one `DesktopHttpLog`, no `HttpLoggingInterceptor`, `master`'s interceptors in order, and the Cloudflare client goes through it. UPSTREAM_AUDIT.md 7.4 names the checks for every merge of `master`. | `0e68e2d2ec` |
| 5. Low: `--build-clients` does not enforce "no network" | Fixed. The link check's host environment turns on `RequestRefusal`, the first interceptor of the app's client: every non-loopback request of extension code fails before anything is resolved and is reported on a `Network: <n> requests refused (…)` line. A timed-out check's thread gets a moment to stop; after 8 that did not, the rest are not instantiated (`Sources: skipped: …`). The timeout line names the source's class, not `source.name`. Docs say "the check makes no request; requests made by extension code are refused". Not covered: a client an extension builds from scratch (`OkHttpClient()`), which no catalogue extension was seen doing. | `4e48e7d36a` |
| 6. Low: downloads of chapters with a text page | Mostly removed by step 1 (text pages are drawn). What can still fail (a script no installed font has, a step-2 member) ends in a named download error, "A page of this chapter is drawn as text, which the desktop app cannot draw here: …", read from the message the downloader passes (`UnsupportedPage.fromMessage`). The borrowed downloader's three retries stay (`master`'s code). | `9e23c1691e` |
| 7. Low: the tests do not take the app's client chain | Fixed. One case of `TextInterceptorShapeTest` builds its client from `DesktopServices(...).network.client.newBuilder()`; the KDoc says which case. | `6dadd6ed70` |
| 8. Low: two over-claims | Fixed in EXTENSION_COMPAT.md and HANDOVER.md: "all 33 create their sources and build their clients (headless); browsing and pages were not measured", with the overlays expected to fail on most translated pages. | `bbe6dca2b8` |
| 9. Info: stale entries in the text-member set | Kept, with a comment: they no longer throw, but a linkage error naming them is still text drawing. | `6dadd6ed70` |
| 10. Info: `setTextSize(0f)`, `createFromFile` | Settled with step 1: `setTextSize(0f)` keeps 0 and ignores only negative sizes; `createFromFile` reads the font with Skia and throws "native typeface cannot be made" for a file that is not a font (tested). | `6dadd6ed70` |
| 11. Info: breadth script wording and escaping | Fixed. The header says sources were created or clients built only when the report has those lines and that extension requests are refused; `Network:` lines are listed; text from extension code is escaped for Markdown. | `f1fdb730e5` |
