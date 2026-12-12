# Onda updates for Android phones, tablets and TV

## Install and update Onda

1. Download the [latest Onda APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk) and [install it manually](../README.md#install) once on each device. If you're upgrading from 1.5.11 or earlier, install it over your existing copy to keep your library.
2. Starting with **1.5.12**, Onda checks for updates when you open it. It downloads new releases automatically over unmetered Wi-Fi or Ethernet.
3. When Onda prompts you, choose to install the update. If Android asks for permission, allow **Install unknown apps** for **Onda Live** and confirm the installation. This permission is separate from the one granted to your browser or file manager during initial setup.

## Set up publishing

The public [lp-rm/onda repository](https://github.com/lp-rm/onda) hosts both the source and Android releases. Anyone can read the code, download the APK and view the release notes. Keep signing keys, playlists and credentials outside the repository.

1. Use JDK 17, Android SDK 36 and Build Tools 35.0.0. Keep a secure backup of the original signing key. The script checks the APK against the certificate used for Onda 1.5.11.
2. For publishing, install [GitHub CLI](https://cli.github.com/) and run `gh auth login --hostname github.com --web` in PowerShell. Sign in through the browser with an account that can publish releases. Onda users need no GitHub account.

## Prepare and test

Run this in PowerShell from the project directory. Use plain text up to 400 characters for notes.

```powershell
.\tools\Publish-Onda.ps1 -Repository lp-rm/onda -Notes "Remember group searches and reorder favorite channels."
```

By default this runs the unit tests, builds the signed release with the repository address embedded, and prepares `Onda.apk` and `version.json` in `build\android-update\<versionCode>\`. Nothing gets published. Install the APK over the previous version and check that the library is intact.

## Publish a tested version

Make sure the default branch contains the tested source before you create the release. The script publishes only the APK and update manifest. Keep the same source, repository name and notes, then add `-Publish`.

```powershell
.\tools\Publish-Onda.ps1 -Repository lp-rm/onda -Notes "Remember group searches and reorder favorite channels." -Publish
```

The script [creates a GitHub release](https://cli.github.com/manual/gh_release_create) containing the APK and manifest. Check both [latest release links](https://docs.github.com/en/repositories/releasing-projects-on-github/linking-to-releases) in a signed-out browser.

- [Android APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk)
- [Update manifest](https://github.com/lp-rm/onda/releases/latest/download/version.json)

For each later update, increase `versionCode` and `versionName` in `app/build.gradle.kts`, then repeat the test and publish steps. Keep the repository name stable. The script records it locally in `.gradle\onda-updates-repo.txt` after the first publish. Existing installations keep checking the original address.
