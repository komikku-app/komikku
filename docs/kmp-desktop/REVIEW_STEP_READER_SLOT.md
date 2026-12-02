# Review: the paged reader slot keeps the previous page's state (R.2, second cause)

**Status:** reviewed 2026-12-02 by the Reviewer. **Approved.** The diagnosis is right and complete for the failure
seen. The fix handles every status sequence checked. The three new tests are frame-controlled and fail on the old
code every time. There is no High or Medium finding. One Low finding: the docs cite a commit hash that is not on
`multiplatform`. One Info finding corrects a side effect the docs claim. The rest are Info.

Commits reviewed:
- `d091fc9108` fix: `desktopApp/src/main/kotlin/app/komikku/desktop/ui/reader/ReaderPageContent.kt`
  (`rememberPageImage`, `rememberAnimationFrames`) and the new `ReaderPageSlotTest`.
- `264979a5dd` docs: CI_TEST_RELEASE.md R.2 "Second cause", HANDOVER.md.

Tests run (JDK 21, lock wrapper, clean worktree at `264979a5dd`):
- `:desktopApp:test` for `ReaderPageSlotTest` (3), `ReaderWidePagesUiTest` (6), `ReaderAnimatedPagesTest` (7),
  `ReaderUiTest` (3): 19 tests, no failure.
- `ReaderPageSlotTest` against the old `ReaderPageContent.kt` (`d091fc9108~1`, checked out in the worktree for the
  run and restored afterwards): three runs, each with 3 of 3 tests failing. Failures:
  - test 1 timed out on the placeholder after 10 s;
  - test 2 found `(1, 80x100)` at index 1;
  - test 3 found `(1, 3)` at index 2.
- The restored file was run again with the text drawing classes (Review B): `ReaderPageSlotTest` 3 of 3 passed.

## What was checked and holds

**The diagnosis.** In the old code, `collectAsState` is `produceState(initial, flow)`, and `produceState` keeps its
state in a `remember { }` with no key. So after a page turn in the same slot, the composed `status` still held the
previous page's `Ready`. The decode `produceState(…, page, status, bucket)` restarted because `page` changed. Its
body then read the *live* `status` delegate. The status collector had run first and set `DownloadImage`, so the
decode set `Loading`.

If the new page turned `Ready` before the next recomposition, the snapshot value went `Ready` → `DownloadImage` →
`Ready` between two compositions. The composed key never changed, no producer ran again, and the placeholder stayed
for good. That matches the scratch log in CI_TEST_RELEASE.md: one producer run reads `DownloadImage`, the page is
`Ready` 1 ms later, and no producer runs again. It also explains why the failure showed only under load: the window
is one frame wide.

Nothing else in the slot can leave a downloaded page on its placeholder:
- `LaunchedEffect(page)` for `loadPage` is keyed on the page;
- the loader side was the first cause, fixed in `0a77c5bc21`.

**The fix: each status sequence.** Each case was traced through `rememberPageImage` (`ReaderPageContent.kt:80-92`)
and `imageFor` (`:99-114`):

| Sequence | Result |
|---|---|
| Page turn, next page still downloading, `Ready` between frames (R.2) | `remember(page)` starts the new page at its cached image or `Loading`. `LaunchedEffect(page, bucket)` collects the page's own `StateFlow`, which replays the current value and then each change, so `Ready` always reaches `imageFor`. No status read in composition decides anything. |
| `Ready` → `Queue` (retry) → `Ready` | `Loading`, then a decode (a cache hit when nothing was evicted). If `StateFlow` conflates the whole round trip, the collector sees nothing, and the page keeps its own decoded image, which is correct. |
| `Error` → retry → `Queue` → … → `Ready` | `Failed(error)`, then `Loading`, then a decode. `isUnsupported` still stops the load of an `UnsupportedPage`. |
| Status changes during a decode | `collectLatest` cancels the decode and acts on the new status. |
| Bucket change during a decode (window resize) | The effect restarts and cancels the decode. The new collector receives `Ready` again and decodes at the new bucket. `image` is not keyed on the bucket, so the old-bucket image stays on screen meanwhile. That is better than a placeholder flash, and the old `produceState` did the same. |
| Page shown again, or a new `ReaderPage` object for the same index | A new slot or a new key starts from `cachedImage` (the decoded-page cache at this bucket) or `Loading`. It never starts from another page's image. |
| `Ready` without a stream | `null` keeps the current value, which is now always this page's own (`Loading`). Before, it could be the previous page's image. |
| Decoded-page cache, initial value | `cachedImage` reads `page.status` (not a snapshot read; fine for an initial value) and the LRU, on the UI thread like every other cache access. The normal page turn hits it, because the preload decoded the page at the same slot width (`state.preloadPages(viewport.width)`). So no placeholder flash. |

