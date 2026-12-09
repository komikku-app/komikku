Status: Test and release engineer — done: Windows (.msi from the CI logs and the smoke test's install log) — left: .deb, .rpm, .tar.gz, .dmg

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

Note for the Windows and Linux engineer: `skiko-awt-runtime-all` is a new artifact name in the app's classpath
(Compose 1.13.0 pulls it instead of the per-platform runtime jar); if it carries the natives of every platform, each
installer ships the others' Skia libraries. Checked in the Linux list below.
