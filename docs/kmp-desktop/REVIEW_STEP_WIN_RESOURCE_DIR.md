# Review: jpackage resource folder on Windows under Compose Multiplatform 1.13.0 (`f9f61c99b1`)

Status: Reviewer — done: the fix in `desktopApp/packaging/windows/url-protocol.gradle.kts`, the plugin bytecode of
1.12.2 and 1.13.0, the Linux packaging script — left: run 25's Windows package and smoke jobs (in progress while this
was written).

The commit was first `e61e1ae623` locally and was pushed as `f9f61c99b1`, with the same change to the packaging file.

**Verdict: approve.** The reading of the plugin is right. In 1.13.0, Compose no longer passes `--resource-dir` when it
builds an installer from an app image, on any OS. The remaining `--resource-dir` belongs to the app-image step, which
the URL protocol step does not touch, and nothing else carries resources to the installer step, so the added
`--resource-dir` cannot conflict. The `.msi` takes the same path. The Linux script does not depend on the folder; only
its header's reasoning is out of date (Low, a comment).

| # | Severity | Finding |
|---|----------|---------|
| 1 | Info | The bytecode confirms it: 1.13.0's `makeArgs` lost the installer branch's `--resource-dir jpackageResources`; the one left (offset 81) is only for building an app image |
| 2 | Info | No other way of passing resources in 1.13.0, so no conflict; the `.msi` works the same |
| 3 | Low | `deb-maintainer-scripts.gradle.kts`'s header still says Compose passes its own `--resource-dir` "after any extra argument"; under 1.13.0 it passes none to `packageDeb` / `packageRpm`. The script itself does not depend on it |
| 4 | Info | macOS: 1.13.0 no longer gives the installer step `product-def.plist` (Mac App Store `.pkg` only); our DMG is unaffected |
| 5 | Info | The fix's own checks still guard the result: "(loaded from main.wxs)" in jpackage's log, a release fails without it, and the Windows smoke test checks the registration |

## 1. The plugin, 1.12.2 vs 1.13.0

`javap -c -p` of `org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask` (and its `Kt` /
`WhenMappings` classes) from `compose-gradle-plugin` 1.12.2 and 1.13.0 in the Gradle module cache:

- **1.12.2** has two `--resource-dir` strings in `makeArgs`:
  - offset 81, after `--input libsDir` and `--runtime-image`;
  - offset 851, in the installer branch after `--app-image`, `--install-dir` and `--license-file`.
  Both pass `jpackageResources`.
- **1.13.0** keeps only offset 81. The branch structure around it is the same in both:
  `if (targetFormat == AppImage || appImage.getOrNull() == null)` → `--input`, `--runtime-image`, `--resource-dir`.
  So that one is used only when jpackage builds an app image (`createDistributable`), or an installer with no
  prebuilt app image. Compose's package tasks pass `--app-image` (from `createDistributable`) and take the other
  branch. In 1.13.0 that branch goes from `--license-file` straight to the `propertyFilesDir` / file-association
  arguments, with no `--resource-dir`. That matches run 24's message and the Response's reading.
- **What the folder holds.** `jpackageResources` is filled in `prepareWorkingDir`: cleared, and on macOS only
  `Info.plist` and `product-def.plist` are written. On Windows and Linux it was always empty. So under 1.12.2 the
  script replaced an empty folder, and under 1.13.0 it adds one. Same result: jpackage's resources are only our
  `main.wxs`.

## 2. No conflict, and the `.msi`

- **Nothing else carries resources.** Only `AbstractJPackageTask` contains `--resource-dir` or reads
  `jpackageResources`, in both versions. The 1.13.0 installer branch has no other resource-like argument;
  `--app-content` is only for the macOS provisioning profile.
- **The `.msi`.** `packageMsi` and `packageReleaseMsi` are in the same task set and run the same code. Their argument
  files come from the same branch, so they also have no `--resource-dir`, and both get ours.
- **The `--input` copy.** The installer arguments have `--app-image` and no `--input`, so `inputProblem` stays
  `null`, and the `--app-image` path is checked as one of the `pathOptions`. Same as under 1.12.2.
- **One `--resource-dir`.** The appended option comes after Compose's arguments. jpackage keeps the last
  `--resource-dir`, and there is no other one now.

## 3. Low: the Linux script's header

`desktopApp/packaging/linux/deb-maintainer-scripts.gradle.kts:8-9` says that Compose passes jpackage its own
`--resource-dir` after any extra argument (jpackage keeps the last), "so jpackage cannot be given the scripts as
templates". Under 1.13.0, `packageDeb` / `packageRpm` get no `--resource-dir`, so that reason no longer holds.

The script does not rely on it. It unpacks and rebuilds the `.deb`, and edits the RPM spec in `--temp` and runs
`rpmbuild` again. Its checks of jpackage's scripts and of the menu entry still fail loudly when jpackage changes. So
the Ubuntu package job's green on run 24 is expected.

Fix: date the sentence ("up to Compose Multiplatform 1.12"), as the Windows header now does. Templates through
`freeArgs` (`--resource-dir` with `postinst` / `prerm` templates) would now be possible, but the current approach also
covers the RPM and the `.desktop` entry. There is no reason to switch.

## 4. Info: macOS

In 1.13.0 the macOS installer step also loses `--resource-dir`. `Info.plist` is still used where it matters, in the
app-image step (offset 81). `product-def.plist`, which Compose writes only for `macAppStore`, would no longer reach a
`.pkg`. We build DMGs and no App Store package, so nothing changes for us. It is worth knowing if a `.pkg` is ever
added.

## 5. What still guards the result

- **The fix itself.** It only appends `--resource-dir <our folder>` when none was found (`url-protocol.gradle.kts:172-175`).
  It removes the check that turned a missing folder into a failure, but the following still catch a wrong result:
  - The second run must log "(loaded from main.wxs)"; otherwise it counts as a failure.
  - A release task, or `-Pkomikku.requireUrlProtocol=true`, then fails and deletes the installer.
  - A branch build keeps the plain installer and warns, and the Windows smoke test fails on the missing registration.
  So a later Compose that passes a folder again, or passes resources some other way, is still noticed.
- **The header comment** (`:8-11`) is updated. Its line "folder holding it and, as --input, a copy of the" now breaks
  early, which is cosmetic.
- **Not shown yet.** Run 25 (48431164694) was still running its four package jobs when this was written. The fix is
  proven when `Package (windows-2022)` passes, the log shows "(loaded from main.wxs)", and the smoke test finds the
  `komikku://` registration.

## Checks

- `javap -c -p` of the two plugin jars, as in 1. Disassembly and extracted classes in a scratch folder, deleted
  afterwards.
- No Gradle run: the change runs only on Windows, so run 25 is the test.