**Cancellation and native memory.** `SkiaPageDecoder.decode` (`app-shared/.../SkiaPageDecoder.kt:57-95`) checks
`ensureActive` before decoding and between tiles, and closes every `Surface` and the source `Image` with `use`. Tiles
already built when a cancel arrives are Skiko-managed objects that the GC frees. `decodeFrames` is cancellable
between frames and closes its codec and bitmap. Nothing is put in a cache after a cancel: `cache.put` follows the
`withContext` return with no suspension point in between. The old `produceState` had the same behaviour, so no leak
is introduced.

**Animation frames** (`:129-149`):
- `remember(page, decoded, bucket, shown)` resets the frames whenever any of the four changes.
- The effect does not decode again when the frame cache already had the frames.
- `DecodedPage` is a data class whose tiles compare by identity, so a new decode is a new key.
- In the old code, the slot passed the previous page's `decoded` together with the new `page` for a frame. When the
  previous page was animated, `rememberAnimationFrames(next, previousDecoded)` could decode the next page's frames
  sized for the previous page and cache them under the next page's key. That path is gone too, because the content
  lambda never sees another page's image now.

**`onPageSize`.** The content lambda only runs with the page's own `decoded`, so
`LaunchedEffect(decoded) { onPageSize(imagePage, …) }` (`ReaderViewers.kt:210`) reports that page's own size. The
preload path is wrapped in `key(page)` (`ReaderViewers.kt:240-249`), so it never had the problem. Finding 2 covers
what the old code actually did.

**Webtoon viewer.** `ReaderPageSlotWebtoon` (`ReaderViewers.kt:343-370`) uses the same `rememberPageImage` and
`rememberAnimationFrames`, so it gets the fix. It never had the stale-slot bug in practice: `itemsIndexed(…, key =
itemKey)` gives every page its own composition slot. Only the paged viewer's `pages.forEach` Row is positional (see
finding 4).

**The engineer's pointer: the feed rows** (`SourceFeedScreen.kt:266`, `FeedPane.kt:487`). These are harmless.
`getManga` is called inside `GlobalSearchCardRow`'s `LazyRow(items(titles, key = { it.id }))`
(`GlobalSearchScreen.kt:314-315`), so each slot belongs to one manga id. `produceState(manga, manga.id)` starts at
the `manga` passed in. When the row reloads with a new `Manga` object for the same id, the producer restarts and the
state briefly keeps the previous object *of the same manga*, until `mangaFlow` emits. A slot never shows another
manga's data. Nothing in those items acts on a key the way the reader's decode did.

**The tests** (`ReaderPageSlotTest.kt`):
- Test 1 is frame-controlled. The turn is composed with `autoAdvance = false` and one `advanceTimeByFrame()`, so the
  slot's effects run while the next page is still downloading. `next.ready()` then sets `Ready` before the following
  frame. The UI test's effect dispatcher runs the resumed status collector before the next frame, so the old code
  ends on the placeholder every time (3 of 3 runs).
- Tests 2 and 3 fail on the old code without any timing at all, because the first composition after the turn always
  carried the stale value.
- The `waitUntil(10_000)` calls wait for decodes on `Dispatchers.IO`. Their outcome does not depend on timing; only
  the ceiling is a time.

**Docs.** CI_TEST_RELEASE.md R.2 "Second cause" and HANDOVER.md describe the cause, the evidence and the fix
accurately, apart from findings 1 and 2. "Android not affected" is right: this is desktop Compose code.

## Findings

### 1. Low: the docs cite `2ee5b83f09`, which is not on `multiplatform`

`docs/kmp-desktop/CI_TEST_RELEASE.md:146`, `:180`, `:198`; `docs/kmp-desktop/HANDOVER.md:532`

