Looking to report an issue/bug or make a feature request? Please refer to the [README file](https://github.com/komikku-app/komikku#issues-feature-requests-and-contributing).

---

Thanks for your interest in contributing to Komikku!


# Code contributions

Pull requests are welcome!

If you're interested in taking on [an open issue](https://github.com/komikku-app/komikku/issues), please comment on it so others are aware.
You do not need to ask for permission nor an assignment.

[ISSUES.md](ISSUES.md) lists known problems in the code that nobody has fixed yet, each with where it is, how to hit it and what a fix looks like. It's a good place to start, and if you fix one, remove its entry in the same pull request.

## Prerequisites

Before you start, please note that the ability to use following technologies is **required** and that existing contributors will not actively teach them to you.

- Basic [Android development](https://developer.android.com/)
- [Kotlin](https://kotlinlang.org/)

### Tools

- [Android Studio](https://developer.android.com/studio)
- Emulator or phone with developer options enabled to test changes.

## Getting help

- Join [the Discord server](https://discord.gg/85jB7V5AJR) for online help and to ask questions while developing.

## Pull request template

Fill in the [pull request template](.github/pull_request_template.md), checkboxes included. The "I wrote or personally reviewed every line" checkbox is machine-checked: a first-time contributor's PR without it ticked gets the `needs-template` label and a comment asking to complete it, and the label comes off once the box is ticked.

## AI policy

AI-assisted contributions are welcome. AI-*driven* ones are not:

- A human must have **written or personally reviewed every line** of the PR and be able to answer review comments about it. "The agent wrote it, I skimmed it" does not count.
- **Unattended agent submissions**, PRs fired at this repository by coding agents (Jules, Devin, OpenHands and the like) without a human shaping and checking the result, are **closed automatically** by the triage workflow, on sight. Their fingerprints (agent names, session ids, or bare commit hashes in the title) are matched by [`.github/workflows/pr_triage.yml`](.github/workflows/pr_triage.yml).
- **Commits carrying AI co-author trailers** (`Co-Authored-By: Claude/Copilot/…`) or "Generated with …" markers are rejected the same way: a leftover trailer is the tell that nobody proofread the output. Squash them out before opening the PR.
- Repeat offenders get blocked from the organization.

These checks apply to contributors with no merged pull request here yet. This is not hostility toward AI tooling; much of this project is built with it. It is the difference between a contribution someone stands behind and unreviewed output pointed at volunteer maintainers, whose review time is better spent on contributors who did the work.

# Translations

Translations are done externally via [Weblate](https://hosted.weblate.org/engage/komikku-app/). See [our website](https://komikku-app.github.io/docs/contribute#translation) for more details.


# Forks

Forks are allowed so long as they abide by [the project's LICENSE](https://github.com/komikku-app/komikku/blob/master/LICENSE).

When creating a fork, remember to:

- To avoid confusion with the main app:
    - Change the app name
    - Change the app icon
    - Change or disable the [app update checker](https://github.com/komikku-app/komikku/blob/master/app/src/main/java/eu/kanade/tachiyomi/data/updater/AppUpdateChecker.kt)
- To avoid installation conflicts:
    - Change the `applicationId` in [`build.gradle.kts`](https://github.com/komikku-app/komikku/blob/master/app/build.gradle.kts)
- To avoid having your data polluting the main app's analytics and crash report services:
    - If you want to use Firebase analytics, replace [`google-services.json`](https://github.com/komikku-app/komikku/blob/master/app/src/standard/google-services.json) with your own
    - If you want to use ACRA crash reporting, replace the `ACRA_URI` endpoint in [`build.gradle.kts`](https://github.com/komikku-app/komikku/blob/master/app/build.gradle.kts) with your own


### Supporting Cloud Sync - Google Drive Implementation
1. Go to [Google Cloud Console](https://console.cloud.google.com)
2. Create a new project
3. Go to API & Services -> Library -> Google Drive API and click enable
4. Go to API & Services -> Oauth consent screen
5. Create it, fill in the app name, user support email, and developer contact information
6. In the next screen, click add or remove scopes, and add the `.../auth/drive.appdata` and `.../auth/drive.file` scopes
7. Don't add any test users and go back to the dashboard
8. Click publish
9. Go to API & Services -> Credentials
10. Click Create credentials -> Oauth client ID
11. Select Android, give it a name, and set `eu.kanade.google.oauth` as the package name
12. To get the SHA-1 key, run `keytool -printcert -jarfile app-standard-universal-release.apk` on your apk, and copy the listed SHA-1
13. Expand advanced settings, and enable Custom URL scheme
14. After that just download the json, name it to `client_secrets.json` and put it in `app/src/main/assets/`
