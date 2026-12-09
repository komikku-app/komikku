Status: Test and release engineer — done: .deb, .rpm, .tar.gz, .dmg (Apple silicon) opened and compared; .msi / .exe compared through CI logs and the smoke test's install log — left: the .msi / .exe binaries (no MSI tool here), the macOS Intel .dmg, the Windows .exe install

# Installer contents before and after Compose Multiplatform 1.13.0

INSTRUCTION 035 asks whether any installer lost a customisation when merge 3 moved the desktop app from Compose
Multiplatform 1.12.2 to 1.13.0, also where its package job is green. The 1.13.0 Gradle plugin stopped passing jpackage a
`--resource-dir` on Windows (run 24's `packageExe` guard; fixed in `f9f61c99b1`), so each installer's contents were
compared with the last 1.12.2 build.

| Build | Run | Head | Compose |
|---|---|---|---|
| Before | 23 (`48369200986`) | `4c5bc40028` | 1.12.2 |
| After, Linux and macOS | 24 (`48425612178`) | `2e12d41197` | 1.13.0 |
| After, Windows | 25 (`48431164694`) | `f200e240fa` (with `f9f61c99b1`) | 1.13.0 |

Customisations looked for (from `desktopApp/build.gradle.kts` and `desktopApp/packaging/**`):

- all: the icon files (`icons/komikku.png`, `.ico`, `.icns`), launcher config (`Komikku.cfg`, the `-Dkomikku.*` JVM
  options), the bundled runtime;
- Linux: the menu entry `/opt/komikku/lib/komikku-Komikku.desktop` with `Categories=Graphics;Viewer;`,
  `Exec=… %u` and `MimeType=x-scheme-handler/komikku;x-scheme-handler/tachiyomisy;`; our `postinst` / `prerm` in
  the .deb; our `%post` / `%preun` in the .rpm (jpackage's `%pre` kept);
- Windows: the `KmkUrlProtocol` / `KmkUrlProtocol_tachiyomisy` components (HKCU `Software\Classes\komikku` and
  `\tachiyomisy`), Start menu and desktop shortcuts, per-user install, removal of all of it on uninstall;
- macOS: `CFBundleURLTypes` (`komikku`, `tachiyomisy`) in `Info.plist`, bundle ID `app.komikku`, category, the icon;
  entitlements only when signed (CI builds are not signed, and `build.gradle.kts` sets no entitlements file).

## Summary

**No customisation was lost.** In every installer compared, everything we add (icons, menu entry with the URL
handlers, maintainer scripts and scriptlets, `Info.plist` URL types, the Windows registry components and shortcuts,
the launcher's JVM options) is byte-for-byte or line-for-line the same as in the 1.12.2 build. The only content
changes are the dependency jars that Compose 1.13.0 brings (the same set on every platform, listed under Windows) and
a smaller Skia library (`libskiko-linux-x64.so` 29.6 MB → 19.7 MB with Skiko 0.150.2 → 0.156.1). The Windows build
needed `f9f61c99b1`; Linux and macOS needed nothing, as their customisations do not go through jpackage's
`--resource-dir` (Linux: the `.deb` is repacked and the `.rpm` rebuilt after jpackage; macOS: Compose writes the
`Info.plist` itself).

| Installer | Compared how | Verdict |
|---|---|---|
| `.deb` | opened (control, scripts, data list, menu entry, icon, launcher config) | kept |
| `.rpm` | opened (`rpm -qp --scripts`, requires, file list, menu entry, icon, launcher config) | kept |
| `.tar.gz` | file list | kept (no customisation of its own beyond the app image) |
| `.dmg` Apple silicon | mounted (Info.plist, app tree, runtime tree, icons, launcher config, signature, licence) | kept |
| `.dmg` Intel | — | not checked |
| `.msi` | CI logs, smoke test rows, msiexec install log, installed files | kept |
| `.exe` | CI log only | kept as far as the log shows; not installed by CI |

## Linux (.deb, .rpm, .tar.gz) — run 23 against run 24

- **.deb control archive**: same members (`control`, `preinst`, `postinst`, `prerm`, `postrm`); `postinst` and `prerm`
  identical to each other across runs and to `desktopApp/packaging/linux/postinst` / `prerm`; `preinst` and
  `postrm` (jpackage's) identical. `control` differs only in `Installed-Size` (287,189 → 279,173 KiB); `Depends`
  (with `xdg-utils`), `Section: graphics`, package name unchanged.
- **.rpm**: `%pre` (jpackage's), `%post` and `%preun` (ours, `rpm-post.sh` / `rpm-preun.sh`) identical; requires
  identical (`/bin/sh`, `xdg-utils`, rpmlib); header differs only in size and build date/host.
- **Menu entry** `/opt/komikku/lib/komikku-Komikku.desktop`, the same in the .deb and the .rpm and across runs:
  `Exec=/opt/komikku/bin/Komikku %u`, `Icon=/opt/komikku/lib/Komikku.png`, `Categories=Graphics;Viewer;`,
  `MimeType=x-scheme-handler/komikku;x-scheme-handler/tachiyomisy;`.
- **Icon** `/opt/komikku/lib/Komikku.png`: same SHA-256 in both runs and both packages, equal to
  `desktopApp/icons/komikku.png`.
- **File lists** (.deb data, .rpm payload, .tar.gz): apart from jars, the same paths and modes in all three; sizes
  differ only for `Komikku.cfg` (the jar classpath) and `libskiko-linux-x64.so`. The `runtime/` tree is unchanged.
  Jars: the same renames as on Windows (184 → 186 jars). `skiko-awt-runtime-all-0.156.1` is a 293-byte jar (as was
  `skiko-awt-runtime-linux-x64-0.150.2`): the natives still come only as `libskiko-linux-x64.so`, so no other
  platform's Skia library is shipped.
- **Launcher config** `Komikku.cfg`: every non-classpath line identical (main class, `-Dkomikku.*`,
  `-Dskiko.library.path=$APPDIR`, `-Dcompose.application.resources.dir`).
- **Run 24's Linux smoke test** passes the same rows as run 23's, among them the menu entry installed and removed,
  `xdg-mime query default` finding `komikku-Komikku.desktop` for both schemes and none after removal, the
  `komikku://` redirect reaching the running app, and the .rpm install / upgrade / erase rows.

Verdict: **.deb, .rpm, .tar.gz: customisation kept.**

## macOS (.dmg, Apple silicon) — run 23 against run 24

- **`Info.plist`**: identical, including `CFBundleURLTypes` (`app.komikku.tracker-login`: `komikku`, `tachiyomisy`),
  `CFBundleIdentifier` `app.komikku`, `LSApplicationCategoryType` `public.app-category.entertainment`,
  `CFBundleIconFile`, copyright. The runtime's `Info.plist` is identical too.
- **Icon** `Contents/Resources/Komikku.icns`: same SHA-256, equal to `desktopApp/icons/komikku.icns`. The volume icon
  (`.VolumeIcon.icns`) of run 24 is the same file; the DMG background (`.background/background.tiff`) is identical.
- **App tree** (outside `runtime/`): the same non-jar files (launcher, `PkgInfo`, `_CodeSignature`,
  `Komikku.cfg`, `libskiko-macos-arm64.dylib`, `resources/`); jars as on Windows; `runtime/` tree identical.
- **Launcher config**: every non-classpath line identical (including `-Xdock:name=Komikku`).
- **Signature**: ad-hoc in both (CI has no signing identity), identifier `app.komikku`, no entitlements in either;
  sealed resources 388 → 390 files (the two new jars).
- **Licence** shown on mount: the same Apache 2.0 text.
- **Not compared**: the volume's `.DS_Store` (Finder window layout) differs by hash and was not decoded; the macOS
  smoke test does not check the URL scheme, so it was checked only through `Info.plist`.

Verdict: **.dmg (Apple silicon): customisation kept.** The Intel `.dmg` was not opened (bandwidth and the time
window); it is built by the same configuration.

## Windows (.msi, .exe) — run 23 against run 25

No MSI tool is available here, so the binaries were **not** opened. Compared instead:

- **Package job log** (`Package (windows-2022)`): in both runs `packageExe` and `packageMsi` finish without the
  url-protocol step's `warning: … jpackage with the komikku:// main.wxs …`. That warning is what a branch build prints
  when the second jpackage run fails or its log lacks `(loaded from main.wxs)` (the step writes that log to a file,
  not to the job log), so its absence means the second run used our main.wxs for both installers. Same three
  files uploaded (`.msi`, `.exe`, `SHA256SUMS.txt`); artifact 346.8 MB before, 345.2 MB after.
- **Smoke test** (`Smoke test (windows-2022)`, installs the `.msi` per user): the same 39 rows pass in both runs,
  among them `komikku:// handler registered` and `tachiyomisy:// handler registered` (`"…\Komikku.exe" "%1"`), the
  Start menu and desktop shortcuts, the redirect start through the registered handler reaching the running app
  (single instance), and on uninstall `launcher removed`, `no HKCU\Software\Classes\komikku`, `no …\tachiyomisy`.
- **msiexec install log** (in the smoke artifact): the named (non-file) components are identical in both runs:
  `KmkUrlProtocol`, `KmkUrlProtocol_tachiyomisy`, two shortcut components, the folder-creation and two removal
  components, `DefaultFeature`. The file components differ only where jars were renamed.
- **Installed files** (smoke artifact's `installed-files.txt`, 477 → 479 entries): only jar changes from the
  dependency move: the Compose jars 1.12.2 → 1.13.0, `runtime*` 1.12.1 → 1.13.1, `material3-desktop`
  1.11.0-alpha03 → 1.13.0, new `material3-ripple-desktop` and `ui-skiko-desktop`, `collection-jvm` 1.5.0 → 1.6.0,
  `savedstate*` 1.4.0 → 1.5.0, `poko-annotations` 0.21.2 → 0.23.1, and `skiko-awt-runtime-windows-x64-0.150.2`
  replaced by **`skiko-awt-runtime-all-0.156.1`**. No non-jar file appeared or disappeared (launcher, `runtime\`,
  `app\Komikku.cfg` are there in both).

Verdict: **.msi: customisation kept** (URL scheme registration and its removal, shortcuts, per-user install,
single instance, all seen working on the installed app). **.exe: kept as far as the build log shows** (same
second-jpackage step, no warning); it is not installed by any CI job, so its registration was not seen working.
The installers' binary contents (icon resource, WiX tables) were not compared.

`skiko-awt-runtime-all` replaces the per-platform runtime jar on every platform; on Linux it is a 293-byte jar
without natives (see above), so it does not add other platforms' libraries.
