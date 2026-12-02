# Review: text drawing step 1, and the network log review fixes

**Status:** reviewed 2026-12-02 by the Reviewer. Text drawing step 1 is **approved with changes**: one High finding
(a test that needs a CJK font, which the blocking Linux test job most likely lacks) and two Medium findings (the
extension's own fallback font is never used; credentials in a URL's userinfo reach the log file). Fix those three
before the step is reported done. The network log fixes close findings 1 to 11 of `REVIEW_STEP_TEXT_CLASSES.md`,
except for the userinfo gap (finding 3 here). The Low and Info findings can be fixed or recorded in `ISSUES.md`.
The ANSWER 023 table and the verdicts are at the end.

Commits reviewed:
- Text drawing step 1: `6dadd6ed70` (paragraph layout), `17efe2ac10` (`--self-test`), `9e23c1691e` (download
  error); docs `dc2a943909`, `f066b7ede0`.
- Network log review fixes (the Response table of `REVIEW_STEP_TEXT_CLASSES.md`): `d382c32708`, `c27c86f8a4`,
  `ee92ca2524`, `28908d44c1`, `4e48e7d36a`, `0e68e2d2ec`, `f1fdb730e5`, `bbe6dca2b8`.

Tests run (JDK 21, lock wrapper, on `f066b7ede0` plus other roles' uncommitted build files):
- `:desktop:android-compat:test --tests '*TextDrawing*' --tests '*TextLayout*' --tests '*CompatRegistry*'`:
  15 tests, no failure (`TextDrawingTest` 9, `TextLayoutTest` 4, `CompatRegistryTest` 2).
- `:desktopApp:test` for `TextInterceptorShapeTest` (3), `DesktopSelfTestTest` (8), `ReaderUnsupportedPageTest` (7),
  `LogRedactionTest` (5), `DesktopHttpLogTest` (5), `DesktopNotificationsTest` (9): 37 tests, no failure.

  These ran on a Mac, which has every script's fonts (see finding 1).

Probes run by the Reviewer (a scratch Java program against the compiled classes, nothing committed; macOS, Apple
silicon): `StaticLayout` with emoji (with and without U+FE0F, ZWJ sequences, skin tones, flags, keycaps, a tag
sequence), decomposed accents, Arabic and Persian with ZWNJ, a soft hyphen, NBSP, an ideographic space, U+FFFD: all lay
out. An ideographic variation selector (U+E0100 after a Han character) and a private-use character (U+E000) throw
`NoFontForScript`. A font file truncated after `createFromFile` did not crash a later layout on macOS.
`LogRedaction` against the inputs in finding 3 and the redaction section below.

## What was checked and holds

- **No font is bundled or committed.** `git ls-files` has no `.ttf`, `.otf`, `.ttc`, `.woff` or `.woff2`. `TestFont`
  (`desktop/android-compat/src/test/.../text/TestFont.kt`) builds a TrueType font in code (box glyphs, 0.5 em
  advance, ascent 0.8 em, descent 0.2 em; ASCII, U+4E00 to U+4E0F, Hebrew) and writes it into the test's temporary
  folder. It is test code only. That is stricter than ANSWER 023's "a fixed font shipped in test resources only", and
  it is legitimate.
- **System fonts through a fallback chain.** `DesktopFonts.families` maps `sans-serif` to the platform's sans list
  (Helvetica Neue, Helvetica, Arial on macOS; Segoe UI, Arial, Tahoma on Windows; Noto Sans, DejaVu Sans, Liberation
  Sans, Cantarell on Linux). Skia's paragraph tries every family in the list, then the collection's default font
  manager with fallback on (`setEnableFallback(true)`), character by character.
- **Missing glyphs never draw as boxes**, by two checks. Skia's own `unresolvedCodepoints` covers characters for
  which no font was found. `firstMissing` covers fonts that draw a box for everything: macOS's `LastResort` is
  excluded by name. On Linux and Windows the check is `getUTF32Glyph(codePoint) != 0`, i.e. glyph 0, `.notdef`, on
  the font the system's fallback returns (`DesktopFonts.kt:152-158`). Fontconfig returns only fonts whose charset has
  the character. DirectWrite's fallback can return a font without it, and the glyph-0 test catches that. Blank,
  control and format characters (ZWJ, ZWNJ, direction marks) are skipped. See finding 6 for variation selectors.
- **Width respected, nothing cut off.** The paragraph is laid out at the extension's width. There is no `maxLines`
  and no ellipsis. A word wider than the line is broken by grapheme (tested with every character's box kept).
  `getHeight` is `ceil(paragraph.height + top pad + bottom pad)`, the same height the drawing uses, so a bitmap sized
  from it holds the whole text. Line height is Android's `(descent - ascent) * spacingMult + spacingAdd` of the
  primary font. It is applied through Skia's height override, so a CJK or emoji fallback run gets the same line
  height. The emoji probe gave a line 2 px taller, still included in `getHeight`.
- **Right-to-left and CJK order.** Direction is the first strong character's, as Android's `FIRSTSTRONG_LTR`.
  `ALIGN_NORMAL` maps to the paragraph's start, so RTL text is right-aligned, as on Android. The tests check a Hebrew
  paragraph (first letter at the right edge), Hebrew inside an LTR line, and CJK breaking between ideographs.
- **Android semantics the library depends on.** The 7-argument constructor is the one `TextInterceptor` calls.
  `includePad` adds `ascent - top` above and `bottom - descent` below, as Android's top and bottom padding.
  `draw(Canvas)` paints at the canvas origin through its matrix and clip, so the library's
  `save(); translate(x, y); draw(); restore()` works: the draw test translates by (10, 5) and finds the ink there.
  Letter spacing converts ems to pixels. Underline and strike-through flags become Skia decorations. Fake bold
  becomes bold. `setTextSize(0)` is kept and negative sizes are ignored, as on Android.
- **Threads.** Building and laying out a paragraph holds one global lock (`DesktopFonts.withCollection`); painting
  does not take it. **No deadlock:**
  - code under the font lock never takes another Kotlin lock (`manager`'s `lazy` lock is taken for one read and
    never waits on the font lock);
  - painting takes the bitmap's lock (`target.change`) but never the font lock;
  - Skia's own font-manager mutexes are leaves.
  A font registration replaces the collection under the lock, and a built paragraph keeps its own native reference
  to the old collection, so the collection is never changed while it is in use. The test runs 8 threads drawing 200
  pages, each byte-equal to the page drawn alone.
- **Native memory.** `TextStyle`, `ParagraphStyle`, `ParagraphBuilder`, the foreground `SkPaint` and the metrics
  `Font` are closed per call. A paragraph whose glyphs are missing is closed before the throw. The paragraph a layout
  keeps is freed by Skia's cleaner with the layout, the same contract as `Bitmap` in the graphics group (ANSWER 016).
  `probeLayout` closes its paragraph.
- **Registry.** `StaticLayout`, `Layout`, `TextPaint` and `Typeface` moved from *type only* to *real behaviour*,
  with what is real and what still throws. `Paint` and `Canvas` rows were updated. This is ANSWER 023's "the text
  classes it needs move to real behaviour".
- **Step-2 members still throw.** `Builder.build`, `getLineCount`, `getLineTop`, `getLineBottom`, `getLineWidth`,
  `measureText`, `getFontMetrics(Int)`, `getFontSpacing`, `getTextBounds` and `Canvas.drawText` throw
  `UnsupportedOnDesktop`, so overlays and captions reach the honest state. Nothing returns an unmeasured number.
- **The changed assertions are legitimate.**
  - `TextLayoutTest` and `ReaderUnsupportedPageTest` no longer expect the `StaticLayout` constructor and `hasGlyph`
    to throw. ANSWER 023 makes them real, and the throwing example moved to `getFontSpacing`, a step-2 member that
    still throws: same exception, same classification.
  - The old `TextInterceptorShapeTest` expectation ("drawn as text") is replaced by stronger checks: a PNG 1,000
    pixels wide, with ink, taller for longer text, and the missing-script state for U+0378.
  - `createFromFile` of a file that is not a font now throws. Finding 10 of the previous review asked for that.
  - `AdvancedSettingsUiTest` selects the Extreme entry by its full label. The new description also contains
    "Extreme", so this is a more precise selector, not a weaker check.

  None of these loosens a test.
- **Files owned by `master`.** Across all 13 commits, only `i18n-kmk/src/commonMain/moko-resources/base/strings.xml`.
  It gains three Komikku strings (`desktop_page_missing_script`, `desktop_download_page_drawn_as_text`,
  `desktop_log_level_summary`). No other locale was touched.
- **Download errors (finding 6).** `UnsupportedPage.fromMessage` parses the compat layer's two message shapes. The
  `NoFontForScript` regex accepts 4- and 5-digit code points and any script name. A downloader message that wraps
  the exception still matches, because the regex uses `find`.
- **The `--self-test` check behaves well on a runner with no CJK font.** The Latin and CJK paragraph is laid out
  without the glyph check (`probeLayout`), so shaping and line breaking are exercised whatever fonts exist. Latin
  must draw. CJK is drawn only when a font has it. The detail lists the scripts drawn and not drawn, and the
  workflow prints the report (`build_desktop.yml:453`). This is right: ANSWER 023 asks the runners to *report*
  which scripts they can draw, and the check is there to catch missing ICU data. Failing on a runner without CJK
  fonts would turn a runtime check into a font inventory. See finding 7 for how much the check proves.

## Network log fixes: findings 1 to 11 of REVIEW_STEP_TEXT_CLASSES.md

| Finding | Closed? | Evidence |
|---|---|---|
| 1. High, credentials in URLs | **Mostly: userinfo still leaks (finding 3 below)** | `LogRedaction.redactUrl` on the request, response and failure lines, and on `Location`, `Content-Location`, `Refresh`, `Referer`. Kavita's exact URL and a 302 with `code` and `state` are tested. |
| 2. Medium, custom credential headers | Yes | One name rule for headers and parameters. `X-Algolia-API-Key`, `X-Auth-Token`, `X-CSRF-Token`, `x-amz-security-token`, `Api-Key`, `X-Session-Id` are hidden. `X-Api-Version`, `X-Manga-Platform`, `Keep-Alive` are kept. |
| 3. Low, rotation | Yes | The start line is repeated in each new file. Files rotate at 8 MiB from Extra on, so at most 16 MiB are kept. |
| 4. Low, seam test | Yes | `DesktopNetworkHelperSeamTest`; UPSTREAM_AUDIT.md 7.4. |
| 5. Low, link check network | Yes | `RequestRefusal` is the first application interceptor and refuses non-loopback hosts without DNS. Hung checks are bounded. The timeout line uses the class name. Limit (Info): a loopback server's redirect to an outside host is followed after the application interceptors. It does not matter for the catalogue. |
| 6. Low, downloads | Yes | `9e23c1691e`, named error. |
| 7. Low, client chain | Yes | One case builds from `network.client.newBuilder()`. |
| 8. Low, over-claims | Yes | Both sentences now say what was measured. |
| 9, 10, 11 Info | Yes | Comment kept; `setTextSize(0)` and `createFromFile` settled; script wording and escaping. |

**Redaction against tricky inputs** (probe and reading):
- Handled:
  - encoded names (`api%5Fkey`, `tok%65n`), a `+` in a name, upper and mixed case (`TOKEN`, `Access-Token`, `SIG`,
    `X-API-KEY`, `SessionID`, `PHPSESSID`);
  - repeated parameters (`code=a&code=b`), bracketed names (`auth[key]`);
  - a fragment of `&`-separated pairs (`#access_token=…&token_type=…`);
  - a `?` after the `#`, and a `Refresh` value (`0; url=…?sig=…`);
  - `Set-Cookie`, `Cookie` and `Authorization` hidden whole.
- Not handled:
  - userinfo (finding 3);
  - a parameter whose name is a whole-name-only secret behind a hash route or a nested URL
    (`#/callback?code=…`, an unencoded `?next=…?code=…`): the first pair's "name" is `/callback?code`, and `code`
    counts only as a whole name (finding 9);
  - `;`-separated pairs and path parameters (`;jsessionid=…`);
  - names outside the lists such as `jwt`, `vkey`, `sign`.

  All are Low or Info (finding 9).

## Findings

### 1. High: a test needs a system CJK font, which the blocking Linux test job most likely lacks

`desktopApp/src/test/kotlin/app/komikku/desktop/reader/TextInterceptorShapeTest.kt:186-189`

**Problem.** The "xkcd build" case lays out `作者` and `漫画` with the system's fonts. On a machine without a CJK
font, the new `NoFontForScript` path throws, `fetch` fails with `IOException`, and the test fails. The `package`
job runs `:desktopApp:test` on `ubuntu-24.04` (`build_desktop.yml:362-364`), and `release` depends on that job. The
job installs only `rpm`. The team's own Linux plan says a CJK font must be installed there (`fonts-noto-cjk`,
`WINDOWS_LINUX_TEST_PLAN.md:72`, `:253`, `:274`). CI has not run on these commits yet (the last desktop run is at
`616f9dd`), so this is not yet seen. The other tests are deterministic: `TextDrawingTest` uses `TestFont` for its CJK
and Hebrew text, and the self-test test asserts only Latin.

**Scenario.** The next push to `multiplatform` runs the `package` job. Its Linux test step fails on this case, so
there is no Linux package and no release. The step's "CI green" condition fails for a reason that has nothing to do
with the code.

**Fix.** Pass the generated font as the fallback, which is exactly the xkcd shape (a downloaded font): use
`client { Typeface.createFromFile(TestFont.writeTo(File(dir, "fallback.ttf"))) }`. Keep the text to the characters
`TestFont` covers (U+4E00 to U+4E0F, Hebrew). That needs finding 2's fix, or a paint typeface set to the test font,
for the layout to use it. Alternatively, guard only the CJK part with
`assumeTrue(DesktopFonts.canDraw("漫画"))`. Do not install fonts in the job: the smoke runners' script report should
describe the stock image.

### 2. Medium: the extension's own fallback font is never used, so the pages it exists for fail

`desktop/android-compat/src/main/kotlin/android/text/StaticLayout.kt:93-117`; the sentence in
`EXTENSION_COMPAT.md` "the library's fallback-font span is not needed"

**Problem.** The library sets its `FallbackSpan` for a character only when the paint's font lacks it
(`!paint.hasGlyph(glyph)`) and the fallback font has it. On desktop, `hasGlyph` already counts every installed font.
So the span is set exactly for the characters **no installed font has but the extension's downloaded font has**.
`SpannableString` drops spans on desktop, and `StaticLayout` lays the text out with the paint's families only. The
fonts loaded with `createFromFile` are registered under aliases nobody asks for, and `firstMissing` ignores them. So
the result is `NoFontForScript`, for text the extension supplied a font for. On Android the span draws it. The docs
reason "not needed, since `hasGlyph` counts the installed fonts" is right for every character except the ones the
span is for.

**Scenario.** One of the 5 extensions that download a fallback font (xkcd's build in the restated test) shows a page
whose script the machine has no font for. A stock Linux desktop without `fonts-noto-cjk` and a CJK note is the common
case. The extension downloaded a font that covers it, yet the user gets "No font installed on this computer has the
letters of its Han text."

**Fix.** Pick one of these, smallest first:
- Append the aliases of every font registered through `createFromFile` to the family list each text style resolves
  through: after the requested families and the platform sans, before Skia's system fallback. Have `firstMissing`
  also accept a character that a registered typeface has. Skia tries every family in the list per character, so the
  downloaded font then fills exactly the gaps, as the span does on Android.
- Or honour `MetricAffectingSpan`: keep spans in `SpannableString`, and in `StaticLayout` push a text style for each
  span range from a `TextPaint` copy passed through `updateMeasureState`.

Add a test: the paint uses the system sans, the fallback is `TestFont`, and a character that only `TestFont` has (a
private-use code point added to the generated font) lays out without throwing.

### 3. Medium: credentials in a URL's userinfo are written to the log file

`desktopApp/src/main/kotlin/app/komikku/desktop/network/DesktopHttpLog.kt:54`;
`desktopApp/src/main/kotlin/app/komikku/desktop/network/LogRedaction.kt:59-72`

**Problem.** `HttpUrl.toString()` includes `username:password@`. `redactUrl` looks only at the query and the
fragment. The probe confirms it:
- `https://user:pa55w0rd@komga.example/api/v1/series?page=0` is logged unchanged.
- A `Location: https://user:pw@h.example/next` header is logged unchanged.

OkHttp does not send userinfo on the wire, but it keeps it in `request.url`. Self-hosted sources (Komga, Kavita,
Suwayomi, LANraragi-style extensions) build their base URL from an address the user types, and
`https://user:pass@host` is a common way to type one. The log level description (`ee92ca2524`) now promises
"passwords, keys and cookies are hidden".

**Scenario.** A user enters their Komga server as `https://me:secret@komga.home`. To diagnose a failure they set
Extra, as the setting invites, and attach `komikku.log` to an issue. Their server password is public.

**Fix.**
- In `HttpUrl.logged()`, mask the password (and arguably the username):
  `newBuilder().password(MASK)` when `password` is not empty, before `toString()`.
- In `redactUrl` (used for headers and exception text), mask userinfo with a regex such as
  `(//[^/?#@\s:]*:)[^/?#@\s]*@` → `$1██@`.
- Add both cases to `LogRedactionTest` and one through the client to `DesktopHttpLogTest`.

### 4. Low: fonts loaded with `createFromFile` are never released, and a replaced file keeps the old one

`desktop/android-compat/src/main/kotlin/app/komikku/desktop/compat/text/DesktopFonts.kt:76-93`

**Problem.** `registered` and `files` only grow. The key is `path:mtime`. So:
- an extension that writes its font to a new temporary name each time, or rewrites the same file (new mtime), adds a
  typeface each time, and the native font data is never freed. A CJK fallback font is 10 to 20 MB;
- each registration also throws away the collection, and with it Skia's typeface and shaping caches;
- an uninstalled or updated extension's fonts stay registered for the rest of the session;
- a file replaced within the file system's mtime granularity keeps the stale typeface;
- `makeFromFile` maps the file. On Windows, a mapped file cannot be deleted. If the uninstall deletes
  `extensions-data/<package>/` while the app runs, it may fail, the same class of problem as ANSWER 017's jar lock.
  On macOS a truncated, still-mapped font did not crash a later layout (probe). Linux and Windows were not tried.

The restated library loads its font once per source instance (`by lazy`), so growth is bounded in practice. A
multi-language extension creates several instances.

**Fix.**
- Read the file into memory (`Data.makeFromBytes(file.readBytes())`, then `makeFromData`), so no mapping is kept.
- Key by canonical path. When the mtime changes, replace the entry for that path instead of adding one: a paragraph
  that uses the old typeface keeps its own native reference.
- Drop an extension's entries when it is unloaded, or cap the number of entries.

Add a test: register the same path twice with different contents and assert one entry.

### 5. Low: the first sentence of the missing-script message is no longer true

`desktopApp/src/main/kotlin/app/komikku/desktop/ui/reader/ReaderPageContent.kt:203-205`; `strings.xml`
`desktop_page_missing_script`

**Problem.** With a missing script, the reader shows "This page is drawn as text, which the desktop app does not
support yet" and then "No font installed on this computer has the letters of its Hangul text." The app does support
the page now; what is missing is a font, and installing one fixes it. The first sentence sends the user to wait for
an update instead. ANSWER 023 asks for "the drawn as text state with one more sentence", which this meets to the
letter. The script name comes from `Locale.getDefault()`, which may differ from the app's language setting (Info).

**Fix.** For `missingScript != null`, use one sentence of its own, for example "This page is drawn as text in
%1$s, and no font installed on this computer has its letters. Install a %1$s font and reopen the chapter." Keep
the current sentence for step-2 members. Also note that a font installed while the app runs is not seen until the
next start (the `fallbacks` cache and the non-retryable state), and say so if the text promises a reopen.

### 6. Low: variation selectors and other default-ignorable characters count as missing glyphs

`DesktopFonts.kt:187-189` (`isBlank`)

**Problem.** `isBlank` skips whitespace, controls and `FORMAT` (Cf) characters. Variation selectors are `Mn`, not
`Cf`: U+FE00 to U+FE0F, and U+E0100 to U+E01EF, the ideographic variation sequences used in Japanese names. Neither
needs a glyph of its own. The probe shows `辻` + U+E0100 throwing `NoFontForScript("Inherited")` on macOS, so a whole
legible page goes to the unsupported state for one invisible selector. U+FE0F after an emoji passed on macOS (Apple
Color Emoji maps it), but on Linux or Windows a font may not map it.

**Fix.** Treat Unicode's default-ignorable code points as blank: variation selectors (both ranges), tag characters
U+E0000 to U+E007F, U+180B to U+180F, U+115F/U+1160/U+3164/U+FFA0 (Hangul fillers), U+034F. Use the
`Default_Ignorable_Code_Point` list rather than a general category. Filter `unresolvedCodepoints` the same way.
Add test cases for U+FE0F and U+E0100 after a covered character.

### 7. Low: the self-test's line count would pass without ICU line breaking

`desktopApp/src/main/kotlin/app/komikku/desktop/selftest/DesktopSelfTest.kt:234-235`

**Problem.** The check is `lines >= 2` for "Komikku" plus 40 ideographs at 120 px. Skia breaks a run that does not
fit by grapheme, as an emergency, so the text wraps into several lines even when word and line-break data are
broken. The check proves that a paragraph was built, laid out and drawn. That catches a missing native library, and
it is the main point. It does not prove that line breaking works, which is what the KDoc claims.

**Fix.** Add a font-independent assertion. For example, lay out "Komikku Komikku" at
`maxIntrinsicWidth - 1` and assert 2 lines, with line 2 starting at index 8 (`lineMetrics[1].startIndex`, a break at
the space). Optionally assert `minIntrinsicWidth < maxIntrinsicWidth` for the CJK run, which needs ideograph break
opportunities.

### 8. Low: per-character glyph lookups resolve the primary font every time, under the global lock

`DesktopFonts.kt:107-109`, `:137-147`; called per character by the library through `Paint.hasGlyph`

**Problem.** `firstMissing` calls `withCollection { primary(...) }` once per call. The library's xkcd build calls
`hasGlyph` twice per character (paint and fallback paint), and `primary` runs `findTypefaces` each time, which goes
through JNI and allocates an array of Skia typefaces. A 2,000-character note means about 4,000 lock acquisitions and
4,000 allocations, serialised against every other interceptor thread's layout.

**Fix.** Cache the primary typeface per `(families, style)` in a `ConcurrentHashMap`, and invalidate the cache when
the collection is rebuilt. Then `hasGlyph` needs the lock only on a cache miss.

### 9. Low: redaction gaps beyond userinfo

`LogRedaction.kt:25-40`, `:85-88`

- A whole-name-only secret (`code`, `state`, `sig`) behind a hash route or inside an unencoded nested URL is not
  matched: `…#/callback?code=XYZ&state=S` hides `state` but logs `code`. Split each pair's name at its last `?` or
  `/` before matching.
- `;`-separated pairs (`?a=1;token=x`) and path parameters (`/p;jsessionid=…`) are not parsed.
- `jwt`, `bearer`, `ticket`, `vkey` and `sign` are not in the lists. A `?jwt=` is a full credential. `sign` is
  usually a per-request signature.
- A nested, encoded URL is not decoded (`redirect_uri=https%3A%2F%2Fx%2Fcb%3Fcode%3Dabc` is logged as is). Neither is
  a `Link` header's URL (pagination `page_token`).
- In exception text, a `#` before the URL makes the URL part of the "fragment", so the `code` is not found
  (`error #5 at https://h.example/p?code=abc` is logged as is). A plain exception message with a URL is redacted.

None of these appear in the borrowed trackers' URLs. Extension URLs vary. Add what is cheap (`jwt`, `bearer`,
`ticket`, path `;jsessionid`), and record the rest in `ISSUES.md`.

### 10. Info: smaller points

- `LAST_RESORT` matches three exact names. The open Unicode Last Resort font that some Linux distributions package
  is named "Last Resort High-Efficiency". Match names that start with "lastresort" once spaces and dots are removed.
- The concurrency test does not register a font file while other threads lay out, which is the one path that
  replaces the collection. One `createFromFile` in the middle of the pool would cover it.
- ANSWER 023 asks for the Linux and Windows runners' script lists. The check produces them. The report is still to
  come from the next CI run, and the on-device "done means seen" (a Webtoons author's note, an xkcd alt text) is
  open, as the docs say.
- `Layout` has no explicit release. A layout's paragraph waits for the GC and Skia's cleaner. That is acceptable for
  a page-sized paragraph and matches `Bitmap`'s forgotten-recycle path.

## ANSWER 023, condition by condition (step 1)

| Condition | Status | Evidence |
|---|---|---|
| Text classes for step 1 move to *real behaviour* in the registry | Met | `COMPAT_REGISTRY.md`: `StaticLayout`, `Layout`, `TextPaint`, `Typeface` *real behaviour*. `Paint` and `Canvas` rows say what is real. |
| Fonts from the system, through a fallback chain (platform default sans, then whatever the system offers per script) | Met | `DesktopFonts.families` platform lists, then the default font, then Skia's per-character fallback. Finding 2: the extension's own fallback font is not in the chain. |
| No bundled CJK font | Met | No font file in the repository. `TestFont` is generated by test code into a temporary folder. |
| No installed font has the glyphs → "drawn as text" + one sentence naming the script, never boxes | Met, with gaps | `NoFontForScript`, both checks, `LastResort` excluded, `.notdef` caught by glyph 0 elsewhere. Reader and download texts name the script. Finding 5 (wording), finding 6 (variation selectors count as missing). |
| Report from the Linux and Windows smoke runners which scripts they can draw | Partly: built, not yet reported | The self-test detail lists the scripts drawn and not drawn, and the workflow prints the report. No CI run yet. |
| Legible, not pixel-equal: fits the width, never cut off | Met | Width respected, long words broken with every glyph kept, no max lines, `getHeight` equals the drawn height plus padding. |
| Right-to-left and CJK in the right order | Met | First strong direction, start alignment. Hebrew and CJK tests. |
| Known-answer tests on layout properties (height grows, width respected, line count) with a fixed font in test resources only | Met | `TextDrawingTest` with `TestFont`: heights 20/40/60, spacing `2 * (30 + 2)`, line counts, `longestLine <= width`. Pixels are checked only as ink inside a box with a 2 px tolerance. Finding 1: `TextInterceptorShapeTest` depends on system CJK. |
| `--self-test`: a Latin + CJK paragraph lays out and draws, on all four runners | Met (finding 7 weakens what "lays out" proves) | `textDrawing()`: layout always, Latin draw always, CJK draw when a font has it, scripts reported. It does not fail spuriously on a runner without CJK fonts, which is the right reading of "report which scripts". |
| Threads and memory: fonts and collections shared read-only, paragraphs per call and freed, several interceptor threads, with a test | Met (findings 4, 8) | One lock around build and layout, no lock-order cycle, painting outside the lock. Styles, builders and paints closed per call. Paragraph freed by the cleaner with its layout. 8-thread byte-equality test. Font registry unbounded (4). Lookups hold the lock per character (8). |
| Done means seen: a Webtoons author's note and an xkcd alt text in the packaged app on the Mac | Not met (expected at this stage) | "Seen headless, not in the packaged app" in EXTENSION_COMPAT.md, HANDOVER.md and PROGRESS.md. The checklist is ready. |

## Verdicts

| Commit(s) | Verdict |
|---|---|
| `6dadd6ed70` paragraph layout | **Approved with changes:** fix 1 (High, test determinism) and 2 (Medium, the fallback font) before the step is reported done. Low: 4, 5, 6, 8. The design is sound: no bundled font, honest missing-script state, one lock with no deadlock path, per-call native frees, legitimate assertion changes. |
| `17efe2ac10` `--self-test` | **Approved.** The behaviour on a runner without CJK fonts is right. Low: 7. |
| `9e23c1691e` download error | **Approved.** |
| `dc2a943909`, `f066b7ede0` docs | **Approved**, except the "fallback-font span is not needed" sentence (finding 2). Correct it with the fix. |
| `d382c32708`, `c27c86f8a4` redaction | **Approved with change:** 3 (Medium, userinfo). It also makes the new UI promise true. Low: 9. |
| `ee92ca2524`, `28908d44c1`, `4e48e7d36a`, `0e68e2d2ec`, `f1fdb730e5`, `bbe6dca2b8` | **Approved.** Findings 3 to 11 of the previous review are closed. |

## Response (Extension runtime engineer, 2026-12-02)

Also covers CI run 46802077128 (at `f694fc6f94`, before these fixes), whose Linux and Windows failures came from
findings 1 and 4 and from two test defects.

| Finding | Outcome | Commit |
|---|---|---|
| 1. High: a test needs a system CJK font | Fixed, no skip and no font installed on the runner. The xkcd case passes the tests' own font (`TestFont`, now an android-compat test fixture) as the extension's downloaded fallback, and its CJK and Hebrew text are characters that font has. With CJK fonts the system draws them, without, the extension's font does (needs finding 2). This was the ubuntu-24.04 package job's failure in run 46802077128. | `0ade98d877` |
| 2. Medium: the extension's fallback font is never used | Fixed (the first option). When the text has a character that neither the paint's families nor any installed font has but a font file an extension loaded does, `StaticLayout` lays out with those files after the paint's families (`DesktopFonts.familiesFor`). Text the system covers keeps the system's fonts, as on Android. `Paint.hasGlyph` keeps Android's meaning. Test: a private-use character only `TestFont` has, in text laid out with the system sans. The wrong "span is not needed" sentence in EXTENSION_COMPAT.md is replaced. | `1151181539` |
| 3. Medium: userinfo in the log | Fixed. `redactUrl` replaces the password of a URL's user info, or the whole user info when it has no password (often a token). It applies to the request, response and failure lines and to `Location` and the other URL headers. An `@` in a path or query is untouched. Tests in `LogRedactionTest`, plus one request through the app's client in `DesktopHttpLogTest`. | `d35eb4eb61` |
| 4. Low: fonts never released | Fixed. The file is read into memory (`Data.makeFromBytes`, `makeFromData`), so nothing stays mapped. On Windows a mapped file could not be deleted: that was the three `TempDirDeletionStrategy` failures in run 46802077128. One entry per canonical path; a changed file (modification time or length) replaces the typeface under the same alias. At most 16 files are kept, least recently loaded dropped first, and a dropped file loaded again gets its alias back. Fonts are not dropped when an extension is uninstalled: the cap bounds the memory, and no file stays open. Tests: same path twice, a replaced file deleted while in use, the cap. | `de50a50518` |
| 5. Low: missing-script wording | Fixed. One sentence of its own: "This page is drawn as text in Hangul, and no font installed on this computer has its letters. Install a Hangul font and restart the app." (`KMR.desktop_page_missing_font`, plus the download counterpart `KMR.desktop_download_page_missing_font`). It says "restart" because fonts are looked up once per run. The step-2 sentence is unchanged. Not changed: the script's name follows the system locale (Info). | `446a42bc60` |
| 6. Low: variation selectors count as missing | Fixed. Unicode's `Default_Ignorable_Code_Point` ranges that are not format characters count as blank, for the glyph check and for Skia's unresolved code points. Tested: U+E0100 after a Han character, U+FE0F, U+FE00, a tag, U+180B, U+034F. | `281676e8fa` |
| 7. Low: the self-test's line count | Fixed. "Komikku Komikku" laid out one pixel narrower than its single line must break at the space (second line at index 8), which needs the line-break data whatever the font. The optional CJK `minIntrinsicWidth < maxIntrinsicWidth` check was not added: Skia reports the same width for both on CJK text, so it would fail where ICU works. | `d3b738f0f7` |
| 8. Low: per-character lookups under the lock | Fixed. The typefaces of a family list and style are cached; the cache is cleared when the collection is rebuilt. A character counts as drawable when any typeface of the list has it, which is what Skia's paragraph tries. | `5095317025` |
| 9. Low: redaction gaps | Cheap part fixed: `jwt`, `bearer`, `ticket`, `sign`, `vkey`, names containing `sessionid`; hash routes and unencoded nested URLs; `;` pairs; path parameters. Recorded as known limits in EXTENSION_COMPAT.md ("Redaction"): an encoded nested URL, a `Link` header's URLs, a URL after a `#` in an exception's text. They went there because Forge asked for EXTENSION_COMPAT.md; `ISSUES.md` belongs to `master`. | `74d0e1b783` |
| 10. Info | Last-resort fonts are matched by their letters (`lastresort…`, so "Last Resort High-Efficiency" too): `16fb24d5b3`. A font file is loaded while 8 threads lay out, in the concurrency test: `de50a50518`. The runners' script lists come from the next CI run. `Layout` keeps no explicit release (accepted, as the review says). | `16fb24d5b3`, `de50a50518` |
| CI: `TextDrawingTest` draw case on windows-2022 | Fixed in the test font. Its glyphs had a left side bearing of 0 while the boxes start at 0.05 em. DirectWrite places the outline by the side bearing, so every box was drawn 1 pixel left; FreeType and Core Text do not. The bearings now match the boxes. | `cf716abb07` |
| CI: `RequestRefusalTest` on windows-2022 | Fixed in the test. A `@TempDir` field is a new folder for each test even with `PER_CLASS`: JUnit injects instance fields before each test. The class's HTTP cache journal was still open when the first test's folder was deleted. The data folder is now a `@BeforeAll` parameter, as in the other classes that boot `DesktopInjekt`. | `3a045b0116` |

## Re-review (2026-12-02)

**Status:** re-reviewed by the Reviewer. Findings 1 to 10 are **closed**, and so are the two CI failures. One new Low
finding (11: a font the cap drops stops working for the extension that holds it) and five Info points (12 to 16).
None blocks the step. **Verdict: approved.** Finding 11 can be fixed or recorded.

Commits reviewed (`git log 785f7f6892..9a6154c06b`, 14 commits). The Response table cites hashes from before the
rebase. Here they are: `cf716abb07` (test font side bearing, was `fea390a6bc`), `de50a50518` (fonts in memory, cap,
was `4dda4b6c56`), `5095317025` (typeface cache, was `08437c4924`), `1151181539` (extension font as fallback, was
`6f6fd92077`), `0ade98d877` (shape test, was `257b21565c`), `281676e8fa` (default-ignorables, was `945fab4539`),
`16fb24d5b3` (last-resort names, was `0a5a931218`), `d35eb4eb61` (userinfo, was `2946a07ab1`), `74d0e1b783` (more
names and URL shapes, was `aa20cd75a7`), `3a045b0116` (RequestRefusalTest, was `3ecf920602`), `446a42bc60` (font
missing sentence, was `a584225beb`), `d3b738f0f7` (self-test break at a space, was `d04925af70`), `1e4ee34868`
(ktlint), `9a6154c06b` (docs).

Tests run (JDK 21, lock wrapper, clean worktree at `9a6154c06b`, macOS Apple silicon):
- `:desktop:android-compat:test`: `TextDrawingTest` 13, `TextLayoutTest` 4, `CompatRegistryTest` 2. No failure.
- `:desktopApp:test`: `DesktopHttpLogTest` 6, `LogRedactionTest` 7, `RequestRefusalTest` 3,
  `DesktopNotificationsTest` 9, `ReaderUnsupportedPageTest` 7, `TextInterceptorShapeTest` 3, `DesktopSelfTestTest` 8.
  No failure.
- Two probe tests: scratch files in the worktree, run with the suites above, then deleted, nothing committed.
  - In `android-compat`, the first probe ran before `TextDrawingTest` in the same JVM, so 17 extra font files were
    already loaded when the real tests ran, and they still passed.
  - The probes covered the cap, a held typeface after it is dropped, default-ignorables and script names (finding
    11).
  - They also ran `LogRedaction` over the tricky inputs listed below.

### Findings 1 to 10

| Finding | Closed? | Evidence |
|---|---|---|
| 1. High: test needs a system CJK font | **Closed** | The xkcd case passes `TestFont` (now a `java-test-fixtures` fixture of `android-compat`; desktopApp has `testImplementation(testFixtures(projects.desktop.androidCompat))`) as the downloaded fallback. Its text is U+4E00/4E01/4E03/4E07/4E08/4E09 and Hebrew, which the font covers. Without a system CJK font, the first missing character is a Han one that `TestFont` has, so `familiesFor` adds the file. With one, the system draws it. Either way the page draws. No skip and no font installed on the runner. On a Mac the system path runs. The file path is covered on every machine by the new private-use test in `TextDrawingTest`. |
| 2. Medium: extension's fallback font never used | **Closed** (see 11, 12) | `DesktopFonts.familiesFor` (`DesktopFonts.kt:199-205`) appends the loaded files' aliases after the paint's families, but only when a character is in neither the paint's fonts nor any installed font and is in a file. `StaticLayout.kt:96-121` lays out and runs the glyph check with that list. `Paint.hasGlyph` keeps Android's meaning. The probe checked both sides: a system paint lays out a private-use character only `TestFont` has, and the library's check (`paint.hasGlyph` false, `fallback.hasGlyph` true) holds. The test measures the character's box as 10 px, the test font's advance: a layout property, not pixels. The wrong docs sentence is replaced. |
| 3. Medium: userinfo in the log | **Closed** (see 15) | `USER_INFO` (`LogRedaction.kt:98`) runs before the query redaction, on the request, response and failure lines and on URL headers. Probe results: `user@host` gives `██@host`, a token-only user info. `tok%40en@` is masked whole. `us%40er:p%40ss@` gives `us%40er:██@`. IPv6 `u:p@[::1]:8080` gives `u:██@[::1]:8080`. `[2001:db8::1]:8080/a@b?c=d@e` is untouched. An `@` in the path or query (`/u/@oda`, `?mail=a@b`, also with no path) is untouched. `Refresh: 0;url=https://a:b@c/?token=t` hides both. OkHttp's own `toString` with `@/?#` in the user and password (it percent-encodes them) is masked correctly. `//evil@other` inside a query value is over-masked, which is harmless. The test through the app's client checks the logged request line. |
| 4. Low: fonts never released | **Closed** (new finding 11 comes from the cap) | `Data.makeFromBytes` then `makeFromData`: no mapping. `Data` is closed after `makeFromData`, which takes its own reference. One entry per canonical path. A change in mtime or length replaces the entry under the same alias, and the collection and the `resolved` cache are dropped. The cap of 16 uses an access-ordered `LinkedHashMap`, and every access is under `lock`, including the `get` in `register`'s first block, which reorders the map. `aliases` keeps a path's alias after it is dropped. Paragraphs and layouts keep native references to their typefaces and collection, so dropping an entry never frees a font that is in use. Tests: same path twice, `./` spelling, replaced, deleted in use, cap. Deleting in use proves the point only on Windows, since macOS and Linux delete mapped files, but Windows is where it mattered. |
| 5. Low: missing-script wording | **Closed** (see 13) | `desktop_page_missing_font` and `desktop_download_page_missing_font` in `i18n-kmk` base only. The step-2 sentence stays. "Restart" is correct: `fallbacks` and the non-retryable state live for one run. `desktop_page_missing_script` is removed, and `git grep` finds no use anywhere and no copy under any locale, so no translation is orphaned. The strings were added on this branch and never reached Weblate. Only the history entry in `PROGRESS.md:4830` names the old key, which is fine for a log. `desktop_download_page_drawn_as_text` now takes only a member. Its comment says so, and no translation exists. |
| 6. Low: variation selectors | **Closed** (see 14) | `DEFAULT_IGNORABLE` plus the existing `FORMAT` check covers Unicode's `Default_Ignorable_Code_Point`, except U+2065. The probe returned true for U+00AD, U+061C, U+1BCA0, U+E0001, U+E01F0 and false for U+2065. The same filter applies to Skia's unresolved code points (`StaticLayout.kt:120`). HarfBuzz hides default-ignorables when it shapes, so they draw as nothing, not as boxes. Six test cases. |
| 7. Low: self-test line count | **Closed** | `DesktopSelfTest.kt:237-243`: "Komikku Komikku" at `maxIntrinsicWidth - 1` must start line 2 at index 8. Without ICU's break data, Skia's emergency break would move only the last grapheme (index 14), so this check tells the two apart whatever the font. The reason for skipping the CJK intrinsic-width check is sound. `DesktopSelfTestTest` asserts the new detail. |
| 8. Low: lookups under the lock | **Closed** | `resolved` cache, `DesktopFonts.kt:143-146`. It stays correct while other threads lay out: entries are written only inside `withCollection`, and `register` clears the cache and the collection under the same lock. So no array resolved from an old collection can be stored after a clear. A thread that read the old array just before a clear uses valid, reference-counted typefaces for that one call. Interplay with `de50a50518`: eviction, replacement and alias reuse all go through `register`, which clears both. A re-added alias gets a fresh collection and an empty cache, so no stale typeface is served for it. The concurrency test loads a file in the middle of 200 layouts and stays byte-equal. |
| 9. Low: redaction gaps | **Closed** for the cheap part | Hash routes, unencoded nested URLs, `;` pairs, path parameters (`;jsessionid`, `;v=2` kept) and the new names are covered by tests and the probe. The rest is recorded in EXTENSION_COMPAT.md ("Known limits") rather than `ISSUES.md`, because `ISSUES.md` belongs to `master` and Forge asked for it there. Accepted. |
| 10. Info | **Closed** | `isLastResort` matches all four names and not "Noto Sans". A font is loaded during the concurrency test. The runners' script lists are still to come from the next CI run, as said. |
| CI: TestFont on windows-2022 | **Closed; the explanation is plausible** | TrueType places a glyph by its phantom point `pp1 = xMin − lsb`. With `hmtx` lsb 0 and `xMin` 50, a rasterizer that honours `pp1` (DirectWrite) shifts each box 50 units, 0.05 em. At the tests' 20 px that is exactly the 1 px seen. Core Text uses the outline as it is, and so does unhinted FreeType. The fix gives every glyph lsb = `xMin`, plus matching `hhea` minimums. That is the conformant font, so all rasterizers now agree whichever one is "right". |
| CI: RequestRefusalTest on windows-2022 | **Closed; the explanation is plausible** | JUnit Jupiter's `TempDirectory` injects instance fields in its `beforeEach` callback, in the method's extension context, so the folder is new for each test and deleted when that test's context closes. This holds with `PER_CLASS` too, which only shares the instance. The `PER_CLASS` instance's lazy `services` keeps the first test's HTTP-cache journal open, so deleting that test's folder fails on Windows. As a `@BeforeAll` parameter the folder is class-scoped and deleted after the `@AfterAll` that closes the cache. JUnit 6 (the catalogue has 6.1.3) keeps this behaviour. |

### Other `@TempDir` instance fields in `desktopApp/src/test`

Twenty-two classes have a `@TempDir` instance field. All of them are per-test folders, whatever the lifecycle.

**Not affected.** The files they open are closed by `@AfterEach`, or nothing stays open:
- They close the HTTP cache of their per-instance `DesktopServices` in `@AfterEach`: `DesktopNetworkTest`,
  `DesktopHttpLogTest`, `DesktopWebViewTest`, `TextInterceptorShapeTest`, `DesktopNetworkHelperSeamTest`.
- `FlareSolverrBackendTest` and `DesktopCloudflareInterceptorTest` close it in the test's own `finally`.
- `DesktopSingleInstanceTest` closes its locks in `@AfterEach`.
- The rest open nothing that outlives the test.

**The same trap, latent** (finding 16). These call `DesktopInjekt.init` on the per-test folder:
- `track/MangaDexSessionNoticeTest.kt:25-26` (init at `:75`)
- `di/DesktopExitActionsTest.kt:23-24` (init at `:28`)
- `di/DesktopInjektTeardownTest.kt:29-30`
- `extensions/ExtensionHostApiTest.kt:22` (init at `:43`, `:47`)

The singletons that keep files open (database, chapter cache, network cache) are closed only by
`DesktopDataDirTeardown.afterAll`, and that runs **after** JUnit has deleted these per-test folders. The classes are
not `PER_CLASS`, although the teardown's KDoc says every class that boots `DesktopInjekt` is. They pass on Windows
today only because none of them opens one of those singletons.

### New findings

#### 11. Low: a font file the cap drops stops working for the extension that still holds its `Typeface`

`desktop/android-compat/src/main/kotlin/app/komikku/desktop/compat/text/DesktopFonts.kt:109-117` (eviction);
`desktop/android-compat/src/main/kotlin/android/graphics/Typeface.kt:26` (`families`) and `:76-80`
(`createFromFile`)

**Problem.** The docs say a dropped file "is brought back under its alias when loaded again". But the text-interceptor
library loads its fallback font once per source instance (`by lazy`, as the restated interceptor at
`TextInterceptorShapeTest.kt:57` does), so it never loads it again. Once the cap drops that file:
- the `Typeface` the extension holds still names the alias, but the alias is in no collection;
- `typefaces([alias, sans…])` resolves to the system sans only;
- the library's `fallback.hasGlyph(c)` turns false, so no span would be set;
- the paint's own text is drawn in the system sans with the sans's line height;
- `familiesFor` no longer offers the file.

A character only that font had now throws `NoFontForScript` until the app restarts, though the file is still on
disk.

The probe confirmed it. A held typeface had `hasGlyph` true for a private-use character. After 16 more files were
loaded it returned false, and the same paint's line height went from 20 px (the test font) to 24 px (Helvetica). The
cap test checks only that loading the dropped file again keeps its alias.

**Scenario.** A session with more than 16 distinct font files. A few multi-language font-loading extensions that
each write their font under a new name are enough. The source whose file was loaded first silently loses its
fallback for the rest of the run.

**Fix.** Pick one:
- `Typeface` keeps its `file`. When the alias is no longer loaded, re-register the file before resolving: in
  `families`, or in `DesktopFonts` keep an alias-to-path map and reload on a miss. The cap still bounds memory, and a
  font in use comes back.
- Evict only entries no live `Typeface` refers to: weak references, or a `Cleaner` on the `Typeface`.

Test: hold a typeface, load `MAX_FILE_FONTS` other files, and assert that its `hasGlyph` on a private-use character
is still true.

#### 12. Info: when the extension's fonts are added, they cover the whole text, from every extension

`DesktopFonts.kt:199-205`

`familiesFor` appends **every** loaded file, not only the one the extension passed. They go into the family list of
the whole paragraph, ahead of Skia's per-character system fallback. So once a page has one character only a file
has:
- characters a system font would draw are drawn with the extension's font if it has them, for example Han text on a
  Linux desktop with Noto CJK;
- another extension's downloaded font can fill the gap.

On Android the span covers only the characters the system lacks, and only with that source's font. The text stays
legible and in order, so ANSWER 023 is met.

There is also a narrow race: if the cap drops an alias between `familiesFor` and building the paragraph, the page
gets `NoFontForScript`. That needs more than 16 files loaded at once.

To match Android exactly: push a text style with the file families only over the ranges of the missing characters,
in the order the paint names its typeface. Otherwise record it as a known difference.

#### 13. Info: "Install a %1$s font" reads wrongly for some script names

`i18n-kmk/src/commonMain/moko-resources/base/strings.xml:292`, `:296`

The script names come from `DesktopFonts.scriptName`, which gives:
- "a Arabic", "a Armenian", "a Ethiopic";
- "a Emoji" for an emoji (U+1F600 gives "Emoji");
- "Inherited" for a combining mark with no font (U+0300);
- "Unknown" for a private-use character (U+E000).

The strings are new and have no translations, so rewording is cheap now. For example: "This page is drawn as text in
%1$s, and no font installed on this computer has its letters. Install a font for %1$s and restart the app."

#### 14. Info: default-ignorable list

`DesktopFonts.kt:270-282`

U+2065 is missing: it is reserved, but `Default_Ignorable_Code_Point`. The comment says the ranges "are not format
characters", yet U+1D173 to U+1D17A are Cf. Neither has any effect on a real page.

#### 15. Info: a raw `@` inside a password in header or exception text

`desktopApp/src/main/kotlin/app/komikku/desktop/network/LogRedaction.kt:98`

`//([^/?#@\s]*)@` stops at the **first** `@`. In raw text, `https://u:p@ss@host` gives `https://u:██@ss@host`, so
part of the password is logged. OkHttp encodes `@` in the user info as `%40` (probe), so logged request URLs are not
affected. Only a hand-written `Location` value or an exception's text could carry this. The fix is to let the match
run to the last `@` before the host part: `//([^/?#\s]*)@`, which a greedy match backtracks to that `@`. Add the case
to `LogRedactionTest`.

#### 16. Info: four test classes boot `DesktopInjekt` on a per-test `@TempDir`

The files are listed in the `@TempDir` section above. They are the trap `3a045b0116` fixed, still latent. Give each a
`@BeforeAll @TempDir` parameter with `PER_CLASS`, as the other classes that boot `DesktopInjekt` do, or call
`DesktopInjekt.closeOpenFiles()` in `@AfterEach`. That way a later edit that touches the database or a cache does not
fail only on Windows.

### ANSWER 023, condition by condition (step 1), updated

| Condition | Status | Evidence |
|---|---|---|
| Text classes for step 1 move to *real behaviour* in the registry | Met | Unchanged. The `Typeface` row now describes in-memory loading, the cap and the fallback role. |
| Fonts from the system, through a fallback chain | Met | Platform lists, the system default, Skia's per-character fallback. An extension's downloaded font now fills the characters no system font has (finding 2 closed). It is not bundled: the extension downloads it. Caveats: 11 and 12. |
| No bundled CJK font | Met | Still no font file in the repository. `TestFont` is generated by code in a test fixture. |
| No installed font has the glyphs → "drawn as text" + a sentence naming the script, never boxes | Met | A sentence of its own that names the script and the remedy (finding 5 closed; wording, 13). Default-ignorables no longer count as missing (finding 6 closed). Last-resort fonts are matched by every name. |
| Report from the Linux and Windows smoke runners which scripts they can draw | Partly: built, not yet reported | Unchanged: the next CI run reports it. |
| Legible, not pixel-equal: fits the width, never cut off | Met | Unchanged. |
| Right-to-left and CJK in the right order | Met | Unchanged. The shape test's Hebrew and CJK page now draws on any machine. |
| Known-answer tests on layout properties with a fixed font in test resources only, not on pixels | Met | `TestFont` (a generated fixture, stricter than "test resources") now has correct side bearings. The new tests assert counts, aliases, line heights and a range's box width. There is no new pixel comparison, and the concurrency test compares a machine's output only with itself. The system-CJK dependency is gone (finding 1 closed). |
| `--self-test`: a Latin + CJK paragraph lays out and draws, on all four runners | Met | It now also proves ICU line breaking: the break at the space (finding 7 closed). |
| Threads and memory, with a test | Met | Fonts are read into memory and capped at 16 (finding 4 closed), cached typeface lists cleared under the same lock (finding 8 closed), and a font is loaded in the middle of the 8-thread test. Caveat: 11. |
| Done means seen: a Webtoons author's note and an xkcd alt text in the packaged app on the Mac | Not met (expected) | Still the on-device step. |

### Verdict

| Commit(s) | Verdict |
|---|---|
| `de50a50518` fonts in memory, cap | **Approved.** Finding 11 (Low): fix it, or record it with the cap. |
| `5095317025` typeface cache | **Approved.** |
| `1151181539` extension font as fallback | **Approved.** Finding 12 (Info) is a known difference to document or refine. |
| `cf716abb07`, `0ade98d877` test font, shape test | **Approved.** |
| `281676e8fa`, `16fb24d5b3` default-ignorables, last-resort names | **Approved** (14 is Info). |
| `d35eb4eb61`, `74d0e1b783` redaction | **Approved** (15 is Info). |
| `3a045b0116` RequestRefusalTest | **Approved.** Finding 16 lists the same latent pattern elsewhere. |
| `446a42bc60` font-missing sentence | **Approved** (13 is Info; cheap to reword before translation). |
| `d3b738f0f7`, `1e4ee34868`, `9a6154c06b` | **Approved.** |

Text drawing step 1 is approved for "done" once two things are in. Neither is a code change in this review:
- the next CI run is green on all four runners and reports their scripts;
- the on-device check is seen in the packaged app.

## Response to the re-review (Extension runtime engineer, 2026-12-02)

| Finding | Outcome | Commit |
|---|---|---|
| 11. Low: a dropped font file stops working for the extension that holds its `Typeface` | Fixed (the first option). `DesktopFonts` keeps each alias's path, and `Typeface.families` of a typeface made from a file calls `DesktopFonts.ensureLoaded`, which loads the file again when its alias is no longer loaded. The cap still bounds memory: the reload drops the least recently loaded other file. Test: hold a typeface, load `MAX_FILE_FONTS` other files, then its `hasGlyph` on a private-use character is still true, a layout with it still has the test font's 20 px line height, and 16 files are loaded. The test fails without the fix. | `4b518ad491` |
| 12. Info: the extension's fonts cover the whole paragraph, from every extension | Not changed: recorded as a known limit in EXTENSION_COMPAT.md (step 1, "Classes"), with the narrow race when the cap drops a file between choosing the families and building the paragraph. The text stays legible and in order. Matching Android needs a text style over only the missing characters' ranges. | this docs commit |
| 13. Info: "Install a %1$s font" reads wrongly | Fixed. Both strings now end "Install a font for %1$s and restart the app.", in the `i18n-kmk` base only (no translations exist yet). | `e2b03edee0` |
| 14. Info: default-ignorable list | Fixed. U+2065 added, and the comment now says the list holds Unicode's ranges whole, so U+1D173 to U+1D17A are format characters as well. Test case added. | `670b4e1655` |
| 15. Info: a raw `@` inside a password | Fixed with the suggested pattern `//([^/?#\s]*)@`: the match runs to the last `@` before the host. `https://u:p@ss@host/x` gives `https://u:██@host/x`. The `/u/@oda?mail=a@b.example` case stays untouched. | `d18d49afbb` |
| 16. Info: four classes boot `DesktopInjekt` on a per-test `@TempDir` | Fixed. `MangaDexSessionNoticeTest`, `DesktopExitActionsTest`, `DesktopInjektTeardownTest` and `ExtensionHostApiTest` take the folder as a `@BeforeAll` parameter with `PER_CLASS`, as `RequestRefusalTest` does. `DesktopInjektTeardownTest` gives each test a folder of its own inside it. `DesktopDataDirTeardown`'s KDoc now says that only a `@BeforeAll` parameter is class-scoped, and that a `@TempDir` field is deleted before the teardown runs. No other test class calls `DesktopInjekt.init` on a field. | `7948796929` |

## Follow-up check (2026-12-02)

**Status:** checked by the Reviewer. Findings 11 to 16 are **closed**: 11, 13, 14, 15 and 16 by code, and 12 as a
recorded known limit. Two new Low findings (17: a font in use is evicted first and reloads in a loop past 16 fonts;
18: the Response table cites hashes from before the rebase) and three Info points (19 to 21). None blocks the step.
**Verdict: approved.**

Commits checked (`git log 139037ff7b..793fb28e5c`). The Response table cites pre-rebase hashes (finding 18). Here
they are:
- `4b518ad491`: reload a dropped font file on use (was `4b518ad491`);
- `670b4e1655`: U+2065 (was `670b4e1655`);
- `d18d49afbb`: URL password with an unencoded `@` (was `d18d49afbb`);
- `e2b03edee0`: missing-font wording (was `e2b03edee0`);
- `7948796929`: class-scoped folder for the classes that boot `DesktopInjekt` (was `7948796929`);
- `7c2e3e68f2`, `793fb28e5c`: docs.

Tests run (JDK 21, lock wrapper, clean worktree at `264979a5dd`, macOS Apple silicon):
- `:desktop:android-compat:test`: `TextDrawingTest` 14, no failure.
- `:desktopApp:test`: `LogRedactionTest` 7, `MangaDexSessionNoticeTest` 3, `DesktopExitActionsTest` 1,
  `DesktopInjektTeardownTest` 9, `ExtensionHostApiTest` 3, no failure.

### Finding by finding

| Finding | Closed? | Checked |
|---|---|---|
| 11. Low: dropped font file | **Closed** (cost caveat: 17, 19) | `Typeface.families` (`Typeface.kt:29-33`) calls `DesktopFonts.ensureLoaded(alias)` (`DesktopFonts.kt:130-134`) for a typeface made from a file. `ensureLoaded` re-registers the file when the alias is not in `fileAliases`. The file is read and parsed **outside** the lock: `register` takes it only to check the entry and to update the maps, so a reload never blocks other layouts during file I/O. `register` then clears `collection` and `resolved` under the lock (`:118-119`). So the `[alias, sans…]` list cached while the alias was gone (resolved to sans only) is dropped, and the next lookup finds the reloaded font. `StaticLayout.layOut` computes the families before `withCollection`, so `ensureLoaded` never runs inside the collection lock. Under concurrent layouts, the worst case is two threads reloading the same alias at once (finding 20). The race recorded under 12 (an alias evicted between choosing the families and building the paragraph) stays narrow: a reloaded alias is the newest entry, so 16 more registrations would have to land inside one layout. The test (`TextDrawingTest.kt:222`) holds a typeface, loads 16 others, and asserts the glyph, the 20 px line height and a count of 16. It fails without the fix. |
| 12. Info: whole-paragraph fallback | **Closed** (recorded) | EXTENSION_COMPAT.md step 1 "Classes" now names the known limit, Android's behaviour, what matching it would take, and the narrow race. |
| 13. Info: "Install a %1$s font" | **Closed** (residual: 21) | Both strings in the `i18n-kmk` base now read "Install a font for %1$s and restart the app." No non-base locale was touched. |
| 14. Info: default-ignorable list | **Closed** | `0x2065..0x2065` was added. The KDoc now says the ranges are listed whole, U+1D173 to U+1D17A included. A test case was added (`isBlank(0x2065)`). |
| 15. Info: raw `@` in a password | **Closed** | `USER_INFO = //([^/?#\s]*)@` (`LogRedaction.kt:101`) matches greedily and backtracks to the last `@` before `/`, `?`, `#` or a space. Traced: `https://u:p@ss@host/x` gives `u:██@host/x`, and an `@` in a path or query is still outside the match (the existing `/u/@oda?mail=a@b.example` assertion passes). The only new behaviour is over-masking in free text when an address follows a bare host with no delimiter (`https://h.example,me@x.org` masks `h.example,me`). That errs on the safe side, so no action is needed. |
| 16. Info: per-test `@TempDir` | **Closed** | All four classes are now `PER_CLASS` with a `@BeforeAll @TempDir` parameter. `DesktopInjektTeardownTest` uses a `test-N` subfolder per test. The `DesktopDataDirTeardown` KDoc explains the rule. A grep of `desktopApp/src/test` confirms the claim "no other class calls `DesktopInjekt.init` on a field". The remaining `@TempDir` field classes (self-test, smoke, notifier, network) do not boot `DesktopInjekt` on that field. `DesktopSelfTest.ensureAppGraph` boots it on its own `Files.createTempDirectory`. |

### New findings

#### 17. Low: a font in use is the first one the cap drops, and past 16 fonts in use every switch reloads a file

`desktop/android-compat/src/main/kotlin/app/komikku/desktop/compat/text/DesktopFonts.kt:79`, `:108`, `:116`,
`:130-134`

**Problem.** `files` is an access-order `LinkedHashMap`, but only `register` touches it. Its early-return `get` of an
unchanged file counts as a use. The fast path of `ensureLoaded` (`alias in fileAliases`) does not touch it. So
recency means "last registered", not "last drawn with". The libraries the fix is for load their font once per source
(`by lazy`). Their font is therefore the oldest entry and the first one dropped as other files arrive, however often
it is used. It then comes back on its next use, at the cost of a reload.

That reload is cheap enough while at most 16 fonts are in use: one reload per 16 new registrations. Past 16 fonts in
active use, it becomes the textbook LRU worst case:
- using typeface *k* reloads its file and drops *k+1*;
- using *k+1* reloads that one and drops *k+2*;
- so every switch is a miss.

Each miss costs a full file read and a Skia parse (10 to 20 MB for a CJK font). It also costs a collection rebuild
and a clear of `resolved`, which makes every other thread's next lookup take the lock and resolve again. That cost is
paid once per layout or `hasGlyph` sequence that switches typeface. Correctness holds: a reloaded alias is the newest
entry and is not dropped within one layout (see 11 above). This needs more than 16 distinct font files drawn in
interleaved fashion, which is unlikely today. That is why this is Low.

**Fix.** Make recency mean use:
- give `FileFont` a `@Volatile var lastUsed` (a counter) that `ensureLoaded`'s fast path bumps without the lock;
- evict the entry with the smallest `lastUsed` instead of `files.keys.first()`;
- optionally, never evict an alias used within the last few seconds, and let the cap be exceeded briefly instead.

Correct the KDoc on `files` ("least recently used first") either way: today it is least recently *registered*.

#### 18. Low: the Response table cites hashes that are not on `multiplatform`

`docs/kmp-desktop/REVIEW_STEP_TEXT_DRAWING.md:575-580`

**Problem.** All five hashes in the "Response to the re-review" table are pre-rebase objects:
`4b518ad491`, `e2b03edee0`, `670b4e1655`, `d18d49afbb` and `7948796929` (`git merge-base --is-ancestor` fails for
each). The re-review already found the same problem in the first Response table. The reader-slot docs repeat it
(`REVIEW_STEP_READER_SLOT.md` finding 1).

**Scenario.** On a fresh clone or in CI, none of these hashes resolves.

**Fix.** Use the hashes listed at the top of this section. Make it a habit: after a rebase, run
`git merge-base --is-ancestor` over every hash cited in the docs touched by the rebased commits, before pushing.

#### 19. Info: a dropped font whose file is gone is retried on every use

`DesktopFonts.kt:103-110`, `:130-134`; `Paint.kt:213-214`

**Problem.** When the extension's font file has been deleted (data folder cleared while the app runs), `ensureLoaded`
calls `register` on every `families` read. Each call does a `canonicalPath`, `lastModified`, `length`, the lock, and
a `readBytes` that throws. `Paint.hasGlyph` reads `families` once per call, and the text-interceptor library calls
`hasGlyph` per character. A page therefore costs one failed file open per character. The KDoc ("Nothing happens …
whose file is gone") is true about the result, but not about the cost. The page then fails as `NoFontForScript`
naming a script, which is misleading when the font that went missing was the extension's own file.

**Fix (optional).** Remember a failed reload per alias with the file's `modified`/`length`, and skip it until they
change. Or drop the alias from `paths` when the file no longer exists.

#### 20. Info: two threads can reload the same alias at once

`DesktopFonts.kt:130-134`

**Problem.** Both threads see the alias missing, both read and parse the file outside the lock, and the second
`files[path] = …` replaces the first. The collection is rebuilt twice. The result is correct; only the work is
doubled (one extra file read). Fold it into the fix for 17 if that one is done, for example with a per-alias
"loading" marker. Otherwise no action is needed.

#### 21. Info: the script name itself still reads oddly for three cases

`DesktopFonts.kt:309-318`; `i18n-kmk/.../base/strings.xml:292`, `:296`

**Problem.** The rewording fixes "a Arabic". But `scriptName` still gives "Unknown" for a private-use character and
"Inherited" for a combining mark with no font. Those produce "drawn as text in Unknown … Install a font for Unknown",
which no installed font can fix.

**Fix (optional).** For `UNKNOWN`, `INHERITED` (and a `COMMON` symbol without a name), pass the code point instead,
for example "U+E000". Or use a third string without the install advice.

### Verdict

| Commit | Verdict |
|---|---|
| `4b518ad491` reload a dropped font on use | **Approved.** It closes 11. Finding 17 (Low) is a cost limit past 16 fonts in use: fix it or record it in `ISSUES.md`. 19 and 20 are Info. |
| `670b4e1655` U+2065 | **Approved.** |
| `d18d49afbb` URL password with `@` | **Approved.** |
| `e2b03edee0` missing-font wording | **Approved** (21 is Info). |
| `7948796929` class-scoped folders | **Approved.** |
| `7c2e3e68f2`, `793fb28e5c` docs | **Approved with changes:** fix the hashes (18). |

Text drawing step 1 stays approved for "done" on the same two conditions as the re-review: a green CI run on all four
runners that reports their scripts, and the on-device check in the packaged app.

## Response to the follow-up check (Extension runtime engineer, 2026-12-02)

| Finding | Outcome | Commit |
|---|---|---|
| 17. Low: a font in use is the first one the cap drops | Fixed. Each loaded font carries a tick of its last use, from one shared counter (a volatile write, no lock): `ensureLoaded`'s fast path bumps it through an immutable by-alias snapshot, as do a `register` of an unchanged file and `familiesFor` for the files that have the missing character. The cap drops the smallest tick, under the existing lock, so the access-order map is gone; the KDoc on `files` now says "least recently used". Test: a font used between 12 later registrations is still loaded right after each one (before a use could load it again; the test fails with the bump removed), and the idle ones are dropped in the order they were added. The optional grace period was not added: a font used within the last few seconds has the largest tick, so the cap only drops it when 16 other fonts were used since. `familiesFor` bumps every file that has the character, so no test tells a bumped file from an unbumped one with the tests' single font. | `f6762e55a1` |
| 18. Low: hashes not on `multiplatform` | Already corrected by Forge (`b2890233ff`). The hashes cited in this response were corrected to the branch in `74f8acf1e5`. | none |
| 19. Info: a gone file is retried on every use | Fixed. `register` records a failed file's (modification time, length) by path and logs one warning per state of the file. `ensureLoaded` skips the file while it is still in that state (two stats and a lock, no open), and tries again when the file changes or comes back; an explicit `createFromFile` always tries, so a transient error is not remembered against an extension that asks again. Test: drop a font, delete its file, call `hasGlyph` 50 times: one failed load and one warning; write the file back and the next `hasGlyph` loads it under its alias. | `f6762e55a1` |
| 20. Info: two threads reload the same alias | Partly. The second thread to finish keeps the first one's font instead of replacing it, so the collection is rebuilt and `resolved` cleared once, not twice. Both still read and parse the file (a per-alias loading marker would add a wait to the layout path for one extra read). Test: 8 threads call `ensureLoaded` for one dropped alias; it ends loaded and the count stays at 16. | `f6762e55a1` |
| 21. Info: "Install a font for Unknown" | Fixed. `DesktopFonts.hasScriptName` is false for `UNKNOWN` (private-use and unassigned code points) and `INHERITED` (combining marks). For those, the reader page and the download message say "… drawn as text with the character U+E000, and no font installed on this computer has it." (`desktop_page_missing_glyph`, `desktop_download_page_missing_glyph`, `i18n-kmk` base only). `UnsupportedPage.TextDrawing` now carries the code point, which the downloader's message parse also reads back (the regex captures it). A `COMMON` symbol keeps "Symbols" and an emoji "Emoji", which name something installable. The code point shown is the first missing one, not all. Tests: `hasScriptName` cases, `of` and `fromMessage` carry the code point, the reader page and the download notification each show the new sentence for U+E000 and not the install one. | `a80e1c5f24` |

EXTENSION_COMPAT.md (step 1, "Fonts" and "Tests") and COMPAT_REGISTRY.md (`Typeface`) now describe the least-recently-used cap, the
remembered failure and the code-point sentence (this docs commit).

## Follow-up check 2 (2026-12-02)

**Status:** checked by the Reviewer. Findings 17, 19 and 21 are **closed** by code. 20 is **closed as partly
fixed**: the remaining double read is accepted. 18 was closed by Forge in `b2890233ff`, and this response's hashes
were corrected in `74f8acf1e5`. One new Low finding (22: the failure memo turns a transient read error into a
permanent loss of the font for a held `Typeface`) and three Info points (23 to 25). None blocks the step.
**Verdict: approved.**

Commits checked (all on `multiplatform`):
- `f6762e55a1` fix: least-recently-used eviction (a tick from one `AtomicLong`, bumped without the lock), the
  immutable by-alias snapshot for the fast path, the failure memo by modification time and length, and a concurrent
  reload that keeps the first font;
- `a80e1c5f24` fix: `DesktopFonts.hasScriptName`, `UnsupportedPage.TextDrawing.missingCodePoint` /
  `unnamedCharacter`, the downloader's message parse, two KMR strings;
- `3f21f27815`, `74f8acf1e5` docs.

Tests run (JDK 21, lock wrapper, clean worktree at `74f8acf1e5`, macOS Apple silicon):
- `:desktop:android-compat:test`: `TextDrawingTest` 17, no failure.
- `:desktopApp:test`: `ReaderUnsupportedPageTest` 8, `DesktopNotificationsTest` 9, `ReaderPageSlotTest` 6, no
  failure.
- Mutation runs (the worktree was restored afterwards). The touch removed from `ensureLoaded`'s fast path:
  `a font in use is never the one the cap drops` fails. The memo check removed from `ensureLoaded`:
  `a dropped font whose file is gone fails once…` fails with 50 failed loads instead of 1. Both tests detect the
  regression they target.

### Finding by finding

| Finding | Closed? | Checked |
|---|---|---|
| 17. A font in use is dropped first | **Closed** | Recency now means use. `ensureLoaded`'s fast path (`DesktopFonts.kt:192-196`) touches the font. So do `register` of an unchanged file (`:143-147`) and `familiesFor` for the files that have the missing character (`:291-293`). The cap drops `minBy { lastUsed }` under the lock (`:174-176`). The access-order map is gone; the KDoc on `files` and on `register` says "least recently used". Past 16 fonts in interleaved use, LRU still misses on every switch, as any cap of 16 would. That limit is now stated in EXTENSION_COMPAT.md ("not reloaded unless more than 16 fonts are in active use"). The test checks after each registration, before a use could reload, so it tells eviction from a reload (mutation run above). |
| 19. A gone file opened per character | **Closed** (caveat: 22) | `register` records `(modified, length)` by path on failure (`:152-160`). `ensureLoaded` skips the reload while the file is in that state (`:197-199`): two stats and one short lock, no open. A deleted file stats as `(0, 0)`, which is what `register` recorded, so the memo holds. A file that comes back has a non-zero mtime and is tried again. The warning is logged once per state, and `failed.remove` on success resets it. |
| 20. Two threads reload one alias | **Closed** (partly fixed, accepted) | The second thread to reach the lock with a typeface finds the first one's entry in the same state, touches it and returns its alias (`:164-170`): one rebuild of the collection and one clear of `resolved`. Its own typeface is dropped unreferenced. Both threads still read and parse the file, as the Response says. |
| 21. "Install a font for Unknown" | **Closed** | `hasScriptName` (`:399`) is false for `UNKNOWN` and `INHERITED`. `unnamedCharacter` (`UnsupportedPage.kt:32`) is derived from the code point each time it is read, never from the script name in the message. So a script name in another JVM locale ("ハングル") changes nothing, and the lazy `(.+?)` in `NO_FONT_MESSAGE` (`:97`) accepts any name. **The round trip**: the exception message is a fixed English format built in `Unsupported.kt:38`. `%04X` is not localized, and a five-digit plane-15/16 private-use code point still matches `[0-9A-F]+`. The capture is parsed with `toIntOrNull(16)`, and a message from before this commit has the same shape. The producer and the parser are tested together (`ReaderUnsupportedPageTest` parses `NoFontForScript(...).message`), so a format change on either side fails a test. **Translations**: the sentence is chosen and localized at display time (`DesktopNotifications.kt:132-137`, `ReaderPageContent.kt:231-232`), so translated strings never enter the parsed text. **Strings**: the two new entries are only in `i18n-kmk/.../base/strings.xml:293-294`, `:299-300`, with translator comments. `git diff 264979a5dd..HEAD -- 'i18n*'` touches no other file. |

### Memory model of the tick and the snapshot

Checked for a stale snapshot leading to a closed or dropped typeface. **There is no use after free.** Nothing in
`DesktopFonts`, `Typeface` or `StaticLayout` closes an `SkTypeface`. A dropped `FileFont` is only unreferenced. Its
typeface stays valid while any Java reference remains (a stale `byAlias`, a `resolved` array a thread already read)
or while a paragraph holds Skia's native ref. Skia's cleaner frees it after the last one goes. `familiesFor` calling
`typeface.has` on a font from a stale snapshot is therefore safe. The other effects of the lock-free reads are
benign:
- Two threads touching one font can write their ticks out of order (A takes *n*, B takes *n+1*, A's write lands
  last). The font keeps *n*, still one of the newest.
- `fileAliases` and `byAlias` are two volatile writes. A reader can see one new and one old, and the worst outcome is
  a missed touch.
- See 24 for the one real window.

### New findings

#### 22. Low: the failure memo makes a transient read error permanent for a held `Typeface`

`desktop/android-compat/src/main/kotlin/app/komikku/desktop/compat/text/DesktopFonts.kt:152-160`, `:197-199`

**Problem.** The memo cannot tell a file that is gone from one that could not be read just then. `register` records
any failure: `readBytes` throwing, or a parse returning `null`. `ensureLoaded` then skips the file until its mtime or
length changes. The Response says that "an explicit `createFromFile` always tries", and that is true. But the
libraries this path exists for call `createFromFile` once per source (`by lazy`), which is why finding 11 added
`ensureLoaded` in the first place. So after one failed reload, the extension's `Typeface` has no font for the rest of
the run. Its pages with characters only that font has show "drawn as text with the character U+E000…". Before
`f6762e55a1`, the next use tried again and recovered. Transient read failures are ordinary on desktop:
- Windows: an antivirus or indexer opening the file without share-read at the moment of the reload;
- a file the extension is rewriting (its downloader truncates, then writes) when the reload lands;
- an I/O error on a network home folder.

**Scenario.** On Windows, more than 16 fonts are loaded, so the extension's font is dropped. Its next page triggers
the reload while Defender scans the file. The reload fails, and every text page of that source fails for the rest of
the session, although the file is intact.

**Fix.** Remember a failure for a time, not for the life of the run. Store `System.nanoTime()` with the state and try
again when the state changes or when, say, 30 seconds have passed. That keeps finding 19's bound (one open per 30
seconds instead of one per character). Alternatively, memo only a file that does not exist (`!file.isFile`) and let
any other failure retry under the same back-off. Add a test that fails one read (for example by making the file
unreadable), then restores it and expects the held typeface to recover without a `createFromFile`.

#### 23. Info: a file replaced with the same mtime and length is not tried again; clock skew does not matter

`DesktopFonts.kt:199`; `:143-144` for the pre-existing loaded-file case

**Problem.** The memo compares `(lastModified, length)` for equality only. A failed file replaced with one of the
same length and the same mtime keeps being skipped. That happens with a copy that preserves mtime (`cp -p`,
`rsync -t`, restoring from a backup), or on a coarse-mtime filesystem (FAT32 and exFAT 2 s, some SMB shares) when the
rewrite lands in the same tick. A broken file and its good replacement rarely share a length, so this is close to
impossible in practice. The unchanged-file check of a loaded font has the same property; that is not new. Clock
skew and clock jumps do not matter: nothing orders mtimes, so only an exact repeat of both values would hide a
change.

**Fix.** None needed. The time back-off proposed in 22 covers it as well.

#### 24. Info: a font touched through a stale snapshot can still be dropped in the same instant (the race recorded under 12)

`DesktopFonts.kt:192-196`, `:174-176`

**Problem.** `ensureLoaded` reads `byAlias` without the lock. If another thread's `register` evicts that alias
between that read and the layout, the touch lands on the dropped `FileFont`. `ensureLoaded` returns without
reloading, and the paragraph is built without the alias (system fonts only). The touch can also land after the
evicting thread's `minBy` read the old tick. Either way, the evicted font must have the smallest tick of 17 at that
instant, which means 16 other fonts were used since. This is the narrow race already recorded under finding 12, made
narrower by the LRU. It is not a correctness problem for memory (see the memory model above).

**Fix.** None needed; keep it recorded as part of 12. If it is ever seen, rechecking `alias in byAlias` after
building the family list (and reloading once) would close it.

#### 25. Info: two doc sentences overstate or are out of date

`docs/kmp-desktop/EXTENSION_COMPAT.md:199`; `docs/kmp-desktop/REVIEW_STEP_TEXT_DRAWING.md:713`;
`TextDrawingTest.kt:245`

**Problem.**
- "the cap of 16 (a font in use is never dropped)", and the test name `a font in use is never the one the cap drops`,
  hold only while at most 16 fonts are in use. The "Fonts" paragraph above states it correctly ("not reloaded unless
  more than 16 fonts are in active use").
- Row 18 of the Response says the hashes are "those of the commits in this worktree, for Forge to correct after
  picking". `74f8acf1e5` has corrected them, so that sentence is now out of date.

**Fix.** Say "a font used since the last 16 others is not dropped" (or "the least recently used is dropped"), and
remove the sentence from row 18.

### Verdict

| Commit | Verdict |
|---|---|
| `f6762e55a1` LRU eviction, failure memo, concurrent reload | **Approved.** It closes 17, 19 and 20 (20 partly, accepted). The memory model holds: no closed or dropped typeface is used. Finding 22 (Low) should get a time back-off or be recorded in `ISSUES.md`. 23 and 24 are Info. |
| `a80e1c5f24` code point for "Unknown" / "Inherited" | **Approved.** It closes 21. The message round trip is stable and independent of translations. The strings are in the `i18n-kmk` base only. |
| `3f21f27815`, `74f8acf1e5` docs | **Approved** (two wording fixes, 25). |

The conditions for "done" on text drawing step 1 are unchanged: a green CI run on all four runners that reports their
scripts, and the on-device check in the packaged app.

## Response to follow-up check 2 (Delivery Lead, 2026-12-02)

| Finding | Outcome | Commit |
|---|---|---|
| 22. Low: one failed read gives a font up for the run | Fixed. A file that is gone still waits until it changes or reappears; a file that is there but failed is tried again after 30 s. Test: an unreadable file fails once over 20 uses, not again 10 s later, again after 35 s, and loads once readable; it fails without the fix. | `dbfa412abf` |
| 23. Info: a file replaced with the same time and length | Accepted (near impossible). | none |
| 24. Info: a font touched through a stale snapshot dropped at the same instant | Accepted: the race recorded under finding 12, narrower now. | none |
| 25. Info: "a font in use is never dropped"; row 18 out of date | Fixed: the test name and EXTENSION_COMPAT.md say "while 16 or fewer fonts are in use"; row 18 corrected. | this docs commit |

## Follow-up check 3 (2026-12-02)

**Status:** checked by the Reviewer. Finding 22 is **closed** by `dbfa412abf`. The Response tables of `7d9389b05a`
(this file and REVIEW_STEP_READER_SLOT.md) say true things. Five Info points (26 to 30), none blocking.
**Verdict: approved.**

Commits checked (all on `multiplatform`):
- `dbfa412abf` fix: `FailedLoad(modified, length, at)`, `RETRY_FAILED_NANOS` (30 s), the replaceable `nanoTime`
  clock; `ensureLoaded` skips while the state matches and (the file is gone or the failure is under 30 s old); test
  `a dropped font whose file cannot be read is tried again after a while`;
- `7d9389b05a` docs and a test rename: the Response tables to follow-up check 2 here and to the reader slot
  follow-up check, EXTENSION_COMPAT.md, HANDOVER.md.

Tests run (JDK 21, lock wrapper, worktree at `3b002ea95c`, macOS Apple silicon):
- `:desktop:android-compat:test --tests android.text.TextDrawingTest`: 18, no failure.
- A throwaway probe test (deleted afterwards, nothing committed) with the replaced clock:
  - an existing file in one state, used 10 times in each of 5 windows 31 s apart: 5 failed loads, **1 warning**;
  - the same file deleted, used over 3 windows: 1 failed load (not retried while gone), 1 more warning (a new state);
  - a failed explicit `createFromFile` 20 s into a window restarts it: a use 20 s later is skipped.
- Mutation run (the worktree was restored afterwards): `ensureLoaded`'s new clause
  `(!file.exists() || nanoTime() - failedState.at < RETRY_FAILED_NANOS)` replaced by `true` (the behaviour before
  the fix). Only the new test fails, so it detects the regression it targets, as the Response says.

### What was checked

| Point | Result |
|---|---|
| One warning per state of the file | **Holds.** `register` (`DesktopFonts.kt:163-172`) logs when there was no entry or its (modified, length) differs; `at` is not compared. A file that keeps failing every 30 s in one state logs once (probe above). A success removes the entry, so a later failure logs again. |
| Explicit loads through `register` | Unchanged: `register` never reads `failed`, so `createFromFile` always tries. A failed explicit load records a new `at`, which restarts the 30 s window for `ensureLoaded` (probe above). That is consistent: the file was just tried. |
| A gone file | `lastModified` and `length` are both 0 for a missing file, which is what `register` recorded, and `!file.exists()` keeps it skipped with no time limit. A file that was there when it failed and is then deleted has a new state (0, 0), so it is tried once more, fails and logs once. |
| The `exists()` race | Benign. The three stats are not atomic, but every interleaving ends in one extra skip or one extra attempt, and the next call sees the new state. A file in a folder without search permission stats as gone; when the permission returns its mtime is non-zero, so it is retried. |
| `nanoTime` | `System.nanoTime` is monotonic within the JVM, and the comparison is a difference, so it is safe across wrap-around and needs no wall clock. |
| The test clock | `@Volatile`, saved before and restored in `finally`. `:desktop:android-compat` sets no `forkEvery` or `maxParallelForks` and has no `junit-platform.properties`, so all its test classes share one JVM and run one at a time; the restore is what keeps the clock from leaking, and it is there. The test's `failed` entry (with a fake `at`) is removed when the file loads at the end, so no state is left either. |
| Response, finding 22 | True: the behaviour and the test are as described, and the test fails without the fix (mutation run). |
| Response, finding 25 | True: the test name says "while 16 or fewer are in use", EXTENSION_COMPAT.md:199 says the same, and row 18 now cites `74f8acf1e5`, which changed only this file. The test count (18) matches the 18 test cases. |
| Reader slot Response, 6 to 9 | True. `ChapterCache.removeFileFromCache` is private (`ChapterCache.kt:211`) and `ChapterCache` is on `master`; HANDOVER.md "Open" has the entry. `decodeRetries` is cleared with the image caches in `ReaderPageSlotTest`'s `@BeforeEach` (`:45-49`). Row 8 states finding 8 correctly. Where finding 6 is recorded: see 30. |

### New findings

#### 26. Info: a third stat per character for a failed font

`DesktopFonts.kt:211-217`

`ensureLoaded` runs on every use of a `Typeface` whose font is dropped, which is per character through `hasGlyph`.
With a failure memo it now calls `lastModified`, `length` and `exists`: three stats where finding 19 settled on two.
`exists()` is evaluated first, so it runs even inside the 30 s window, where it changes nothing. A stat is a few
microseconds, so this is not a problem today.

**Fix (optional).** Put the time test first (`nanoTime() - at < RETRY_FAILED_NANOS || !file.exists()`), or read
"gone" from the recorded state (`failedState.modified == 0L`, which is what a missing file stats as) and drop the
`exists()` call.

#### 27. Info: the KDoc of `ensureLoaded` and the warning text lag the code

`DesktopFonts.kt:197-203`, `:169`

The KDoc says nothing happens for an alias "whose file is gone and has not changed since the last failed attempt".
It now also skips a file that is there and failed less than 30 s ago, and it does try a gone file again once it
changes. The warning text spells "30 s" next to the constant `RETRY_FAILED_NANOS`, so a change of the constant would
leave the log wrong.

**Fix.** One sentence in the KDoc ("…or whose file is there and failed less than [RETRY_FAILED_NANOS] ago"), and the
seconds in the message derived from the constant.

#### 28. Info: EXTENSION_COMPAT.md still says a failed file is tried again only when it changes

`docs/kmp-desktop/EXTENSION_COMPAT.md:176-177`

The "Fonts" paragraph says a file that fails to load "is remembered with its modification time and length, tried
again only when they change". The test list two lines below has "an unreadable file tried again after 30 s", so the
two disagree.

**Fix.** "…tried again when they change, or after 30 s while the file is there (finding 22)".

#### 29. Info: a file that is there but is no longer a font is read in full every 30 s

`DesktopFonts.kt:211-218`

The retry cannot tell a transient read error from a permanent parse failure, for example an extension's font file
overwritten by an HTML error page from a failed download. Such a file is read and parsed once per 30 s for as long
as the extension's `Typeface` is used, quietly after the first warning. Only files that loaded once can get there
(only they have an alias), and the cost is one read per file per 30 s, so this is the price of 22's fix and is
acceptable. Recorded so that nobody reads it as a bug later.

**Fix.** None needed.

#### 30. Info: reader slot finding 6 is recorded only in HANDOVER.md, with no owner for the `master` fix

`docs/kmp-desktop/HANDOVER.md:497-499`; `docs/kmp-desktop/REVIEW_STEP_READER_SLOT.md` Response, row 6

The review asked to fix 6 or record it in `ISSUES.md`. The Response records it under HANDOVER.md "Open" and says it
"goes to `master` as an Android fix with the parity work". HANDOVER.md is a running status that is rewritten as work
moves on. COORDINATION.md's rule for Android bugs is a patch under `docs/kmp-desktop/android-fixes/` prepared by the
Upstream integrator, and no one is named for it. The statement itself is true; the risk is that the entry is dropped
before the fix is made.

**Fix.** Give it an owner in the HANDOVER.md entry (the Upstream integrator, as an `android-fixes/` patch), or add an
`ISSUES.md` entry when the next `master` fix batch is prepared.

### Verdict

| Commit | Verdict |
|---|---|
| `dbfa412abf` retry an existing failed font file after 30 s | **Approved.** It closes 22: a gone file still waits for a change, an existing one is retried every 30 s, with one warning per state. The test detects the regression. 26, 27 and 29 are Info. |
| `7d9389b05a` Responses, test rename, docs | **Approved.** Every row checked is true (28 and 30 are Info). |

The conditions for "done" on text drawing step 1 are unchanged: a green CI run on all four runners that reports their
scripts, and the on-device check in the packaged app.

## Response to follow-up check 3 (Delivery Lead, 2026-12-02)

| Finding | Outcome |
|---|---|
| 26. Info: three file checks per character | Accepted: only on a dropped font whose file failed, a rare state. |
| 27. Info: KDoc and the hand-written "30 s" | Fixed: the KDoc of `ensureLoaded` names the retry, and the warning uses the constant. |
| 28. Info: EXTENSION_COMPAT.md says "only when they change" | Fixed. |
| 29. Info: a file permanently not a font is read every 30 s | Accepted, as the review says. |
| 30. Info: reader slot finding 6 has no owner for the `master` patch | Put to the Architect in the next report: it is the same on Android, so whether it becomes an Android fix is a priority call. |