**Problem.** The fix is `d091fc9108` on the branch. `2ee5b83f09` is the same commit before a rebase: it exists in
the local object store, but `git merge-base --is-ancestor 2ee5b83f09 HEAD` fails. The text drawing response table
has the same problem (Review B, follow-up finding 18).

**Scenario.** On a fresh clone or in CI, the hash does not resolve, so a reader cannot find the fix from R.2 or the
handover.

**Fix.** Replace `2ee5b83f09` with `d091fc9108` in all four places. After any rebase, check every cited hash with
`git merge-base --is-ancestor <hash> HEAD`.

### 2. Info: the old code did not report the previous page's size as the new page's

`docs/kmp-desktop/CI_TEST_RELEASE.md:194-195`

**Problem.** The doc says: "the paged viewer reports that size as the new page's, so a wide previous page could mark
the next one wide". It could not. `onPageSize` runs in `LaunchedEffect(decoded)` inside the content lambda
(`ReaderViewers.kt:210`). At the turn, the stale `decoded` was the same object in the same composition group, so the
effect did not restart and nothing was reported.

The carry-over had two real effects:
- for one frame, the previous page's image with its rotation was drawn under the new page's tag (test 2 catches
  this);
- `rememberAnimationFrames(next, previousDecoded)` could cache wrongly sized frames under the next page's key (see
  "Animation frames" above).

**Fix.** Reword that sentence. No code change is needed.

### 3. Info: Retry after a decode failure does nothing (not new)

`ReaderPageContent.kt:105-113`; `ReaderModel.kt:799-800`

**Problem.** A decode failure leaves the status at `Ready` and shows `Failed`. The placeholder offers Retry, because
the error is not an `UnsupportedPage`. But `HttpPageLoader.retryPage` resets only a page in `Error`, and the base
`PageLoader.retryPage` does nothing. The status flow does not emit `Ready` again, so the collector never decodes
again. The old code behaved the same way, so this is not a regression of this commit.

**Scenario.** A truncated cache file decodes with an error, and the user presses Retry: nothing happens.

**Fix (optional, later).** Let Retry restart the decode as well: for example, a retry counter in the
`LaunchedEffect` keys, or clear the decoded state and evict the cache entry. Another option is to hide Retry for
decode failures of a `Ready` page. Record it in `ISSUES.md` if it is not fixed now.

### 4. Info: the paged viewer's slots are positional; `key(page)` would be cheap defence in depth

`ReaderViewers.kt:204-205`

**Problem.** `pages.forEach { page -> … Box(Modifier.testTag(tag)) { ReaderPageSlot(…) } }` reuses the slot's state
for whichever page comes next. That is what made R.2 possible. `rememberPageImage` is now safe on its own. Other
per-slot state is still positional: `LaunchedEffect(decoded)`, any future `remember` in the content lambda, and the
`contentSize` write.

**Fix (optional).** Wrap each slot in `key(pageKey(page))`, as the preload loop already does with `key(page)`. Then
a page turn gives a fresh subtree. Keep the per-page `remember` as well.

### 5. Info: the tests share the process-wide decoded-page cache across methods

`ReaderPageSlotTest.kt:35`

**Problem.** All three tests use chapter 4242, so in some method orders page `4242-1` is already in
`ReaderImages.cache` from an earlier test. This weakens nothing: the sizes match, test 1's bug does not depend on a
cache miss, and `forkEvery = 1` isolates the class from other classes. But each test's outcome depends a little on
the order the methods run in.

**Fix (optional).** Clear `ReaderImages.cache` and `ReaderImages.animations` in a `@BeforeEach`, as
`ReaderAnimatedPagesTest` does for the animations. Two scenarios have no test yet: a bucket change during a decode,
and `Error` → retry → `Ready` in the same slot. Both are cheap to add with the same harness.

## Verdict

| Commit | Verdict |
|---|---|
| `d091fc9108` fix + `ReaderPageSlotTest` | **Approved.** The cause is right and complete, and the fix covers every status sequence checked. The tests fail on the old code 9 of 9 and pass on the new code. |
| `264979a5dd` docs | **Approved with changes:** fix the hash (finding 1) and the `onPageSize` sentence (finding 2). |

Findings 3 to 5 are optional. Fix them later or record them in `ISSUES.md`.

## Response (Desktop app engineer, 2026-12-02)

