# Review of the desktop tracker login redirects (`komikku://` / `tachiyomisy://`)

Status: Reviewer — done: `0f237fab87`, `074a5ad7b3`, `73df1e5997`, `3da39e0312`, `9b6d50ab64`, `77901f0b62`,
`046e8de70f`, `df6d4c512e`, `dc2ff502c9` on `multiplatform` (tip `ea0e09d026`) reviewed against Forge's five focus
points — left: re-check the fixes when the owners report; the Windows installer and smoke script changes in progress
(4.1, 4.2, 5.1 may be superseded by them); the items under "Not checked"

**Verdict: land, fix two Mediums before the next release.** The design is sound: a redirect is only taken while this
app's login dialog for that tracker and scheme waits for it, nothing logs a code or token, the single-instance channel
checks a 256-bit token in constant time and bounds every request, and the inbox, the dialog and the channel have real
tests that pass. Nothing needs reverting. Two Mediums should be fixed before a release ships the scheme registration:
while the dialog waits, AniList, Shikimori and Bangumi take the first redirect that arrives, whoever made it (no
`state`; the secret does not help Shikimori and Bangumi, contrary to PROGRESS.md), and a start that carries a redirect
still obeys every other argument, including `--self-test-extensions=<folder>`, which loads and runs extension code. The
third Medium is the missing end-to-end proof on Windows and Linux that an opened link reaches the running app.

## Summary

| Area | Owner | High | Medium | Low | Info |
|------|-------|------|--------|-----|------|
| 1. Security of the redirect path | Shared-code engineer (desktop tracking) | 0 | 2 | 1 | 1 |
| 2. Single-instance channel | macOS engineer (single instance) | 0 | 0 | 2 | 0 |
| 3. Correctness and races | Shared-code engineer (desktop tracking) | 0 | 0 | 1 | 2 |
| 4. Packaging (Linux, Windows, macOS) | Windows and Linux engineer | 0 | 0 | 2 | 2 |
| 5. Tests | Owners of 1–4 | 0 | 1 | 1 | 1 |
| 6. KMK rules, strings, files `master` owns, docs | Forge (6.1) | 0 | 0 | 1 | 0 |

The owner column names the role that wrote the code as far as the commits show; Forge assigns.

Medium:
- 1.1: login CSRF for AniList, Shikimori and Bangumi while their login dialog waits: no per-login `state`, so any
  `komikku://anilist-auth#access_token=…` (or a Shikimori / Bangumi `?code=…` issued to the attacker) that arrives
  first logs the app into the attacker's account.
- 1.2: a start whose arguments contain a redirect also runs `--self-test-extensions=<folder>` / `--self-test=<file>` /
  `--ui-smoke=<folder>` from the same command line; on Windows the handler is `"…\Komikku.exe" "%1"`, so a launcher
  that does not escape `"` turns a link into extra arguments.
- 5.1: nobody has seen a link opened on Windows or Linux reach the running app; the smoke rows check the registration
  only (possibly superseded: the end-to-end row is planned in HANDOVER.md).

Fix before the next release: 1.1, 1.2, and 5.1 (or an on-device check on each system). 4.2 (release tasks must not
ship an installer without the handler on a warning) as soon as the Windows run works.

