Status: Extension runtime engineer — done: path traversal, converter, image formats (REVIEW_M3 findings 3, 2, 4); compat layer policy (registry, `UnsupportedOnDesktop`, per-extension data folders, the Extensions tab's unsupported state); catalogue measurement (1,725 Keiyoushi extensions, three levels); `Collator`, `Spannable`, `SpannableString`; the `android.graphics` group, `ColorMatrix` and `RuleBasedCollator` (ANSWER 016, REVIEW_GRAPHICS fixes); the text classes (INSTRUCTION 021, F2); HTTP logging with credential redaction and the Magazine Pocket diagnosis (F3, ANSWER 023, REVIEW_STEP_TEXT_CLASSES fixes); real text drawing step 1, the text pages (ANSWER 023; seen headless), with the fixes of REVIEW_STEP_TEXT_DRAWING.md (findings 1 to 10, CI run 46802077128's Linux and Windows failures) — left: the on-device check of the graphics group, of Webtoons.com and of step 1 in the packaged app (an author's note on Webtoons.com, an xkcd alt text); step 2 (speech-bubble overlays and captions) once step 1 is seen

# Desktop extension compatibility

What APK extensions need from the desktop host, measured over the Keiyoushi catalogue, and the work on
`:desktop:extension-runtime` / `:desktop:android-compat` that follows ATLAS_INSTRUCTIONS.md ANSWER 010 and
REVIEW_M3.md. Owner: Extension runtime engineer.

## Review findings (REVIEW_M3.md)

Each fix was test-first: the new test was run against the unfixed code and failed there.

- **Finding 3, path traversal (`e702c27`).** A package name from an APK manifest (or a store's index) is accepted
  only with Android's grammar, two or more dotted ASCII Java identifiers (`ExtensionPaths.isValidPackageName`);
  `ExtensionPackage.from` rejects anything else ("'…' is not a valid package name"). Every file the manager builds
  from a package name (the installed APK, its `.tmp`, the APK on trust and on uninstall) comes from
  `ExtensionPaths.packageFile`, which also resolves the path (symbolic links included) and refuses one that is not
  directly in its folder. An install from a store refuses an invalid index package name before downloading. Tests:
  `ExtensionPackageTest` (`../`, absolute, Windows separators and drive letters, `\\server\share`, empty segments,
  non-ASCII, NUL, spaces), `ExtensionPathsTest` (the same names, a symbolic link pointing outside),
  `DesktopExtensionManagerTest` (an APK with package `../../evil` is not installed and leaves the file two levels up
  alone; `uninstall` of `../../evil`, an absolute path and `..\..\evil` deletes nothing). Unfixed: the manifest name
  was `Valid` and `uninstall("../../evil")` deleted `<dataDir>/evil.apk`.
- **Finding 2, converter (`f535381`).** The receiver of an inlined constructor call now carries whether it is the
  constructor's own `this`; only that one's `super(…)` call is left alone, so a `new C` built inside `C`'s
  constructor is re-targeted like any other. Converted-jar cache version 3 (jars converted before are converted
  again). Test: `DexPipelineTest` (`Node extends Base`, whose constructor stores a `new Node` built by `Base.<init>`,
  dexed with dx): unfixed, `Node` failed with `VerifyError: Bad type on operand stack`; fixed, it verifies, and
  `new Node(5)` has a `Node` child.
- **Finding 4, image formats (`96f9312`).** The single source of truth is `SkiaPageDecoder.DECODED` in `:app-shared`
  (every type the desktop `ImageUtil` detects except `SkiaPageDecoder.UNSUPPORTED`, which the reader and the cover
  decoder already use to name AVIF / JPEG XL / HEIF failures). `eu.kanade.tachiyomi.AppInfo` is no longer borrowed
  from `master`: the desktop has its own copy in `app-shared/src/desktopMain` (header names `master`'s file and commit
  `d126f27`), whose `getSupportedImageMimeTypes()` returns `image/gif`, `image/jpeg`, `image/png`, `image/webp`.
  `master`'s file is unchanged. Test: `ExtensionHostApiTest` (unfixed: also `image/avif`, `image/heif`, `image/jxl`).

## Compat layer policy (ANSWER 010, design point 1)

- **Registry** (`023f633`): [`desktop/android-compat/COMPAT_REGISTRY.md`](../../desktop/android-compat/COMPAT_REGISTRY.md)
  lists every class of the layer with its kind (*type only*, *no-op*, *real behaviour*), how many Keiyoushi
  extensions reference it (the measurement below) and what it does on desktop. `CompatRegistryTest` reads the
  layer's jar: it fails for a public class missing from the registry, for an entry that is not a class of the layer
  and for any other kind. Activity lifecycle callbacks registered at start-up are *no-op* by design (accepted, kept,
  never invoked: there are no activities on desktop).
- **`UnsupportedOnDesktop`** (`187503f`): `UnsupportedOnDesktop(className, member)` replaces the generic exceptions of
  members that cannot work on desktop and would mislead if they did nothing: `Looper.prepare` / `prepareMainLooper` /
  `loop`, `Toast` and `Preference` with Android resource ids, `UniFile.fromResource`.
- **Unsupported state** (`ca17cea`): when creating an extension's sources throws `UnsupportedOnDesktop`, the
  extension manager keeps the extension installed and lists it in the Extensions tab under "Unsupported on desktop",
  with "needs <class>.<member>" and an uninstall button (strings in `i18n-kmk`, `KMR`). Tests:
  `DesktopExtensionManagerTest`, `ExtensionsUiTest`.
- **Per-extension data folders** (`187503f`): each extension class loader names its folder
  `extensions-data/<package>/`; `Context.dataDir`, `filesDir`, `cacheDir`, `getDir`, `getDatabasePath`,
  `ApplicationInfo.dataDir`, `Environment.getDataDirectory()` and `ContextCompat`'s folders resolve to it when the
  caller is extension code (found on the call stack), and to the app's folders for the app itself. Shared preferences
  stay in the app's store (the source settings screen shares them with the extension). Tests:
  `ExtensionDataFoldersTest`, `DexPipelineTest`.
- **New classes** (`470daf5`): `android.icu.text.Collator` on `java.text.Collator` (*real behaviour*, named in
  ANSWER 010), `android.text.Spannable` (*type only*) and `android.text.SpannableString` (plain text, spans dropped;
  `SpannableStringBuilder` now implements `Spannable` too). Tests: `CollatorTest`, `SpannableTest`. 23 extensions
  reference `SpannableString` and 2 `Collator` somewhere in their code. Checked again on this tree with the four
  affected APKs: `mehgazone` (needed `Spannable`) and `projectsuki` (uses `Collator`) create their sources;
  `aquellosquetraducen` now stops at `android.icu.text.RuleBasedCollator` (below); `tenkaiscan` still needs
  `android.graphics.ColorMatrix`. Sources created: 1,699 of 1,701.
- **`android.icu.text.RuleBasedCollator`** (approved in ANSWER 016, added in `9b5c9d811c`, numeric order fixed after
  REVIEW_GRAPHICS 7.1): `aquellosquetraducen` builds its sort order with `(Collator.getInstance(locale) as
  RuleBasedCollator)`, `setStrength`, `setNumericCollation(true)` and `freeze()`, and now creates its source;
  `projectsuki` references it too, in code its sources do not reach (it still needs ICU's `StringSearch`,
  `BreakIterator` and `Normalizer2`). See "`android.graphics`" below for its behaviour.

## Three levels per extension (INSTRUCTION 021)

"Creates its sources" was the wrong bar twice: Webtoons.com created its sources and still failed as a whole when its
HTTP client was built (MAC_ON_DEVICE_PASS.md F2). The link check now has a third level, `--build-clients` (also in
`--all-checks`, BUILDING.md "Extension link check"): once the sources are created, the `client` of every `HttpSource`
is built, on the same thread and timeout, without making a request.

Measured on 2 December 2026 over every APK of Keiyoushi's index at commit `190002b2bc` of the `repo` branch (1,725
APKs), with `--all-checks` on the desktop app's class path after the text classes below were added:

| Level | Extensions |
|---|---:|
| Converts (dex2jar, every method translated) | 1725 of 1725 |
| Creates its sources | 1724 of 1725 |
| Builds the HTTP client of every source | 1720 of 1725 |

- Sources not created (1): `en.comix` (`android.webkit.WebView`, new in its current version).
- Client not built (4): `all.projectsuki` (`android.icu.text.SearchIterator`, no ICU on desktop), `ar.procomic`
  (`dalvik.system.DexClassLoader`: it loads code at run time), `en.reimanga` and `pt.xxxyaoi`
  (`android.webkit.WebView`).
- "Builds its client" is still not "works": a page interceptor, a WebView login or a site that refuses the request
  fails later, at browse or page time. The next bar is a real browse, which needs the network and stays on-device.

The scheduled breadth job does not run these levels yet: it needs `--create-sources --build-clients` in
`build_desktop.yml` (Test and release engineer's file; change handed to Forge). Its summary script
(`.github/scripts/desktop_extension_breadth.py`) already reports the three levels when the report has them.

**The breadth job's exit 1 in run 46704832481.** The link check itself was fine ("1725 APKs … checked, 0 failed"):
the step then ran `desktop_extension_breadth.py … "$INDEX_COMMIT"` under `set -u`, but `INDEX_COMMIT` was only written
to `$GITHUB_ENV`, which takes effect in later steps, so bash stopped at "INDEX_COMMIT: unbound variable" before the
summary was written. A script bug, not a finding or a threshold; the fix (use the step's own `$commit`) is in the same
workflow change.

## Text classes (INSTRUCTION 021, F2)

Keiyoushi's text-interceptor library draws text-only pages (author's notes, alt text, chapter descriptions) as
images; a source adds its interceptor when its HTTP client is built, and loading the interceptor's class needs
`android.text.TextPaint`. Without the text classes, 22 of the 33 extensions that reference them could not build their
client and failed as a whole (14 of the 23 library users, among them Webtoons.com, Tapas, xkcd, SMBC, comicfury,
and 8 others: `dragonballmultiverse`, `manhuarm`, `mangamtl`, `thefarside`, `webtoonlib`, `dm5`, `jisumanhua`,
`zaimanhua`); the other 11 (`booklive`, `cmoa`, … and two speech-bubble overlays) add theirs only when a page needs it.

Added as *type only* (`desktop/android-compat/COMPAT_REGISTRY.md`): `android.text.TextPaint`, `Layout` (with
`Alignment`), `StaticLayout` (with `Builder`), `android.graphics.Typeface`, `Paint.FontMetrics` / `FontMetricsInt`,
and the span bases `android.text.style.CharacterStyle`, `MetricAffectingSpan`, `UpdateAppearance`, `UpdateLayout`.
Scope is what the catalogue references (a scan of the 33 extensions' code, restated in `CatalogueTextMembersTest`
with the JVM descriptors their code names). Constructors and setters store their values: `Paint`'s text size,
alignment, scale, letter spacing and typeface are no longer refused (they were *real behaviour* members throwing
`UnsupportedOnDesktop`), `Typeface.create` / `createFromFile` keep family, style and file, `StaticLayout.Builder`'s
setters return the builder. What measures or draws text throws `UnsupportedOnDesktop`: `StaticLayout`'s constructor and
`Builder.build()` (line breaking measures), `Layout.getHeight` / `getLineCount` / `draw`, `Paint.hasGlyph` /
`measureText` / `getFontMetrics` / `getFontSpacing` / `getTextBounds`, `Canvas.drawText`. The reader shows that as "This
page is drawn as text, which the desktop app does not support yet" (ANSWER 017), and every other page of the source
loads.

**Re-measured** (same run as above): all 33 create their sources and build their clients (headless); browsing and
pages were not measured. Expected: the text pages fail; the four speech-bubble overlays draw on every translated page,
so like `thefarside` they probably fail on most pages, not only on a few text pages. Test: `TextInterceptorShapeTest` restates the library's interceptor
(lazy fallback font, `StaticLayout` per heading and body, PNG response on the host `tachiyomi-lib-textinterceptor`),
builds a client with it, loads a page that is not text through it, and fails a text page with the reader's
drawn-as-text state, without and with a fallback font. Still to see in the packaged app: Webtoons.com browse, open a
title, read a chapter, open an author's-note page and see the unsupported state.

### Real text drawing, step 1: the text pages (ANSWER 023)

Approved in ANSWER 023; built and seen headless, **not yet in the packaged app**. The 23 extensions that draw text-only
pages through Keiyoushi's text-interceptor library (Webtoons.com author's notes, xkcd alt texts, Tapas, SMBC,
comicfury, booklive, cmoa, …) now get a drawn page.

- **Classes** moved from *type only* to *real behaviour* (`COMPAT_REGISTRY.md`): `android.text.StaticLayout` (the
  7-argument constructor the library uses), `android.text.Layout` (`getHeight`, `draw(Canvas)`),
  `android.text.TextPaint`, `android.graphics.Typeface` (resolved through the system's fonts; `createFromFile` reads
  the font into memory, once per file), and in `Paint` (already *real behaviour*) the text style and `hasGlyph`; `Canvas` paints the laid-out
  paragraph. Every member only step 2 needs keeps throwing `UnsupportedOnDesktop`: `StaticLayout.Builder.build`,
  `Layout.getLineCount` / `getLineTop` / `getLineBottom` / `getLineWidth`, `Paint.measureText` / `getFontMetrics` /
  `getFontMetricsInt` / `getFontSpacing` / `getTextBounds`, `Canvas.drawText`. Spans stay dropped (desktop text
  carries none). The library's fallback-font span is set for exactly the characters neither the paint's font nor any
  installed font has (`hasGlyph` counts the installed fonts, as Android's does) but the extension's downloaded font
  has; `StaticLayout` stands in for it: when the text has such a character, the font files extensions loaded join the
  families it is laid out with, after the paint's (`DesktopFonts.familiesFor`; REVIEW_STEP_TEXT_DRAWING.md finding 2).
  Text the system's fonts cover is laid out with them, as on Android. **Known limit** (finding 12): once a paragraph
  has such a character, every font file any extension loaded joins the families of the whole paragraph, ahead of
  Skia's per-character system fallback. So a character a system font would draw is drawn with an extension's font if
  that font has it (Han text on a Linux desktop with Noto CJK, say), and another extension's font can fill the gap. On
  Android the span covers only the missing characters, with that source's font only. The text stays legible and in
  order (ANSWER 023). Matching Android would take a text style with the file's family over only the missing
  characters' ranges. A narrow race: if the cap drops a file between choosing the families and building the
  paragraph, the page is reported as drawn as text; that needs more than 16 font files in use at once.
- **Layout** (`StaticLayout.kt`): Skia's paragraph API (`org.jetbrains.skia.paragraph`, in Skiko) at the width the
  extension asks for; the paint's typeface, size, colour, anti-aliasing and letter spacing; Android's alignment
  (normal is the paragraph's start, so right-aligned for right-to-left text); Android's line spacing (each line
  `(descent - ascent) * spacingMult + spacingAdd`); `includePad` adds the font's top and bottom padding; the
  paragraph's direction is its first strong character's (Android's default heuristic). Line breaks need not match
  Android's: the text fits the width, a word longer than the width is broken, never cut.
- **Fonts** (`DesktopFonts.kt`): the system's, never a bundled one. A family resolves through a fallback chain: the
  platform's families for Android's name (`sans-serif`: Helvetica Neue / Helvetica / Arial on macOS, Segoe UI /
  Arial on Windows, Noto Sans / DejaVu Sans / Liberation Sans on Linux; serif and monospace lists likewise), then the
  system default, then per character any installed font that has the glyph (Skia's font fallback). A font file an
  extension loads (`createFromFile`) is read into memory, so no file stays open or mapped (Windows would not delete
  it), and added under an alias: one entry per canonical path, replaced under the same alias when the file changed,
  at most 16 files, the least recently *used* dropped first (a font is used when its file is loaded again, when its
  `Typeface` is used, and when text falls back to it: each carries a tick of its last use, bumped without the lock) and
  brought back under its alias when loaded again (findings 4 and 17). The libraries load their font once per source and
  keep the `Typeface`, so a `Typeface` whose file the cap dropped loads it again when it is used; that drops the least
  recently used other file (finding 11). A font in use is therefore not reloaded unless more than 16 fonts are in
  active use. A file that fails to load (deleted while the app runs, or not a font) is remembered with its
  modification time and length, tried again when they change (or after 30 s while the file is there, finding 22),
  and logged once per state (finding 19); two threads loading
  the same file at once keep the first one's font, though both read the file (finding 20). Default-ignorable characters (variation selectors, tags, Hangul fillers) need no glyph (finding 6).
  **No font has the glyphs** of some of the text (a last-resort font, macOS's `LastResort` or the Unicode
  Consortium's "Last Resort" fonts, which draw a box naming the block, does not count): the constructor throws
  `NoFontForScript`, an `UnsupportedOnDesktop` carrying the script's name in the user's locale, and the reader shows
  "This page is drawn as text in Hangul, and no font installed on this computer has its letters. Install a font for
  Hangul and restart the app." (findings 5 and 13; fonts are looked up once per run). For a character whose script
  has no name to install a font for (a private-use or unassigned character, "Unknown"; a combining mark, "Inherited")
  the sentence names the code point and gives no advice: "This page is drawn as text with the character U+E000, and
  no font installed on this computer has it." (finding 21; the reader page and the download message).
- **Threads and memory**: fonts are shared read-only; the font collection is shared, and since Skia's collection
  caches typefaces without a lock, building and laying out a paragraph holds its lock (a text page lays out in
  milliseconds; painting does not take it). The typefaces a family list resolves to are cached, so `hasGlyph`, called
  per character, takes the lock only on a miss (finding 8). A paragraph belongs to its layout and is freed by Skia's cleaner with it;
  builders, styles and Skia paints are closed after each call.
- **Tests** (`:desktop:android-compat`, `TextDrawingTest`, 18): known answers on layout properties with a font the
  tests generate (`TestFont`, a test fixture shared with the desktop app's tests: a monospaced box font, 0.5 em per
  character, 1 em per line, with 16 private-use characters no stock system font maps; this repository's own code, no
  font file committed): height grows by one line height per line, line count, Android's spacing, width respected
  and a too-long word broken with every character kept, CJK breaking between ideographs, Hebrew right to left (alone
  and inside a left-to-right line), alignment and include-pad, the inked area of a drawn layout, `NoFontForScript`
  with the script's name, `hasGlyph`, a font file read once per path, replaced when changed and deleted while in use,
  the cap of 16 (a font in use is not dropped while 16 or fewer fonts are in use), a held typeface keeping its font after the cap dropped its file, a vanished file failing once and loading again when it returns, an unreadable file tried again after 30 s, a character only the extension's font has drawn with it, variation selectors, last-resort names, and
  8 threads drawing 200 pages at once while a font file is loaded, each identical to the page drawn alone. `TextLayoutTest` keeps the step-2 members throwing. `TextInterceptorShapeTest` (desktopApp, the library's
  interceptor restated, one case through the app's own client chain): a text page comes back as a PNG 1,000 pixels wide
  (the library's width) with ink on it, without and with the fallback font (the tests' font, so the CJK and Hebrew page
  is drawn whatever fonts the machine has: a Linux runner has no CJK font, finding 1); a longer text gives a taller
  page; a script no font has reaches the drawn-as-text state naming it.
- **`--self-test`** gains "text drawing (Skia paragraph)": Latin and CJK text lays out at a narrow width, and Latin
  text one pixel narrower than its line breaks at its space (line breaking needs Skia's ICU data, which a runtime image
  could lack; finding 7), Latin text (and CJK when a font has it) is drawn
  through `StaticLayout` on a `Canvas` and inks the bitmap, and the detail lists the scripts the machine's fonts can
  draw (Latin, Han, Kana, Hangul, Cyrillic, Arabic, Hebrew, Thai, Devanagari) and those they cannot: the smoke runners'
  reports answer ANSWER 023's "which scripts they can draw". A machine with no font for Latin fails the check.
- **Downloads**: a chapter with a page that still cannot be drawn (a script no font has, a step-2 member) ends in a
  named download error ("A page of this chapter is drawn as text in Hangul, and no font …", or "… which the desktop
  app cannot draw here: <member>") instead of the exception's text (REVIEW_STEP_TEXT_CLASSES.md finding 6). The borrowed downloader still retries the page
  three times first (`master`'s code, unchanged).
- **Step 2 left** (approved to follow once step 1 is seen in the packaged app): `StaticLayout.Builder.build` with its
  setters' values (centre alignment, max lines, break strategy), `Layout.getLineCount` / line metrics,
  `Paint.measureText` / `getFontMetrics` / `getFontSpacing` / `getTextBounds`, stroked text, `Canvas.drawText`, then
  `RectF` / `drawRoundRect` for `rawkumame` and each caption extension checked (`thefarside`, `dm5`, `zaimanhua`,
  `jisumanhua`, `dragonballmultiverse`, `webtoonlib`).
- **On-device checks** (packaged Mac app; none of this was seen outside the tests):
  1. Webtoons.com: a chapter with an author's note. The note page is drawn: legible text, as wide as the page, not
     cut off at the right or the bottom, and no "drawn as text" state.
  2. xkcd: a comic's alt-text page is drawn the same way.
  3. If a CJK (booklive, cmoa) or right-to-left note page is at hand: drawn in the right order, no boxes.
  4. `--self-test`: "text drawing (Skia paragraph)" passes, and its detail lists the scripts the Mac's fonts cover.
  5. Settings → Advanced → Log level shows the description; at Extra, the log file has Kavita's `apiKey`, cookies and
     `Authorization` hidden (`██`).
  6. A step-2 page (a speech-bubble overlay, e.g. manhuarm, or a `thefarside` caption) still shows "This page is drawn
     as text, which the desktop app does not support yet".

### Proposal for the Architect: real text drawing over Skia's paragraph API (answered: ANSWER 023)

Skiko, already a dependency, ships Skia's text stack (`org.jetbrains.skia.paragraph`: `ParagraphBuilder`,
`ParagraphStyle`, `TextStyle`, `FontCollection`, `TypefaceFontProvider`; `Font`, `Typeface`, `FontMgr`, `TextLine`), the
same one Compose for Desktop draws all its text with. Text drawing would move `TextPaint`, `StaticLayout`, `Layout`,
`Typeface` and `Paint`'s and `Canvas`'s text members from *type only* to *real behaviour* (ANSWER 010: approval).

| Group | Extensions | What it needs on top of today | Size |
|---|---:|---|---|
| Text pages through the text-interceptor library | 23 (Webtoons.com, Tapas, xkcd, SMBC, comicfury, booklive, cmoa, …) | `StaticLayout`'s 7-argument constructor as a paragraph laid out at a width (alignment, line spacing multiplier and add, include-pad), `Layout.getHeight` and `draw(Canvas)` (paint the paragraph on the bitmap's Skia canvas), `TextPaint` colour / size / typeface / anti-alias to a `TextStyle`, `Typeface.DEFAULT` / `DEFAULT_BOLD` / `createFromFile` (5 load a downloaded fallback font) to Skia typefaces, `Paint.hasGlyph` (glyph lookup); the fallback-font span can be left to the font collection's own fallback (it could not: step 1 adds the extension's fonts for the characters no system font has, REVIEW_STEP_TEXT_DRAWING.md finding 2) | 2 to 3 days with tests |
| Speech-bubble overlays | 4 (`manhuarm`, `mangamtl`, `mangatek`, `rawkumame`) | `StaticLayout.Builder` (centre alignment, line spacing, include-pad, break strategy, hyphenation, `build`), `getLineCount`, `Paint.measureText`, `getFontMetrics`, stroked text (`Paint.Style.STROKE` as the paragraph's foreground paint), `Canvas.drawText`, plus `RectF` and `drawRoundRect` for `rawkumame`; they shrink the text until it fits the bubble, so they run many layouts per page | 2 to 3 days more |
| Captions and comment pages | about 6 (`zaimanhua`, `dm5`, `jisumanhua`, `thefarside`, `dragonballmultiverse`, `webtoonlib`) | mostly covered by the two groups above (`drawText`, `measureText`, `Builder`); `Color` (`webtoonlib`) and each one checked | 1 day more |

So: **the text pages alone in about 3 days; all three groups in about a week** (5 to 7 working days, with a test per
group that draws a known text and checks layout height within a tolerance and that the expected area is inked, and the
loopback CI check extended with one text page if it can be done without the network).

Risks:
- **Fonts differ per machine.** `FontMgr.default` finds the system's fonts: macOS and Windows have Latin and CJK
  coverage; a minimal Linux (and the CI runners) may have few fonts or none, so a Japanese note could draw as boxes.
  Bundling a font fixes it but costs size (a CJK font is 10 to 20 MB); a Latin-only bundled fallback plus system
  fonts is the middle way. Emoji follow the system too.
- **Line breaks and heights will not match Android's Minikin** to the pixel. The pages are generated images, so a
  different wrap is acceptable; the bubble overlays' fit-the-bubble loops may pick another text size than on Android.
- **Native memory and threads.** Paragraphs and fonts are native objects: closed after each page, a shared font
  collection used from OkHttp's threads (Skia's font collection is meant to be shared; to verify under load, as the
  bitmaps were). Text shaping needs Skia's ICU data, which Skiko carries for Compose (to confirm in the packaged app's
  runtime image).
- `includePad`, spacing and `FontMetrics` semantics differ in detail between Android and Skia: the tests state the
  tolerance.

ANSWER 023 approved it in two steps; step 1 is built (above).

## Magazine Pocket (INSTRUCTION 021, F3)

**Logging first.** The "Extreme (network inspection)" level logged no traffic: `master`'s `NetworkHelper` adds OkHttp's
logging interceptor only when `EHLogLevel` says so, which the desktop app never sets (its log level is the desktop
log's priority), and that interceptor writes through OkHttp's platform logger, not the log file. The desktop graph now
uses `DesktopNetworkHelper` (`desktopApp`, over `master`'s `open val client`; `master`'s file unchanged), whose client
adds `DesktopHttpLog`, a network interceptor that from the "Extra" level on (as Android adds its logger from "Extra" on;
"Extreme" included) logs each request as sent (method, URL, protocol, headers including the user agent and cookies
OkHttp adds) and its response (code, message, time, headers). The level is read at each request, so setting it during
a session applies at once. Test: `DesktopHttpLogTest`.

**Redaction** (REVIEW_STEP_TEXT_CLASSES.md findings 1 and 2, ANSWER 023; `LogRedaction.kt`, `LogRedactionTest`): the
log file is what users attach to bug reports, so before a line is written the values of query and fragment parameters
named like a credential are replaced by `██` in every logged URL (request, response and failure lines) and in the
`Location`, `Content-Location`, `Refresh` and `Referer` headers, and the values of headers named like a credential are
replaced. One name rule, case-insensitive, for both: ANSWER 023's names as whole names (`code`, `state` and `sig` only
whole: as parts, `countryCode` or `statement`, they are rarely secrets and a diagnosis needs them); a name with a word
such as `key`, `auth`, `token`, `secret`, `password`, `session`, `cookie`, `csrf`, `signature` (words split at
punctuation and case changes: `apiKey`, `X-Auth-Token`, `X-Algolia-API-Key`, not `keyword`, `author`, `Keep-Alive`); a
name containing `token`, `secret`, `password`, `apikey`, `authoriz`, `cookie`, … anywhere (run-together names such as
`accesstoken`). It errs towards hiding: Kavita's `?apiKey=`, an OAuth redirect's `code` and `state`, AniList's
`#access_token`, Kitsu's `X-Algolia-API-Key` are hidden; `X-Manga-Platform`, `X-Api-Version`, search terms and ids
stay readable. Settings → Advanced → Log level says that Extra and Extreme write the address and headers of every
request to the log file. From Extra on the log files rotate at 8 MiB instead of 2, and each new file starts with the
run's start line again (finding 3). Since REVIEW_STEP_TEXT_DRAWING.md (findings 3 and 9): the password of a URL's user
info (`https://me:██@komga.home`; user info without a password, often a token, as a whole); `jwt`, `bearer`,
`ticket`, `sign`, `vkey` and names containing `sessionid`; a whole-name secret behind a hash route
(`#/callback?code=…`) or in an unencoded nested URL (`?next=/cb?code=…`); `;`-separated pairs and path parameters
(`;jsessionid=…`). **Known limits** (not redacted): a nested URL that is percent-encoded
(`redirect_uri=https%3A%2F%2Fx%2Fcb%3Fcode%3Dabc`), a `Link` header's URLs (pagination tokens), a URL after a `#` in
an exception's text (the URL is read as the fragment), and credential names outside the lists. None appears in the
borrowed trackers' URLs; extension URLs vary.

**Diagnosis** (one read-only run of the real extension 1.6.3 through the desktop client, headless, 2 December 2026):
Latest (`/web/title/weekly`), a title's details (`/title/list`, `/genre/list`) all answer 200; only the chapter list,
`POST https://api.pocket.shonenmagazine.com/episode/list`, answers 400 with `{"response_code":1001,"error_message":
"request parameter is invalid."}`. The request is the one the extension builds (read from its converted classes): its
own form body (`episode_id_list`, the ids joined with Kotlin's default ", "), its `X-Manga-Platform: 3` and
`X-Manga-Hash` (SHA-256 / SHA-512 of the parameters, plain JDK and Kotlin code), the user agent and referer of its
headers; nothing in it comes from the compat layer. The site is reachable from outside Japan (the other calls work),
so it is not a regional refusal. Upstream, Keiyoushi's issue keiyoushi/extensions-source#21608 (open since 30 November
2026) reports the same HTTP 400 on Android (Mihon 0.21.3): the site added a mandatory `X-Manga-Client-Id` header on
some endpoints, `/episode/list` among them. **Not a desktop defect**: the extension is broken for every app until
Keiyoushi updates it. The unscrambling of its pages stays unchecked on device until then.

## Known upstream breakages

Extensions that fail on desktop and on Android alike, because the site changed and Keiyoushi has not shipped a fix
yet. Not desktop defects; each is re-tested when Keiyoushi ships the fix.

| Extension | Symptom | Diagnosis | Upstream |
|---|---|---|---|
| Magazine Pocket (`ja.magazinepocket`, 1.6.3) | HTTP 400 on every title's chapter list | Only `POST https://api.pocket.shonenmagazine.com/episode/list` fails, with `{"response_code":1001,"error_message":"request parameter is invalid."}`; latest, details and genres answer 200. The site now requires an `X-Manga-Client-Id` header on that endpoint, which the extension does not send; the same 400 on Android (Mihon 0.21.3). Details in "Magazine Pocket" above (ANSWER 023: closed as not ours). | [keiyoushi/extensions-source#21608](https://github.com/keiyoushi/extensions-source/issues/21608) |

## Catalogue measurement (ANSWER 010, design point 2)

Every extension of Keiyoushi's store index (`index.pb` at commit `37749703df` of the `repo` branch, 28 November 2026),
checked one APK at a time with the link check (`:desktopApp:extensionLinkCheck --all-checks`, BUILDING.md "Extension
link check") on the desktop app's class path, before `Collator` and `Spannable` were added (since then 1,699 create
their sources, see above). The index has 1,701 APKs.

What the numbers mean:

- **Converted**: dex2jar turned the APK into a jar with every method translated.
- **Every reference resolves**: every class, method and field any class of the extension names (method bodies
  included) exists on the desktop host. No extension passes: every one references `android.os.LocaleList` from an
  R8-renamed class that creating the sources never reaches, and most reference Keiyoushi's deep-link `UrlActivity`
  (`Intent`, `ActivityNotFoundException`, `Activity.getIntent`, `startActivity`), which never runs on desktop.
- **Every class verifies**: every class loads, links and passes the JVM verifier. 115,011 classes verify, none is
  rejected; 2,270 classes in 1,271 extensions cannot link because of a missing class, and in 1,013 of those
  extensions only `UrlActivity` fails. The others: Android widgets and WebView code (login and Cloudflare helpers),
  `android.graphics` (image descrambling) and text layout.
- **Sources created**: the sources are instantiated as the extension manager does; a failure there means the
  extension cannot be used at all. A missing reference elsewhere fails only when that code runs (for example an
  interceptor that redraws a page with `android.graphics` fails when the page loads).
- **… sources not created**: of the extensions referencing the class, how many could not create their sources (for
  whatever reason); the "Sources not created" table names the class that stopped each one.

| | Extensions |
|---|---:|
| Checked | 1701 |
| Converted (dex2jar) | 1701 |
| … with every method translated | 1701 |
| Every reference resolves (link check, method bodies included) | 0 |
| Every class verifies | 430 |
| Sources created | 1698 of 1701 |
| Sources not created: unsupported on desktop | 0 |
| Reference a missing `android.*` class anywhere | 1701 |
| Reference a missing member of an existing `android.*` class | 1239 |

### Missing `android.*` classes (103)

| Reference | Extensions | … sources not created | Which (when 5 or fewer) |
|---|---:|---:|---|
| `android.os.LocaleList` | 1701 | 3 |  |
| `android.content.Intent` | 1205 | 1 |  |
| `android.content.ActivityNotFoundException` | 1204 | 1 |  |
| `android.graphics.Bitmap` | 270 | 2 |  |
| `android.graphics.Bitmap$CompressFormat` | 194 | 2 |  |
| `android.graphics.Bitmap$Config` | 184 | 2 |  |
| `android.graphics.Canvas` | 184 | 2 |  |
| `android.graphics.Paint` | 182 | 2 |  |
| `android.graphics.BitmapFactory` | 169 | 1 |  |
| `android.graphics.Rect` | 162 | 0 |  |
| `android.widget.Button` | 131 | 0 |  |
| `android.view.ViewGroup` | 96 | 1 |  |
| `android.view.ViewGroup$LayoutParams` | 95 | 0 |  |
| `android.view.ViewParent` | 90 | 1 |  |
| `android.graphics.Point` | 89 | 0 |  |
| `android.view.View$MeasureSpec` | 89 | 0 |  |
| `android.webkit.ConsoleMessage` | 89 | 0 |  |
| `android.webkit.ConsoleMessage$MessageLevel` | 89 | 0 |  |
| `android.webkit.RenderProcessGoneDetail` | 89 | 0 |  |
| `android.webkit.WebChromeClient` | 89 | 0 |  |
| `android.webkit.WebResourceError` | 89 | 0 |  |
| `android.webkit.WebResourceRequest` | 89 | 0 |  |
| `android.webkit.WebResourceResponse` | 89 | 0 |  |
| `android.webkit.WebSettings` | 89 | 0 |  |
| `android.webkit.WebView` | 89 | 0 |  |
| `android.webkit.WebViewClient` | 89 | 0 |  |
| `android.app.Dialog` | 39 | 0 |  |
| `android.content.DialogInterface` | 36 | 0 |  |
| `android.content.DialogInterface$OnDismissListener` | 36 | 0 |  |
| `android.graphics.Typeface` | 31 | 1 |  |
| `android.text.Layout` | 31 | 1 |  |
| `android.text.Layout$Alignment` | 31 | 1 |  |
| `android.text.StaticLayout` | 31 | 1 |  |
| `android.text.TextPaint` | 31 | 1 |  |
| `android.content.DialogInterface$OnCancelListener` | 30 | 0 |  |
| `android.graphics.drawable.ColorDrawable` | 30 | 0 |  |
| `android.view.Window` | 30 | 0 |  |
| `android.view.WindowManager$LayoutParams` | 30 | 0 |  |
| `android.content.res.Configuration` | 26 | 0 |  |
| `android.text.SpannableString` | 23 | 1 |  |
| `android.text.style.MetricAffectingSpan` | 23 | 1 |  |
| `android.widget.FrameLayout` | 12 | 0 |  |
| `android.widget.FrameLayout$LayoutParams` | 12 | 0 |  |
| `android.graphics.Paint$Style` | 10 | 0 |  |
| `android.graphics.BitmapFactory$Options` | 8 | 0 |  |
| `android.graphics.Matrix` | 7 | 1 |  |
| `android.graphics.Paint$Join` | 7 | 0 |  |
| `android.app.AlertDialog` | 6 | 0 |  |
| `android.app.AlertDialog$Builder` | 6 | 0 |  |
| `android.app.Presentation` | 6 | 0 |  |
| `android.content.DialogInterface$OnClickListener` | 6 | 0 |  |
| `android.graphics.ColorFilter` | 6 | 1 |  |
| `android.graphics.pdf.PdfRenderer` | 6 | 0 |  |
| `android.graphics.pdf.PdfRenderer$Page` | 6 | 0 |  |
| `android.hardware.display.DisplayManager` | 6 | 0 |  |
| `android.hardware.display.VirtualDisplay` | 6 | 0 |  |
| `android.media.Image` | 6 | 0 |  |
| `android.media.ImageReader` | 6 | 0 |  |
| `android.media.ImageReader$OnImageAvailableListener` | 6 | 0 |  |
| `android.os.HandlerThread` | 6 | 0 |  |
| `android.os.ParcelFileDescriptor` | 6 | 0 |  |
| `android.view.Display` | 6 | 0 |  |
| `android.view.Surface` | 6 | 0 |  |
| `android.view.ViewGroup$OnHierarchyChangeListener` | 6 | 0 |  |
| `android.graphics.Paint$Cap` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.graphics.Path` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.text.StaticLayout$Builder` | 5 | 0 | all.dragonballmultiverse-v1.6.1, all.manhuarm-v1.6.4, en.mangamtl-v1.6.3, en.thefarside-v1.6.1, en.webtoonlib-v1.6.2 |
| `android.text.method.PasswordTransformationMethod` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.text.method.TransformationMethod` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.view.MotionEvent` | 5 | 0 | en.comix-v1.6.65, en.theblank-v1.6.6, es.catharsisworld-v1.6.11, fr.epsilonscan-v1.6.6, fr.softepsilonscan-v1.6.6 |
| `android.view.MotionEvent$PointerCoords` | 5 | 0 | en.comix-v1.6.65, en.theblank-v1.6.6, es.catharsisworld-v1.6.11, fr.epsilonscan-v1.6.6, fr.softepsilonscan-v1.6.6 |
| `android.view.MotionEvent$PointerProperties` | 5 | 0 | en.comix-v1.6.65, en.theblank-v1.6.6, es.catharsisworld-v1.6.11, fr.epsilonscan-v1.6.6, fr.softepsilonscan-v1.6.6 |
| `android.view.View$OnClickListener` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.view.ViewGroup$MarginLayoutParams` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.webkit.WebView$VisualStateCallback` | 5 | 0 | en.comix-v1.6.65, en.theblank-v1.6.6, es.catharsisworld-v1.6.11, fr.epsilonscan-v1.6.6, fr.softepsilonscan-v1.6.6 |
| `android.widget.ImageView` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.graphics.RectF` | 4 | 0 | all.lunaranime-v1.6.14, all.rawkumame-v1.6.4, en.alphamanga-v1.6.3, ja.alphapolis-v1.6.4 |
| `dalvik.system.DexClassLoader` | 4 | 0 | ar.procomic-v1.6.11, en.templescan-v1.6.70, es.catharsisworld-v1.6.11, es.templescanesp-v1.6.80 |
| `android.graphics.Color` | 3 | 0 | all.rawkumame-v1.6.4, ar.mangatek-v1.6.14, en.webtoonlib-v1.6.2 |
| `android.graphics.Paint$FontMetrics` | 3 | 0 | all.manhuarm-v1.6.4, ar.mangatek-v1.6.14, en.mangamtl-v1.6.3 |
| `android.media.Image$Plane` | 3 | 0 | en.theblank-v1.6.6, fr.epsilonscan-v1.6.6, fr.softepsilonscan-v1.6.6 |
| `android.content.ComponentName` | 2 | 0 | fr.japscan-v1.6.3, fr.scanmanga-v1.6.4 |
| `android.graphics.Paint$Align` | 2 | 0 | ar.mangatek-v1.6.14, tr.mangatr-v1.6.28 |
| `android.icu.text.Collator` | 2 | 1 | all.projectsuki-v1.6.2, es.aquellosquetraducen-v1.6.0 |
| `android.icu.text.RuleBasedCollator` | 2 | 1 | all.projectsuki-v1.6.2, es.aquellosquetraducen-v1.6.0 |
| `android.app.ActivityManager` | 1 | 0 | ar.mangatek-v1.6.14 |
| `android.app.ActivityManager$MemoryInfo` | 1 | 0 | ar.mangatek-v1.6.14 |
| `android.content.res.TypedArray` | 1 | 0 | all.networkshare-v1.6.0 |
| `android.graphics.ColorMatrix` | 1 | 1 | es.tenkaiscan-v1.6.1 |
| `android.graphics.ColorMatrixColorFilter` | 1 | 1 | es.tenkaiscan-v1.6.1 |
| `android.icu.text.BreakIterator` | 1 | 0 | all.projectsuki-v1.6.2 |
| `android.icu.text.Normalizer2` | 1 | 0 | all.projectsuki-v1.6.2 |
| `android.icu.text.SearchIterator` | 1 | 0 | all.projectsuki-v1.6.2 |
| `android.icu.text.StringSearch` | 1 | 0 | all.projectsuki-v1.6.2 |
| `android.media.MediaDrm` | 1 | 0 | all.networkshare-v1.6.0 |
| `android.media.MediaMetadataRetriever` | 1 | 0 | all.networkshare-v1.6.0 |
| `android.preference.PreferenceManager` | 1 | 0 | all.mangadex-v1.6.5 |
| `android.text.Spannable` | 1 | 1 | en.mehgazone-v1.6.1 |
| `android.text.method.LinkMovementMethod` | 1 | 1 | en.mehgazone-v1.6.1 |
| `android.text.method.MovementMethod` | 1 | 1 | en.mehgazone-v1.6.1 |
| `android.text.util.Linkify` | 1 | 1 | en.mehgazone-v1.6.1 |
| `android.util.Patterns` | 1 | 0 | zh.hanabimanga-v1.6.7 |
| `android.webkit.URLUtil` | 1 | 0 | all.myreadingmanga-v1.6.1 |

### Missing members of existing `android.*` classes (36)

| Reference | Extensions | … sources not created | Which (when 5 or fewer) |
|---|---:|---:|---|
| `android.content.ContextWrapper.startActivity(Landroid.content.Intent;)V` | 1205 | 1 |  |
| `android.app.Activity.getIntent()Landroid.content.Intent;` | 1204 | 1 |  |
| `android.view.View.findViewById(I)Landroid.view.View;` | 129 | 0 |  |
| `android.view.View.getRootView()Landroid.view.View;` | 129 | 0 |  |
| `android.view.View.post(Ljava.lang.Runnable;)Z` | 125 | 0 |  |
| `android.widget.TextView.setHorizontallyScrolling(Z)V` | 125 | 0 |  |
| `android.view.View.getParent()Landroid.view.ViewParent;` | 90 | 1 |  |
| `android.view.View.layout(IIII)V` | 89 | 0 |  |
| `android.view.View.measure(II)V` | 89 | 0 |  |
| `android.view.View.getHeight()I` | 30 | 0 |  |
| `android.view.View.getWidth()I` | 30 | 0 |  |
| `android.view.View.setImportantForAccessibility(I)V` | 30 | 0 |  |
| `android.view.View.setTranslationX(F)V` | 30 | 0 |  |
| `android.view.View.setTranslationY(F)V` | 30 | 0 |  |
| `android.content.res.Resources.getConfiguration()Landroid.content.res.Configuration;` | 26 | 0 |  |
| `android.app.Activity.runOnUiThread(Ljava.lang.Runnable;)V` | 6 | 0 |  |
| `android.view.View.getResources()Landroid.content.res.Resources;` | 6 | 0 |  |
| `android.view.View.setPadding(IIII)V` | 6 | 0 |  |
| `android.graphics.drawable.Drawable.getBounds()Landroid.graphics.Rect;` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.graphics.drawable.Drawable.invalidateSelf()V` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.view.View.dispatchTouchEvent(Landroid.view.MotionEvent;)Z` | 5 | 0 | en.comix-v1.6.65, en.theblank-v1.6.6, es.catharsisworld-v1.6.11, fr.epsilonscan-v1.6.6, fr.softepsilonscan-v1.6.6 |
| `android.view.View.getPaddingBottom()I` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.view.View.getPaddingStart()I` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.view.View.getPaddingTop()I` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.view.View.setOnClickListener(Landroid.view.View$OnClickListener;)V` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.view.View.setPaddingRelative(IIII)V` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.widget.TextView.getCurrentTextColor()I` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.widget.TextView.getSelectionEnd()I` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.widget.TextView.getSelectionStart()I` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.widget.TextView.setTransformationMethod(Landroid.text.method.TransformationMethod;)V` | 5 | 0 | vi.medamtruyen-v1.6.15, vi.panomic-v1.6.12, vi.soaicacomic-v1.6.11, vi.teamlanhlung-v1.6.45, vi.tusachxinhxinh-v1.6.8 |
| `android.content.ContextWrapper.getCodeCacheDir()Ljava.io.File;` | 4 | 0 | ar.procomic-v1.6.11, en.templescan-v1.6.70, es.catharsisworld-v1.6.11, es.templescanesp-v1.6.80 |
| `android.view.View.setHorizontalScrollBarEnabled(Z)V` | 4 | 0 | en.theblank-v1.6.6, es.catharsisworld-v1.6.11, fr.epsilonscan-v1.6.6, fr.softepsilonscan-v1.6.6 |
| `android.view.View.setVerticalScrollBarEnabled(Z)V` | 4 | 0 | en.theblank-v1.6.6, es.catharsisworld-v1.6.11, fr.epsilonscan-v1.6.6, fr.softepsilonscan-v1.6.6 |
| `android.view.View.invalidate()V` | 3 | 0 | en.theblank-v1.6.6, fr.epsilonscan-v1.6.6, fr.softepsilonscan-v1.6.6 |
| `android.app.Application.getSystemService(Ljava.lang.Class;)Ljava.lang.Object;` | 1 | 0 | ar.mangatek-v1.6.14 |
| `android.widget.TextView.setMovementMethod(Landroid.text.method.MovementMethod;)V` | 1 | 1 | en.mehgazone-v1.6.1 |

### Other missing classes (14)

| Reference | Extensions | … sources not created | Which (when 5 or fewer) |
|---|---:|---:|---|
| `ca.mpreg.imagedecoder.ImageDecoder` | 6 | 0 |  |
| `ca.mpreg.imagedecoder.ImageDecoder$Companion` | 6 | 0 |  |
| `ca.mpreg.imagedecoder.ImageDecoder$Frame` | 6 | 0 |  |
| `tachiyomi.decoder.ImageDecoder` | 6 | 0 |  |
| `tachiyomi.decoder.ImageDecoder$Companion` | 6 | 0 |  |
| `javax.el.BeanELResolver` | 1 | 0 | all.networkshare-v1.6.0 |
| `javax.el.ELContext` | 1 | 0 | all.networkshare-v1.6.0 |
| `javax.el.ExpressionFactory` | 1 | 0 | all.networkshare-v1.6.0 |
| `javax.el.FunctionMapper` | 1 | 0 | all.networkshare-v1.6.0 |
| `javax.el.ValueExpression` | 1 | 0 | all.networkshare-v1.6.0 |
| `javax.el.VariableMapper` | 1 | 0 | all.networkshare-v1.6.0 |
| `me.zhanghai.android.libarchive.Archive` | 1 | 0 | all.jellyfin-v1.6.0 |
| `me.zhanghai.android.libarchive.ArchiveEntry` | 1 | 0 | all.jellyfin-v1.6.0 |
| `org.json.JSONObject` | 1 | 0 | en.comix-v1.6.65 |

### Sources not created (3)

| Extension | Result |
|---|---|
| en.mehgazone-v1.6.1 | failed: java.lang.ClassNotFoundException: android.text.Spannable |
| es.aquellosquetraducen-v1.6.0 | failed: java.lang.ClassNotFoundException: android.icu.text.Collator |
| es.tenkaiscan-v1.6.1 | failed: java.lang.ClassNotFoundException: android.graphics.ColorMatrix |

### Compat classes used

| Class | Extensions |
|---|---:|
| `android.net.Uri` | 1701 |
| `android.content.ContextWrapper` | 1449 |
| `android.util.Log` | 1321 |
| `android.app.Activity` | 1205 |
| `android.os.Bundle` | 1205 |
| `android.app.Application` | 1129 |
| `android.content.Context` | 572 |
| `android.content.SharedPreferences` | 538 |
| `androidx.preference.PreferenceScreen` | 532 |
| `androidx.preference.Preference` | 530 |
| `android.util.Base64` | 525 |
| `android.os.SystemClock` | 511 |
| `androidx.preference.SwitchPreferenceCompat` | 314 |
| `android.view.View` | 206 |
| `androidx.preference.EditTextPreference` | 191 |
| `android.widget.EditText` | 157 |
| `android.widget.TextView` | 157 |
| `android.text.Editable` | 131 |
| `android.text.TextWatcher` | 131 |
| `androidx.preference.ListPreference` | 109 |
| `android.os.Build` | 106 |
| `android.content.res.Resources` | 95 |
| `android.util.DisplayMetrics` | 95 |
| `android.os.Handler` | 92 |
| `android.os.Looper` | 92 |
| `android.webkit.CookieManager` | 77 |
| `android.webkit.ValueCallback` | 49 |
| `android.graphics.drawable.Drawable` | 35 |
| `android.widget.Toast` | 34 |
| `androidx.preference.CheckBoxPreference` | 24 |
| `androidx.preference.MultiSelectListPreference` | 24 |
| `android.text.Html` | 23 |
| `android.text.Spanned` | 23 |
| `android.util.LruCache` | 19 |
| `android.content.pm.ApplicationInfo` | 1 |

### `android.graphics` (ANSWER 016: done; seen headless, not in the packaged app)

275 extensions (16 %) reference `android.graphics`, mostly page interceptors that unscramble images. The group added
as *real behaviour* over Skiko (the Skia the reader already uses): `Bitmap` (with `Config`, `CompressFormat`),
`BitmapFactory` (with `Options`), `Canvas`, `Paint` (with `Style`, `Join`, `Cap`, `Align`), `Rect`, and riding along
`ColorFilter`, `ColorMatrix`, `ColorMatrixColorFilter` (so `tenkaiscan` creates its source). Each has a row in
`desktop/android-compat/COMPAT_REGISTRY.md`. Unsupported members and configs throw `UnsupportedOnDesktop` naming the
member.

**Scope, from the catalogue scan** (every `android.graphics` member each extension's code references): every member
referenced on these classes exists (Bitmap 13, Canvas 16, Paint 22, Rect 10, BitmapFactory 4, …), except those that
need a class outside the group:

| Member | Extensions | Needs |
|---|---:|---|
| `Paint.setTypeface(Typeface)` | 31 | text drawing |
| `Canvas.drawPath(Path, Paint)` | 5 | `Path` |
| `Drawable.getBounds()`, `invalidateSelf()` | 5 | drawables |
| `Canvas.drawBitmap(Bitmap, Rect, RectF, Paint)` | 3 | `RectF` |
| `Paint.getFontMetrics()` | 3 | text drawing |
| `Canvas.drawRoundRect(RectF, float, float, Paint)` | 1 | `RectF` |
| `Canvas.drawBitmap(Bitmap, Matrix, Paint)` | 1 | `Matrix` |

Classes not in the group: `Point` 89, `Typeface` 31, `ColorDrawable` 30, `PdfRenderer` 6, `Path` 5, `RectF` 4,
`Paint.FontMetrics` 3, `Color` 3, `Matrix` 1. A page whose interceptor reaches any of them, or any other missing
Android class or member, shows the reader's "unsupported" state naming it, without a retry (`UnsupportedPage`; text
drawing has its own message).

**Pixels.** `ARGB_8888` only, stored N32 premultiplied and read and written unpremultiplied through Skia's conversion,
as Android does; no colour space is attached, so nothing is converted (Android tags the same bitmaps sRGB, so untagged
and sRGB images agree). EXIF orientation is not applied (as `BitmapFactory`); GIF and animated WebP give the first
frame; a cut-off image gives the rows that arrived. Sampling is nearest without a paint and linear with a filtering
paint, as Android's `SkiaCanvas`; same-size rectangle copies are bit for bit.

**Tolerances** (`BitmapCodecTest`): PNG and GIF decode exactly; JPEG decode within 9 levels of ImageIO's (mean under
1.5); WebP within 5 (mean under 1.0). `compress`: PNG lossless; JPEG follows the quality (at 90 within 9, mean under
1.5); WebP is always lossy (Skiko has no lossless encoder), `WEBP_LOSSLESS` and `WEBP` at 100 within 5 (mean under 1.0)
where Android 10+ is exact.

**Memory.** One native buffer per bitmap: a draw or an encode reads the bitmap's own pixels (a copy only for a bitmap
drawn onto itself, for that draw). `recycle()` frees at once; a bitmap an extension forgets (28 of the 195 extensions
that create or decode bitmaps never recycle) is freed by a `Cleaner` once unreachable. The JVM's GC does not see this
native memory (Android tells its GC through `NativeAllocationRegistry`), so forgotten bitmaps live until a GC runs for
other reasons; `NativeBitmaps.liveBytes()` counts what is held.

**Threads.** Page interceptors run on OkHttp's threads, several at once; nothing needs a UI thread. Every bitmap is its
own lock, an operation on two takes both in a fixed order (no deadlock drawing A into B and B into A at once), and a
recycle waits for a draw in progress.

**Seen.** Headless only: the unit tests (four real scrambling schemes re-stated and run end to end) and the CI
self-test, which serves a GigaViewer-scrambled page on the loopback interface and fetches it through the real Shonen
Jump+ extension's own client and interceptor on Linux, Windows and both macOS, checking each block of the returned page.
Not yet seen in the packaged app: reading a chapter of two unscrambling extensions on a device is the open check.

**`RuleBasedCollator`** (`aquellosquetraducen`): `Collator.getInstance` returns one, as on Android; numeric collation
compares digit runs by value (leading zeros ignored, any script's digits) within one whole-string comparison, so all
primary differences come first as in ICU; `freeze()` / `cloneAsThawed()` as ICU's `Freezable`.

### Other observations

- The tool's `--index` reads the APK URLs from the protobuf fields. The text search it used before split
  `tachiyomi-id.apkomik-v1.6.2.apk` at `.apk` (two bogus inputs, one missed extension); fixed in `84245f7`.
- The scheduled breadth job's `grep` in `build_desktop.yml` finds 1,686 of the 1,701 APKs: its pattern
  (`tachiyomi-[a-z0-9_.]+`) misses names with capitals (`all.vinnieVeritas`, `id.Luvyaa`) and 13 more. Running the
  tool with `--index` instead gives the full list (Test and release engineer's file).