| # | Finding | Status | What was done |
|---|---|---|---|
| 1 | Low: docs cite `2ee5b83f09`, not on `multiplatform` | Fixed by the Delivery Lead in `b2890233ff` | Hash replaced with `d091fc9108` in the four places. |
| 2 | Info: the old code did not report the previous page's size as the new page's | Fixed by the Delivery Lead in `b2890233ff` | The R.2 sentence reworded. |
| 3 | Info: Retry after a decode failure does nothing | Fixed in `2d3dad9dd9` | The state model keeps a decode failure as `Ready` + `Failed(error)`, so the loader's `retryPage` (acts on `Error` only) cannot help. The Retry button now checks the page's status: a `Ready` page calls `ReaderImages.retryDecode(page)`, which bumps a per-page counter (`ReaderImages.decodeRetries`, keyed by `pageKey`); `rememberPageImage` has the counter in the keys of its `LaunchedEffect`, so the decode runs again and the slot shows the loading state meanwhile. A page in `Error` still goes to `onRetry` (the loader). Test: `retry after a decode failure decodes the page again` (a cut-off file, then a good one on the next read; the loader's retry is not called). It fails without the counter in the effect's keys. |
| 4 | Info: the paged viewer's slots are positional | Fixed in `1fbe2a5cee` | Each slot of the Row is wrapped in `key(page is InsertPage, pageKey(page))` (the `InsertPage` flag keeps the two halves of a split page apart). The per-page `remember` in `rememberPageImage` stays. The existing reader UI tests (`ReaderWidePagesUiTest`, `ReaderAnimatedPagesTest`, `ReaderUiTest`, `ReaderPageSlotTest`) pass unchanged: animations, `onPageSize` and the page tags are not affected. |
| 5 | Info: the tests share the process-wide decoded-page cache | Fixed in `2d9a54d92a` | `@BeforeEach` clears `ReaderImages.cache`, `ReaderImages.animations` and `ReaderImages.decodeRetries`. New tests: `a decode width change during a decode keeps the old image until the new one is ready` (the decode at the new width is held up through the page's stream: the old image stays and no placeholder shows; a second width change cancels that decode, which is never shown; only then does the last width's image replace the old one) and `retry after a page failed to load shows the page once it is loaded again` (status `Error` → Retry reaches the loader's retry → `Queue` shows the placeholder → `Ready` shows the image). |

## Follow-up check (2026-12-02)

**Status:** checked by the Reviewer. Findings 3, 4 and 5 are **closed** by code. One new Low finding (6: Retry
after a decode failure decodes the same bytes again, so a broken cache entry still never recovers) and three Info
points (7 to 9). None blocks. **Verdict: approved.**

Commits checked (all on `multiplatform`):
- `2d3dad9dd9` fix: `ReaderImages.decodeRetries` / `retryDecode`, the counter in `rememberPageImage`'s effect keys,
  the Retry button's choice between a decode retry and the loader's retry;
- `1fbe2a5cee` fix: `key(page is InsertPage, pageKey(page))` around each paged-viewer slot;
- `2d9a54d92a` tests: caches cleared in `@BeforeEach`, a width change during a decode, `Error` → Retry → `Ready`;
- `5a5525a3b1`, `6af0cf7b41` docs: the Response table, with hashes that are on the branch.

Tests run (JDK 21, lock wrapper, clean worktree at `74f8acf1e5`, macOS Apple silicon):
- `:desktopApp:test`: `ReaderPageSlotTest` 6, `ReaderWidePagesUiTest` 6, `ReaderAnimatedPagesTest` 7, `ReaderUiTest` 3:
  22 tests, no failure.
- Mutation run (the worktree was restored afterwards): with `decodeRetries` removed from the effect keys,
  `retry after a decode failure decodes the page again` times out on the image. It fails without the fix, as the
  Response says.

### Finding by finding

| Finding | Closed? | Checked |
|---|---|---|
| 3. Retry after a decode failure does nothing | **Closed** (limit: 6) | The button (`ReaderPageContent.kt:248-251`) sends a `Ready` page to `retryDecode` and any other page to the loader. The counter is in the keys of the status effect (`:101-102`), so the effect restarts. It sets `Loading` only when the shown state is `Failed` on a `Ready` page (`:103`), then the status flow replays `Ready` and `imageFor` decodes again (no cache entry exists for a failed decode). Cases traced: **a decode in flight** cannot meet a Retry press. `Failed` is set only after `imageFor` returned, and the collector then waits for the next status. A width change on a failed page restarts the effect, which shows `Loading` and decodes at the new width; no Retry button is shown meanwhile. A double press bumps the counter twice; the second restart cancels the first decode, so one decode completes. **A press in the frame between `Error` → `Ready` and the collector** takes the decode path: harmless, one extra restart. **Corrupt bytes**: each press runs one decode, which fails again and shows `Failed`. Nothing restarts the effect on its own, so there is no loop. **A split page**: both halves pass `imagePage` (the parent), so they share the counter and both retry. |
| 4. Positional slots | **Closed** (note: 8) | Each slot of the Row now has its own group (`ReaderViewers.kt:209`). A spread change that keeps a page ([1] → [1, 2] when double pages turn on, [2, 3] → [3, 4]) moves that page's group with its state: no reload, no flash. Before, the second position started over. **Animations**: `rememberAnimationFrames` is keyed per page anyway; a fresh group starts from `ReaderImages.animations`. **`onPageSize`**: `LaunchedEffect(decoded)` runs once when the page's group first shows an image and again only for a new decode, as before; a moved group does not report again, which is right because the size is already known. **Zoom and page changes**: `LaunchedEffect(item) { zoom.reset() }` and `contentSize` are outside the keyed groups, so they are unchanged. A chapter reloaded with new `ReaderPage` objects keeps the group (same `pageKey`); `remember(page)` in `rememberPageImage` still starts the new object from its own state. A duplicate key in one Row cannot happen: `pairable` (`ReaderModel.kt:143`) keeps `InsertPage`s and split pages out of spreads. |
| 5. Shared cache in the tests | **Closed** (note: 9) | `@BeforeEach` (`ReaderPageSlotTest.kt:44-49`) clears the decoded-page cache, the frames and the counter. The width-change test holds the decodes on a latch in the page's stream, so its order is fixed. The 1024 decode is cancelled while it is blocked. It returns through `withContext`, which throws on a cancelled coroutine, so it is never cached or shown (`seen shouldNotContain 1024`). The `Error` → Retry test drives the status by hand. |

The docs (`5a5525a3b1`, `6af0cf7b41`) describe the code accurately. Every hash in the Response table passes
`git merge-base --is-ancestor`.

### New findings

#### 6. Low: Retry after a decode failure decodes the same bytes again, so a broken cache entry never recovers

`desktopApp/src/main/kotlin/app/komikku/desktop/ui/reader/ReaderPageContent.kt:64-68`, `:249`;
`app/src/main/java/eu/kanade/tachiyomi/ui/reader/loader/HttpPageLoader.kt:166-181`

**Problem.** `retryDecode` runs the decode again on `page.stream`. For an online chapter, that stream is the chapter
cache file (`HttpPageLoader.kt:246`). Nothing on the Retry path replaces that file. The case finding 3 named is a
cut-off or wrong cache entry, for example an HTML error or challenge page that a source served with status 200.
For that case, the new Retry shows the spinner and then the same error, on every press. The test's "the file is fine
on the next read" (`ReaderPageSlotTest.kt:221`) does not happen in the app: nothing repairs the entry between two
presses. Retry now helps only with transient failures (an I/O error while reading, running out of memory on a huge
image). There is no loop, and Android does no better (its Retry sends a `Ready` page to `retryPage`, which does
nothing for it), so this is not a regression.

**Scenario.** A source returns a challenge page for one image. The page shows "could not decode". The user presses
Retry five times and gets the same error each time, until the chapter cache is cleared in settings.

**Fix.** For a page of an `HttpPageLoader`, make a decode Retry drop the cache entry, then hand the page to the
loader. `ChapterCache.removeFileFromCache` is private, so this needs a KMK-marked public eviction by image URL. Then
set the status to `Queue` and call `retryPage`; `loadPage` already re-queues a `Ready` page whose file is gone
(`HttpPageLoader.kt:136-138`). Keep the plain decode retry for local and downloaded chapters, where the bytes cannot
change. If this is not done now, record it in `ISSUES.md`.

#### 7. Info: `decodeRetries` is never cleared, and every composed slot reads the whole map

`ReaderPageContent.kt:62`, `:101`

**Problem.** Outside the tests, entries are never removed. That means one `String` → `Int` entry per page on which
Retry was pressed, kept for the life of the process, across chapters and manga. The memory is bounded by the user's
presses (tens of bytes each), and a stale count changes nothing, because only a change of the value restarts an
effect. Reading a `SnapshotStateMap` in composition subscribes the reader to the whole map. So each press
recomposes every shown and preloaded slot, although none of their effects restarts. Both costs are negligible.

**Fix (optional).** Clear the chapter's keys when its loader is recycled (or in `ReaderModel.close`). Or hold the
counter in the slot (`remember(page) { mutableIntStateOf(0) }`) and pass it down to `PagePlaceholder`. The two halves
of a split page would then retry separately, which is acceptable.

#### 8. Info: the `InsertPage` flag in the key is not needed for uniqueness, and it restarts the page between halves

`ReaderViewers.kt:209`

**Problem.** The Response gives the reason for `page is InsertPage` in the key as keeping "the two halves of a split
page apart". They are never in the same Row, though: `pairable` excludes both from spreads, so each half is shown
alone. The effect of the flag is that turning from the first half to the second gives a new group for the same
image page. `LaunchedEffect(page)` cancels and restarts `loadPage`: `HttpPageLoader` drops the queued preloads and
queues them again. `rememberPageImage` starts again from the decoded-page cache, so there is no flash while the entry
is in the LRU. The result is correct; it is only extra churn.

**Fix.** None needed. If the churn matters, `key(pageKey(page))` alone keeps the page's state across its two halves.
Either way, correct the rationale in the Response.

#### 9. Info: one wait in the `Error` → Retry test waits for nothing, and the width test depends on two decode slots

`desktopApp/src/test/kotlin/app/komikku/desktop/reader/ReaderPageSlotTest.kt:197`, `:170`

**Problem.**
- `page-placeholder-0` tags both the error and the loading placeholder (`ReaderPageContent.kt:222`). So the wait
  after `page.status = Queue` is already true in the error state. The next assertion (`page-error` gone) still holds,
  because each `fetchSemanticsNodes` waits for the UI to go idle first. But the test does not check what its comment
  says ("`Queue` shows the placeholder").
- In the width test, the cancelled 1024 decode stays blocked in `latch.await()`, which a cancellation does not
  interrupt, and it holds one of `SkiaPageDecoder`'s two decode slots (`limitedParallelism(2)`). The 1536 decode
  needs the other one. With one slot, the test would time out at `opens.get() == 3`.

Both tests are deterministic today.

**Fix (optional).** Wait for `page-error` to be gone, or assert the progress indicator. Add a one-line comment on the
slot assumption, or release the gate for the cancelled decode before the next width change.

### Verdict

| Commit | Verdict |
|---|---|
| `2d3dad9dd9` retry decodes again | **Approved.** It closes 3. No loop, and no race with a decode in flight. Finding 6 (Low) is the case it does not cover: fix it or record it in `ISSUES.md`. |
| `1fbe2a5cee` a slot subtree per page | **Approved.** It closes 4 and adds no regression for split pages, animations, `onPageSize` or page changes (8 is Info). |
| `2d9a54d92a` tests | **Approved.** It closes 5 (9 is Info). |
| `5a5525a3b1`, `6af0cf7b41` docs | **Approved** (correct the rationale for the flag, 8). |

## Response to the follow-up check (Delivery Lead, 2026-12-02)

| Finding | Outcome |
|---|---|
| 6. Low: Retry decodes the same cached bytes | Not fixed now: a known limit, the same as on Android (not a regression). The fix needs a public eviction in `ChapterCache`, a `master`-owned file, so it goes to `master` as an Android fix with the parity work. Recorded in HANDOVER.md "Open". |
| 7. Info: the retry counter map is never cleared | Accepted: an entry per page retried, cleared with the decoded-page cache's tests; negligible. |
| 8. Info: the `InsertPage` flag in the key | Kept (harmless). The stated reason in finding 4's row is wrong: the two halves of a split page never share a spread; the flag only restarts `loadPage` when turning from one half to the other. |
| 9. Info: one wait already true; the width test needs two decode slots | Accepted for now; noted for the next change to `ReaderPageSlotTest`. |