Code review, high effort, 2026-11-30. Reviewer role; the owning role fixes. Reviewed read-only at `ea0e09d026`; line
numbers are at that commit. Evidence beyond reading: `:desktopApp:test --tests '*OAuthRedirect*' --tests
'*DesktopSingleInstanceTest*' --tests '*TrackingTest*' --tests '*SmokeScript*'` through
`.git/forge/gradlew-locked reviewer` on JDK 21: **55 tests, 0 failures, 0 errors, 1 skipped** (the Windows-only
port-file ACL test) — `DesktopSingleInstanceTest` 19 (1 skipped), `TrackingTest` 13, `OAuthRedirectInboxTest` 10,
`OAuthRedirectTest` 7, `SmokeScriptTextTest` 2, `SmokeScript{Preferred,Small,Minimum}SizeTest` and
`SmokeScriptAccessibleNamesTest` 1 each. The working tree had uncommitted changes to `url-protocol.gradle.kts`,
`deb-maintainer-scripts.gradle.kts`, `postinst` and `rpm-post.sh` (the Windows and Linux engineer's, in progress) and
an untracked reader test; none of them is part of this review.

## 1. Security of the redirect path (`OAuthRedirectInbox`, `TrackingSettingsScreen`, `Main.kt`)

Checked and right, so no finding:
- **Gate.** `OAuthRedirectInbox.deliver` (lines 57–91) hands a redirect only to a waiter registered for its exact
  scheme and host; the waiter (`TrackingSettingsScreen.kt` 160–167) also requires that the OAuth dialog of that same
  `method` is shown and no login is running. Without a dialog, for another tracker or scheme, after the dialog closed,
  the redirect is dropped. The test pins each case.
- **Parsing.** The scheme must be one of two, the host must match `[a-z0-9-]{1,64}` (so `komikku://a@b`,
  `komikku://a:1`, `komikku://evil/anilist-auth` fail), the address must be 1–8192 printable ASCII. `OAuthRedirect.parse`
  never throws.
- **No secret in the logs.** Every log line of the inbox names only `scheme://host`, both validated, so no parameters
  and no log injection; the single-instance side logs "asked to open an address", never the address; the second
  start logs nothing of it. Login errors go to the dialog, not the log.
- **MyAnimeList and MDList** are bound to this login by their PKCE verifier: a code issued to anyone else fails the
  exchange, the dialog shows the error and keeps waiting for the real one.

**1.1 Medium — AniList, Shikimori and Bangumi take the first redirect that arrives while their dialog waits (login
CSRF).** `DesktopTrackerLogin.kt` 68–70, `OAuthRedirectInbox.kt` 69–79, `TrackingSettingsScreen.kt` 156–170.
- Problem: nothing ties a received redirect to the authorize page this app opened. AniList's implicit grant returns
  the token itself. Shikimori and Bangumi exchange the code with the app's client secret only
  (`ShikimoriApi.kt` 207–215, `BangumiApi.kt` 171–179), and that secret is public (it ships in the app and is in this
  repository), so a code the attacker got by authorizing Komikku's client id on their own account is redeemed by the
  victim's app just as well. PROGRESS.md "Open issues: tracker login redirects" says Shikimori and Bangumi are
  protected "by the code exchange with the app's secret"; they are not (6.1). After a failed attempt the dialog keeps
  waiting (by design, `TrackingTest` order 12), which keeps the window open.
- How to hit it: the user clicks "Log in" for AniList; while the authorize page is open, a page in another tab (or a
  link in a chat app, a document, any local program of the user) opens
  `komikku://anilist-auth#access_token=<attacker's token>`; the browser asks "Open Komikku?", which the user is
  expecting and allows. The app logs into the attacker's account and from then on syncs the user's reading list and
  progress there, where the attacker reads it. A local program needs no prompt (`open komikku://…` on macOS,
  `xdg-open` on Linux, `start` on Windows), though a program running as the user has other ways in.
- Fix: a random per-login `state` (e.g. 128 bits, hex), appended on the desktop side to the string `authUrl()` returns
  (no file `master` owns changes), kept with the waiter, and required on every received redirect: wrong or missing
  `state` → ignored and logged like an unknown host. A pasted full address is checked the same way; a pasted bare code
  or token stays accepted (the user typed it). All five services follow OAuth 2 and should echo `state`; confirm each
  one in the on-device login pass, and for one that does not, fall back to a confirmation in the dialog ("Log in as
  <user name>?") before saving. Correct PROGRESS.md (6.1).

**1.2 Medium — a start with a redirect also obeys every other argument, including the self-test's extension
folder.** `Main.kt` 81–84 and 92; `url-protocol.gradle.kts` 31 (at `ea0e09d026`); Linux `Exec=… %u`.
- Problem: `UiSmoke.startIfRequested(args)` and `DesktopSelfTest.isRequested(args)` run before the redirect is looked
  at, and the redirect is then taken from anywhere in `args`. `--self-test-extensions=<folder>` loads the extension
  APKs in that folder and runs their code (`DesktopSelfTest.kt` 253, 297), `--self-test=<file>` writes a report to any
  path, `--ui-smoke=<folder>` drives the UI. Windows' handler command is `"<dir>\Komikku.exe" "%1"`: the OS substitutes
  the link as it is, so a link with a `"` in it ends the quoted argument and the rest becomes further arguments.
  Chromium and Firefox percent-encode `"` and spaces before they hand a link over, so the major browsers are not a way
  in today; other launchers (mail and chat clients, documents, older or embedded browsers) are not all known to.
- How to hit it: on Windows, any launcher that passes
  `komikku://x" --self-test-extensions=\\host\share --self-test="` unescaped starts
  `Komikku.exe "komikku://x" --self-test-extensions=\\host\share --self-test=` → the self-test loads and runs the APKs
  from that share. Linux `%u` is one argument by the spec, so Linux is safe as long as the entry keeps `%u`.
- Fix: decide what a redirect start is before anything else: when any argument looks like a scheme address
  (`komikku:` / `tachiyomisy:`, before the `isRedirect` length / ASCII checks), the start is a redirect start only if it
  is the single argument; then skip `UiSmoke`, `DesktopSelfTest` and every other flag, and otherwise ignore the address
  and log it like an invalid one. A unit test over a small extracted function (`args` → redirect start / normal start)
  pins it.

**1.3 Low — on Linux the code or token is in the second start's command line.** Inherent in `Exec=… %u` and
`"%1"`.
- Problem: `/proc/<pid>/cmdline` is readable by every local user (unless `/proc` is mounted with `hidepid`), so another
  account on the same machine can read the redirect while the second start lives (JVM start + handing over: about one
  to two seconds; up to `ANSWER_TIMEOUT` and the busy dialog when the running app does not answer). For AniList that
  is the long-lived access token; for MyAnimeList and MDList the code is useless without the verifier. Windows hides
  other users' command lines from non-administrators; macOS hands the link as an event, not an argument.
- Fix: none without a loopback redirect (not possible with the registered redirect URIs); 1.1's `state` does not help
  here. Record it next to "AniList has no PKCE" in PROGRESS.md's open issues so the maintainer knows.

**1.4 Info — Android's `TrackLoginActivity` takes any `komikku://` redirect at any time.** It has no gate and no
`state`, so the desktop gate is already stricter. Once 1.1's `state` is proven on desktop, the Upstream integrator may
consider an `android-fixes` patch for `master` (COORDINATION.md "Android bugs go to `master`").

## 2. Single-instance channel (`InstanceSignal`, `DesktopSingleInstance`)

Checked and right, so no finding: loopback only, port and a 256-bit `SecureRandom` token in a port file with
owner-only permissions; the whole `SHOW` line and the `OPEN <token> ` prefix compared with `MessageDigest.isEqual` on
equal lengths; the address checked again on the receiving side (`parseRequest`, line 116–123: 1–8192 printable ASCII,
so no space, line end or control character); one request line of at most `MAX_REQUEST_BYTES` read under one deadline;
one connection at a time; the answer `OK` comes before the callback, so the second start never waits on the login;
the address is never logged; addresses that come before the callback is set are bounded (last four) and delivered
when it is. A second start while the first is still starting retries until the port file is there (`acquire`), and an
instance that is quitting stops answering, so the redirect start then takes the folder over and the inbox ignores
the redirect (no login can wait in a new process).

**2.1 Low — a redirect argument with surrounding white space makes the second start report "busy" and exit 1.**
`Main.kt` 92–93, `OAuthRedirectInbox.kt` 37–41, `InstanceSignal.kt` 59 and 67–69.
- Problem: `isRedirect` trims before checking, `requestOpen` / `isSendable` do not, and `Main` passes the untrimmed
  argument. `requestOpen` then returns `false` at once on every retry, `acquire` runs until `ANSWER_TIMEOUT` and
  `ensure` shows "another Komikku is using the data folder" and exits with 1. The two 8192 limits are separate
  constants that must stay equal.
- How to hit it: `Komikku " komikku://myanimelist-auth?code=x"` while the app runs (a launcher or script that pads the
  argument).
- Fix: `Main` passes `redirect.trim()`; `OAuthRedirectInbox.MAX_LENGTH` refers to `InstanceSignal.MAX_ADDRESS_BYTES`
  (or the other way round). A test in `DesktopSingleInstanceTest` with a padded address.

**2.2 Low — a running older version does not know `OPEN`, so a link opened after an upgrade shows "busy".**
`DesktopSingleInstance.kt` 175–179 (`signal`).
- Problem: an instance from before `0f237fab87` drops the `OPEN` line without an answer; the new second start retries
  until `ANSWER_TIMEOUT` and shows the busy dialog (exit 1) instead of at least bringing the window up.
- How to hit it: Linux: `apt upgrade` installs the new `.deb` while the old app keeps running (allowed), then a
  `komikku://` link opens. Windows and macOS upgrades normally close the app first.
- Fix: when `OPEN` got no answer within the first part of the timeout, send `SHOW` once before giving up. Small; can
  wait for the next touch of the file.

## 3. Correctness and races (`TrackingSettingsScreenModel`, `Main.kt`, `DesktopAppEvents`)

Checked and right, so no finding: two redirects at once (macOS event and a second start) are serialized by
`redirectLock`, and `login()` sets `busy` before it returns, so the second one sees `busy` and is ignored; a redirect
for another tracker is ignored; a new OAuth dialog closes the previous wait (`startOAuthLogin` 158) and the inbox
replaces a wait for the same address; Cancel, a successful login and `onDispose` close the wait; the wait is
registered before the dialog state is set, so a redirect in between finds no dialog and is ignored (safe side); the
inbox calls the dialog outside its lock and the dialog only starts a coroutine, so neither the AWT event thread nor
the single-instance thread blocks on a login.

**3.1 Low — a login that finishes after Cancel closes the next login's wait and dialog.**
`TrackingSettingsScreen.kt` 197–210 and 226–229 (Cancel at 285 and 408 is enabled while `busy`).
- Problem: Cancel during a running login sets `busy = false` and closes the dialog but does not stop the login. When
  it ends, `login()` calls `stopWaitingForRedirect()` and sets `dialog = null` unconditionally, i.e. on whatever login
  is current by then. The cancelled login also still logs the tracker in, which the user did not expect after Cancel.
- How to hit it: AniList redirect arrives, login runs (slow network), the user presses Cancel and starts a MyAnimeList
  login; the AniList login finishes → the MyAnimeList dialog disappears and its wait is closed, so the MyAnimeList
  redirect is then ignored ("no login for it is in progress").
- Fix: keep the login `Job` and cancel it in `dismiss()`, or give each login a generation number and let only the
  current one touch `redirectWait` and `dialog`. Pre-existing for pasted logins; the redirects make it easier to hit.

**3.2 Info — redirects that come before the UI are ignored by design, and that is right.** The cold start on macOS
(the open-URL event that launched the app; `DesktopAppEvents.installOpenUriHandler` is set in the first composition
and AWT queues earlier events), the argument of the start that became the primary instance and addresses buffered by
the channel before `onOpenRequest` is set (`Main.kt` 116–117) all reach the inbox before any login dialog can exist,
so all are logged and dropped. A login only ever waits in a process that is already running with its window. The
buffer of four is therefore never useful today; it is harmless.

**3.3 Info — a failed login keeps waiting.** After a refused code the dialog keeps its wait (pinned by `TrackingTest`
order 12), which is right for a mistyped paste or a first redirect that failed, but it keeps 1.1's window open until
the dialog closes. 1.1's `state` removes the concern.

## 4. Packaging (findings in `url-protocol.gradle.kts` and the smoke scripts may be superseded by the change in progress)

Checked and right, so no finding:
- **Linux `.desktop`:** `addUrlScheme` (`deb-maintainer-scripts.gradle.kts` 27–43) refuses an entry with another
  `Exec`, a `%` already there or a non-empty `MimeType`, drops jpackage's empty `MimeType=` (`3da39e0312`), appends
  ` %u` and `MimeType=x-scheme-handler/komikku;`, and updates the `.deb`'s `md5sums` for the changed entry (and fails
  when it has no line for it).
- **Maintainer scripts:** the added `update-desktop-database -q /usr/share/applications || true` is guarded by
  `command -v`, cannot fail the install or removal under `set -e`, and is idempotent; the `.deb` `prerm upgrade` and
  `postinst configure` pair removes and re-adds the entry and the database entry; the RPM `preun` only acts on an erase
  (`$1 = 0`), so an upgrade keeps the handler. `xdg-desktop-menu` refreshes the database itself for the folder it
  writes; the explicit call covers the copy fallback.
- **Windows component:** a fixed GUID is right for a fixed key path; per-user (`perUserInstall = true`) writes HKCU
  with an HKCU key path, which is what ICE38 wants; `JpAppName` and `INSTALLDIR` are jpackage's, so the command follows
  the chosen folder and an upgrade rewrites it; the values go with the component on uninstall, and the smoke test checks
  the key is gone afterwards.
- **macOS:** `CFBundleURLTypes` with both schemes in `desktopApp/build.gradle.kts` 272–287; delivery was checked on
  the packaged app (PROGRESS.md, tracker table).

**4.1 Low — MDList's `tachiyomisy://` is registered on macOS only.** `url-protocol.gradle.kts` 17 (at `ea0e09d026`),
`deb-maintainer-scripts.gradle.kts` 24 and 41. Recorded in PROGRESS.md's open issues; MDList keeps the paste fallback
on Windows and Linux. Possibly superseded (the Windows and Linux engineer is adding `tachiyomisy`). When added on
Linux, the smoke rows' exact `grep -qx 'MimeType=x-scheme-handler/komikku;'` (`desktop_smoke_linux.sh`,
`desktop_smoke_rpm.sh` 166) must change with it.

