Status: Upstream integrator — done: library category filter, MdList and companion log tag patches (the release tag and
page loader patches are retired, DECISION 028) — left: nothing

# Android fixes for `master`

Fixes for bugs that are on `master` (Android) too, found while porting to the desktop app (ANSWER 003, DECISION 004).
One bug per patch. Each patch is plain `git format-patch` output of one commit on top of `master`
`15610e67e4a13e20f104bc515923ddcdc6a92fdc`; its last lines carry that commit as
`base-commit: 15610e67e4a13e20f104bc515923ddcdc6a92fdc`.

Apply on `master`:

```bash
git am --3way docs/kmp-desktop/android-fixes/<name>.patch
```

The patches have no leading "Applies to master …" line: `git am` reads the file as a mailbox and takes such a line as
the start of a message without headers, then stops with `fatal: empty ident name (for <>) not allowed`. The
`base-commit:` trailer names the commit instead. Every patch was checked with `git am --3way` on a detached
`origin/master`; the result is identical to the commit it was made from. The patches are exported with
`--no-signature` (the default signature line names the local git build). Blank context lines in a patch are a single
space, so the `.editorconfig` here keeps editors from trimming them.

Gates for each patch, run in a separate `master` checkout: `spotlessApply`, `spotlessCheck`, `:app:compileDebugKotlin`
and the patch's tests. The new tests were written before the fix.

## `library-update-category-filter.patch`

`fix(library): Stop updating only the Default category when refreshing under a category filter`

- **Bug:** with a category filter that includes categories, the library shows one ungrouped page (a placeholder
  category with id 0), but `LibraryScreenModel.State.groupType` keeps the preference (by default `BY_DEFAULT`).
  `LibraryTab`'s refresh passes the shown category to `LibraryUpdateJob` when `groupType` is `BY_DEFAULT`, so it
  passes the placeholder, and the job updates the manga in category 0, the Default category.
- **On Android:** filter the library by a category, then pull to refresh or use "Update category": the snackbar says
  the category is updating, but only the manga in the Default category are updated (none of the filtered ones,
  unless they are also in Default).
- **Reproduced on `master`:** by reading the code path (`LibraryScreenModel` grouping, `LibraryTab.onClickRefresh`,
  `LibraryUpdateJob.addMangaToQueue`); not run on a device.
- **Fix:** the state exposes `effectiveGroupType`, the grouping actually shown (ungrouped under a category filter with
  included categories, otherwise the preference), and the refresh uses it. The refresh then starts the same update
  as any ungrouped page: the whole library, following the "update library" grouping setting, not only the filtered
  entries. Updating only the filtered entries would be a new behaviour and is left to the maintainer.
- **Test:** new `app/src/test/.../ui/library/LibraryScreenModelStateTest.kt`, four cases for `effectiveGroupType`
  (filter with included categories over `BY_DEFAULT` and over `BY_SOURCE`, no filter, filter without included
  categories). Before the fix it did not compile (the property did not exist). The wiring in `LibraryTab` is a
  Composable and is covered by the compile only.
- **Gates:** `:app:testDebugUnitTest --tests '…LibraryScreenModelStateTest'` 4 tests, 0 failed; `spotlessApply`,
  `spotlessCheck`, `:app:compileDebugKotlin` successful.

## `mdlist-missing-source.patch`

`fix(mdlist): Look up a missing MangaDex source again instead of until a restart`

- **Bug:** `MdList` held `MdUtil.getEnabledMangaDex()` in a `by lazy`, so a `null` (no enabled MangaDex source at
  the first use) was kept for the whole session.
- **On Android:** sources load asynchronously (`AndroidSourceManager` collects the installed extensions in a
  coroutine), so MDList used before MangaDex is loaded at startup (a library update refreshing tracks, for
  example), or before MangaDex is installed or enabled, fails with "Mangadex not enabled" on every refresh, search
  and metadata lookup until the app restarts.
- **Fix:** a `null` is no longer cached; a found source still is. The change is the same text as the `multiplatform`
  branch's commit `7aee688539` (comment included), so merging `master` into `multiplatform` after this patch needs
  no resolution in that block.
- **Test:** a new case in `app/src/test/.../track/mdlist/MdListTest.kt`: `getEnabledMangaDex()` returns `null` and
  then a source; the first `refresh` throws `MangaDexNotFoundException`, the next two reach the source, and the source
  is looked up twice in all (kept once found). Before the fix the second `refresh` threw `MangaDexNotFoundException`
  (the cached `null`).
- **Reproduced on `master`:** by the unit test; not run on a device.
- **Gates:** `:app:testDebugUnitTest --tests '…MdListTest'` 2 tests, 0 failed; `spotlessApply`, `spotlessCheck`,
  `:app:compileDebugKotlin` successful.

## Local branches

The commits are on local branches of the `master` checkout used for the gates (never pushed):
`fix/library-update-category-filter`, `fix/mdlist-missing-source` (and `fix/app-release-odd-tag`, retired).

`app-release-odd-tag.patch` is retired (DECISION 028): `master`'s updater rewrite (`ef838f3420`) skips a release whose
tag cannot be compared; the merge of `master` took `master`'s `GetApplicationRelease.kt` and deleted the patch.

`httppageloader-race.patch` is retired (DECISION 028): `master`'s `6b5e905755` loads a page only under that page's
lock, which covers the race; the merge of `master` `ef838f3420` took `master`'s `HttpPageLoader.kt` and deleted the
patch. The desktop `HttpPageLoaderRaceTest` keeps covering the race on that file.

## `log-tag-companion.patch`

`fix(log): Tag a log line from a companion object with its class instead of Companion`

- **Bug:** `exh.log` derives a log line's tag from the class of the object that calls `xLog*`. Called from a Kotlin
  `companion object`, that class is `Foo$Companion`, so the tag is `Companion`, and lines from different classes
  share that tag.
- **On Android:** the log viewer and logcat show `Companion` instead of the class for every such line; found on the
  desktop app (`SingleInstance` logged as `Companion`, macOS on-device pass).
- **Fix:** a class named `Companion` is tagged with its enclosing class, in the XLog path and in the
  `android.util.Log` fallback; a named companion (`companion object Registry`) keeps its own name. On `multiplatform`
  the same block is already in `core/common/.../exh/log/Logging.kt` (`5a055cba6e` and `be9ef50240`, which checks the
  simple name before asking for the enclosing class), byte-identical, so the merge of
  `master` that brings this fix back needs no resolution.
- **Test:** new `core/common/src/test/kotlin/exh/log/LoggingTagTest.kt` (a capturing XLog `Printer`): a class, its
  companion, an error logged from its companion, a named companion. Before the fix the companion case failed with
  `Companion`. The `android.util.Log` fallback is not covered (the module's unit tests have no default Android values).
- **Gates:** `:core:common:testDebugUnitTest --tests exh.log.LoggingTagTest`; `spotlessApply`, `spotlessCheck`,
  `:app:compileDebugKotlin` successful.