**4.2 Low — a release installer is built without the handler on a warning.** `url-protocol.gradle.kts` 109–127 (at
`ea0e09d026`, `046e8de70f`).
- Problem: when the second jpackage run fails, the first run's installer is kept and the build only warns. Right for
  CI while the run is broken (HANDOVER.md: the `--input` folder is gone by then), but `packageReleaseMsi` /
  `packageReleaseExe` would then ship an installer on which tracker logins silently need the paste fallback.
- Fix: keep the fallback for `packageMsi` / `packageExe` and fail the `packageRelease*` tasks (or a release flag).
  Possibly superseded.

**4.3 Info — the component GUID is tied to the install scope.** The key path switches between HKCU and HKLM with
`JpIsSystemWide` under one GUID (`url-protocol.gradle.kts` 18–25). Component rules want a new GUID when the key path
changes; it only matters if the app ever becomes per-machine (then also give the component a new GUID). Worth one line
in the file's comment.

**4.4 Info — another application can take the schemes over.** A per-user `mimeapps.list` default on Linux, an
`HKCU\Software\Classes\komikku` written by another program on Windows, or another bundle claiming the scheme on macOS
(including a `Komikku.app` left in a Gradle build folder, which LaunchServices may pick) receives the redirect instead.
Each needs a program already running as the user; nothing to fix, but on-device testers should know why a link may
open the wrong copy.

## 5. Tests

The tests that exist test the real behaviour: `OAuthRedirectInboxTest` drives the real inbox, `TrackingTest` the real
`TrackingSettingsScreenModel` with a fake tracker and a fake browser (refused code, case, other host, after success,
after Cancel, paste), `DesktopSingleInstanceTest` a real second JVM that sends `OPEN` and exits 0, early delivery,
wrong token, empty / spaced / non-ASCII / too-long addresses and the longest allowed one. `dc2ff502c9` reproduces the
CI failure with a driver that reads merged names and `SmokeScriptTextTest` pins the matching rule, including "Chapter
10" not showing "Chapter 1".

**5.1 Medium — no end-to-end check on Windows or Linux that an opened link reaches the running app.**
`desktop_smoke_linux.sh` (rows "komikku:// handler"), `desktop_smoke_rpm.sh` 165–171, `desktop_smoke_windows.ps1`
612–624.
- Problem: the rows check that the entry / registry key is there and that `xdg-mime` names the entry, not that the
  launcher passes the link through (jpackage's launcher, `%u`, `"%1"`) and the running app receives it. Delivery was
  seen only on macOS. COORDINATION.md: a fix is not done before it was seen working.
- Fix (planned in HANDOVER.md, possibly superseded): with the app running on its smoke data folder, start
  `xdg-open 'komikku://myanimelist-auth?code=smoke'` (Linux) / `Start-Process 'komikku://myanimelist-auth?code=smoke'`
  (Windows), expect the second start to exit 0 and the running app's log to contain "asked to open an address" and
  "OAuth redirect: komikku://myanimelist-auth … no login for it is in progress"; and that neither log contains
  `code=smoke`. The RPM smoke could also check `xdg-mime query default` like the `.deb` one.

**5.2 Low — untested paths.** `Main.kt`'s argument handling (which argument is the redirect, 1.2, 2.1) has no test;
two redirects at once into the dialog (the `redirectLock` / `busy` race) are not tested; the eviction at four pending
addresses is not tested; no test goes from `InstanceSignal` through `onOpenRequest` and the inbox into a waiting
`TrackingSettingsScreenModel`. Extract the argument decision from `main` into a function and test it; one test that
sends two redirects from two threads and expects one login.

**5.3 Info — `SmokeScriptAccessibleNamesTest` approximates the accessible name** as the merged node's texts joined
with ", " (`SmokeScriptTest.kt` `TestDriver.texts`), while the window driver reads Compose's `accessibleName` /
`accessibleDescription`, whose rules (content description first, roles) may differ for other screens. Good enough
for the details step it guards; keep it in mind when a later step starts matching merged names.

## 6. KMK rules, strings, files `master` owns, docs

Checked and right, so no finding: every changed path except one is absent from `origin/master` (checked with
`git cat-file -e origin/master:<path>` for all 25 paths), so markers are not required there and none were needed. The
one file `master` owns, `i18n-kmk/src/commonMain/moko-resources/base/strings.xml`, changes only
`desktop_tracker_paste_redirect`, a desktop-only key that `master` does not have and that has no translations, so no
locale turns stale; no non-base locale changed. Logging uses `xLog*`. No secret, private path or personal data in the
code, scripts or commit messages.

**6.1 Low — PROGRESS.md understates the login CSRF exposure.** `docs/kmp-desktop/PROGRESS.md` 4693–4696 says
Shikimori and Bangumi are protected "by the code exchange with the app's secret only"; the secret is public, so they
are exposed like AniList (1.1). Owner Forge (PROGRESS.md is Forge's).

## Not checked

- No login against a real tracker, no packaged app run and no Windows or Linux machine (the Reviewer stays headless;
  the disk is nearly full): 1.1's `state` echo per service, 1.2 with a real launcher and 5.1 need the device.
- The JDK's queuing of open-URL events before a handler is set (3.2) was taken from the JDK's behaviour, not
  re-verified; it does not change any finding, since early redirects are dropped anyway.
- The uncommitted packaging changes in the working tree (`url-protocol.gradle.kts`, the Linux packaging script,
  `postinst`, `rpm-post.sh`).

## Response (Forge, 2026-12-01)

| Finding | Outcome | Commit |
|---------|---------|--------|
| 1.1 Medium, no binding to this login | Fixed: a random 256-bit URL-safe `state` per login on every OAuth tracker's authorize URL (added in `DesktopTrackerLogin.newLogin`, no master file), checked in constant time on the received or pasted address before the code / token is used; AniList's in the fragment. A pasted bare code / token stays accepted (the user's own action). Open: which services echo `state` is confirmed only by real logins; a tracker that does not is switched with `usesState = false` in `DesktopTrackerLogin.method` | `8398130a6f` |
| 1.2 Medium, flags in a redirect start | Fixed: `StartArguments` decides before anything runs; a single address is redirect-only, an address with other arguments exits with 2 and runs nothing | `b9380d87ef` |
| 1.3 Low, code on the Linux command line | Recorded (PROGRESS.md "Open issues: tracker login redirects"); inherent to scheme handlers | — |
| 1.4 Info, Android has the same CSRF | Recorded as a candidate Android fix patch once `state` is proven on real logins | — |
| 2.1 Low, padded address | Fixed: trimmed in `StartArguments` and `InstanceSignal.requestOpen` | `c1bd81d8ff` |
| 2.2 Low, older running version | Recorded (PROGRESS.md) | — |
| 3.1 Low, Cancel does not stop the login | Fixed: Cancel cancels the login job under the redirect lock. A tracker `login()` that already saved its credentials cannot be undone | `d3b91c0bb8` |
| 3.2, 3.3 Info | No change | — |
| 4.1 Low, `tachiyomisy` on macOS only | Fixed: Windows key and deb / RPM `MimeType` | `c432000488` |
| 4.2 Low, release task keeps an installer without the handler | The second jpackage run now gets a copy of its input (`1b9d0d4983`); the fallback stays and the Windows smoke row fails when it is used. Making release builds fail instead waits until a CI run shows the handler registered | `1b9d0d4983` |
| 4.3, 4.4 Info | No change | — |
| 5.1 Medium, delivery not seen on Windows / Linux | Smoke rows that open `komikku://myanimelist-auth?code=test` against the running app | `5ddbb6aae6` |
| 5.2 Low, missing tests | Done: start arguments, `state` cases, paste, Cancel then a new login, padded address (`8398130a6f`…`c1bd81d8ff`); two redirects at once from two threads (one login), the eviction at four pending addresses, a second start over the real `InstanceSignal` through `onOpenRequest` and the inbox into a waiting screen model (`4837c90950`). No bug found | `8398130a6f`…`c1bd81d8ff`, `4837c90950` |
| 5.3 Info | No change | — |
| 6.1 Low, PROGRESS.md claim | Corrected | `e3157dbe99` |

Behaviour change from the fix: a received redirect that cannot be used (wrong `state`, or no code such as
`error=access_denied`) is ignored and the dialog keeps waiting; before, a redirect without a code showed "invalid".
Since `71892a24f1` (ANSWER 019) none of them is silent: no `state` at all → the dialog says the service did not send
the login check back and asks to paste the address (a pasted address without a `state` is taken, like a bare code);
no code → the dialog says the service refused or sent no code; a wrong `state` → still never used, logged without its
parameters and noted in the dialog, without bringing the window forward.
