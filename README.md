# Onda Live

Onda Live plays live channels from your own M3U playlist or Xtream Codes account. The Android build includes a remote-first interface for Android TV and Google TV. The LG and Samsung versions use their TV platforms’ media players.

## Downloads and compatibility

| Platform | Download or build | Target |
| --- | --- | --- |
| Android phones and tablets | [Latest Onda APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk) | Android 7.0 or later |
| Android TV and Google TV | [Same Onda APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk) | Devices running Android TV or Google TV on Android 7.0 or later |
| LG webOS TV | [Build the LG packages](#build-from-source) | Targeting webOS TV 5.x and later, generally 2020 models onward |
| Samsung Smart TV | [Build and sign the Tizen app](#samsung-tizen) | Targeting Samsung Tizen 4.0 and later, generally 2018 models onward. Sign for your device before installing. |
| Windows PC | [Build the x64 and ARM64 apps](#build-from-source) | 64-bit Windows 10 or 11 |

The LG package choices set the resolution of the **menus**. Video quality depends on the TV and stream. For a brand that sells TVs with different systems, use the row for the operating system shown in the TV settings. [LG model years](https://webostv.developer.lge.com/develop/specifications/web-api-and-web-engine) · [LG graphics and video resolution](https://webostv.developer.lge.com/develop/specifications/app-resolution) · [Samsung model years](https://developer.samsung.com/smarttv/develop/specifications/web-engine-specifications.html)

GitHub releases provide the Android APK. To install on Windows, LG or Samsung, download the source and build the package locally.

## Install

### Windows

1. Follow the [Windows build steps](#build-from-source). In `build/desktop`, choose the x64 ZIP for most Intel or AMD PCs, or ARM64 for Windows on Arm. Check **Settings → System → About → System type** if you’re unsure.
2. Right-click the ZIP, choose **Extract All**, and open **Onda Live.exe** in the extracted folder. Keep the extracted files together. This is a portable, unsigned build.
3. Choose **Add playlist** and connect with **Xtream Codes** or add an **M3U** URL or file. Choose **Remember on this PC** to keep the playlist between sessions. Windows encrypts the saved library for your account.

The Windows player supports HLS, MPEG-TS, and compatible MP4 streams. During playback, use **F** for fullscreen and **M** to mute. Use **Esc** to close a panel or return to the channel list.

### Android phones and tablets

1. Download the [latest APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk) on the phone or tablet.
2. Open the downloaded file. If prompted, allow installs from the app that opened it, then tap **Install**.
3. Open **Onda Live** and choose **Add playlist**. [Android installation help](https://support.google.com/pixelphone/answer/7391672)

### Android TV and Google TV

Use the [same APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk). Copy it to the TV or a USB stick and open it with a TV file manager. If prompted, grant that file manager permission to install apps. On TVs that support ADB, pair or connect from your computer and run the command below in the download folder. **Onda Live** appears in the TV app launcher. Use the arrow keys and OK to browse and select channels. [ADB setup](https://developer.android.com/tools/adb)

```powershell
adb install -r Onda.apk
```

### Android updates

Install the official APK manually once on each phone, tablet or TV. If you have an older version, install the new APK over it to keep your library. Starting with **1.5.12**, Onda checks for updates when you open it. It automatically downloads new releases over unmetered Wi-Fi or Ethernet and prompts you to install. If Android asks, allow **Install unknown apps** for **Onda Live**, then confirm the update. See the [Android update guide](tools/ANDROID-UPDATES.md).

### LG webOS

1. Install the **Developer Mode** app on the TV from LG Apps. Sign in with an LG Developer account, enable **Dev Mode Status**, and let the TV restart.
2. Connect your computer and TV to the same network. Install the [webOS CLI](https://webostv.developer.lge.com/develop/tools/cli-installation). Use `ares-setup-device` to add the TV as `lg-tv` with its IP address, port `9922`, and username `prisoner`.
3. [Build the LG packages](#build-from-source) on your computer. Turn on **Key Server** in the TV’s Developer Mode app, then run the commands below from the project directory. Use the generated `.ipk` in `build/tv/packages-uhd` for a 4K TV or `build/tv/packages-hd` for a 1080p TV. Adjust the filename if the version changes.

```powershell
ares-novacom --device lg-tv --getkey
ares-install --device lg-tv build/tv/packages-uhd/com.ondalive.tv_1.1.0_all.ipk
ares-launch --device lg-tv com.ondalive.tv
```

The key command asks for the passphrase displayed on the TV. Extend the Developer Mode session before it expires to keep the sideloaded app installed. [LG Developer Mode setup](https://webostv.developer.lge.com/develop/getting-started/developer-mode-app)

### Samsung Tizen

1. Install Node.js, **Tizen Studio**, **Samsung TV Extensions**, and **Samsung Certificate Extension**. Run `node tv/prepare.mjs` from the project directory to generate `build/tv/tizen`. [Samsung TV SDK](https://developer.samsung.com/smarttv/develop/getting-started/setting-up-sdk/installing-tv-sdk.html)
2. Enable Developer Mode on the TV and enter your computer’s local IP address. Connect to the TV with Tizen Studio’s **Device Manager** and permit app installation on the device. [Samsung TV connection guide](https://developer.samsung.com/smarttv/develop/getting-started/using-sdk/tv-device.html)
3. Create a **Samsung TV** certificate profile in **Certificate Manager** and add the TV’s device ID (DUID). From `build/tv/tizen`, package the project with that profile. Use the generated `.wgt` filename and your TV target name in the install command. [Certificates](https://developer.samsung.com/smarttv/develop/getting-started/setting-up-sdk/creating-certificates.html) · [Samsung CLI commands](https://developer.samsung.com/smarttv/develop/getting-started/using-sdk/command-line-interface.html)

```powershell
tizen package -t wgt -s "YourCertificateProfile" -- .
tizen install -t "YourTvTarget" -n "Onda Live.wgt" -- .
tizen run -t "YourTvTarget" -p OndaLiveTV.OndaLive
```

Samsung developer installs require the signed `.wgt` for the TV. Share the project with friends who will sign it themselves for their TVs.

## Watch

1. Choose **Add playlist**. Under **Xtream Codes**, enter your server URL, username, and password to load live channels and the program guide together. Under **M3U**, paste a playlist URL or open an M3U or M3U8 file.
2. Browse by group, search with partial words from channel names and groups in any order, or use **Favorites** to get back to saved channels. Search ignores case and accents and also accepts lineup numbers on Android phones and tablets, Windows, LG, and Samsung.
3. Select a channel to watch and use **Channels** in the player to switch streams. On Android phones, tap the full-screen button for landscape playback.

On Android, open **Live TV → All groups**, search for a group and select it. Reopen the group list using the selected group’s name to return to the same search and scroll position. Clear the search to see all groups again.

To change the order of two or more saved channels, open **Favorites → Reorder**. On a phone or tablet, use the arrows beside a channel. On TV, press **OK** to pick up a channel, move it with **Up** or **Down**, then press **OK** to place it. Press **Right** to reach **Save**. Choose **Save** to keep the new order or go back to discard changes.

On Android phones and tablets, choose **Live TV only** when adding a large M3U link to keep recognized live channels. Refresh downloads the playlist from the original link and applies the same filter.

On Android, the player automatically retries temporary connection failures while a channel is starting. If the attempts run out, use **Retry** or switch channels.

On phones and tablets that support picture-in-picture (Android 8.0 and newer), go to **Home** while video is playing to keep it in a floating window. Tap the window to expand or close it. Android’s picture-in-picture permission for Onda Live must be enabled. [Android picture-in-picture](https://developer.android.com/develop/ui/views/picture-in-picture)

On Android, choose **Try the demo** to load public test streams before adding a provider. Live rewind, audio selection, and captions depend on the player and the stream.

Android encrypts the saved library with an Android Keystore key. On LG and Samsung, selecting **Remember on this TV** stores provider links in the app’s local storage. Use it on a TV you control. Each device starts with an empty library. [Android Keystore documentation](https://developer.android.com/privacy-and-security/keystore)

### Cast from Android

1. Connect your phone and a TV with Google Cast or a Chromecast to the same Wi-Fi.
2. Open a channel in Onda Live, tap the **Cast** icon in the player, and select your TV.
3. Use the phone to pause, resume, or change channels. Tap **Cast** again and choose **Stop casting** to return playback to the phone.

The receiver opens the stream URL directly. Compatibility depends on the stream format, the provider’s access rules, and the receiver. [Google Cast media support](https://developers.google.com/cast/docs/media)

## Program guide

Onda Live looks for a guide link in each playlist and can detect the standard XMLTV endpoint for compatible provider links. To enter or refresh a guide yourself, open **Playlists** and choose **Program guide (EPG)** or **Guide settings** for the playlist.

The app accepts plain and gzip-compressed XMLTV. It matches schedules by the playlist’s `tvg-id` or channel name, shows what’s on now and next, and displays up to 48 hours of upcoming listings in the phone’s local time. [XMLTV format reference](https://github.com/XMLTV/xmltv/blob/master/xmltv.dtd)

## Measure playlist uptime

From the project folder, run the monitor with Node.js. For Xtream Codes, pass a text file with the server URL, username, and password on separate lines. Keep this file outside the repository.

```powershell
node tools/uptime/run.cjs --credentials-file "$HOME\onda-credentials.txt"
```

The default run lasts three hours. Once a minute it reloads the playlist and checks **PT: SIC**, **PT: Sport TV 1**, **PT: Da Zone 1**, **PT: TV Cine TOP**, and **PT: Benfica TV**, one at a time. A channel that is absent from the playlist is recorded as skipped. Use `--channel` to override the default list with one or more name matches, `--max-channels` to limit checks, `--hours` to change the duration, or `--help` for all options. For an M3U source, use `--playlist-file` with a local playlist or `--url-file` with a text file containing the playlist URL.

```powershell
node tools/uptime/run.cjs --credentials-file "$HOME\onda-credentials.txt" --hours 2 --channel "RTP 1" --channel "Sport TV 1"
```

Each run writes `checks.csv` and a summary under `build/uptime`. Press **Enter** to finish early and write the summary. The monitor can check the last known channel addresses during a playlist outage. The summary calculates uptime from successful checks divided by attempted checks. Skipped checks and missed rounds are listed separately. Each channel check reads a small sample of media, so the report measures delivery at the check times. It cannot detect every interruption between checks.

Reports omit provider URLs and credentials. For a single-connection plan, pause other playback during channel monitoring. To watch while tracking playlist availability, run the monitor with `--max-channels 0` to skip stream checks.

## Build from source

Install JDK 17 and Android SDK Platform 36. Set `ANDROID_HOME` to your SDK directory, or open this folder in Android Studio and let it configure the SDK. The app runs on Android 7.0 and newer.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

The installable debug package is at `app/build/outputs/apk/debug/app-debug.apk`. Running `node tv/prepare.mjs` prepares the LG and Tizen app folders under `build/tv`. Build the LG packages with the official webOS CLI, including the playlist download service.

```powershell
node tv/prepare.mjs
New-Item -ItemType Directory -Force build/tv/packages-uhd, build/tv/packages-hd
ares-package -o build/tv/packages-uhd build/tv/webos tv/webos/service
ares-package -o build/tv/packages-hd build/tv/webos-hd tv/webos/service
```

Use `build/tv/tizen` as the input for Samsung’s signing step. The LG build bundles `webOSTV.js` from LG’s webOS CLI template for the service connection. [LG JavaScript service reference](https://webostv.developer.lge.com/develop/guides/js-service-usage)

On Windows, install Node.js 22.12 or later, then run the desktop build from the project root.

```powershell
npm --prefix desktop ci
npm --prefix desktop start
npm --prefix desktop run package
```

The packaging command writes the x64 and ARM64 ZIPs to `build/desktop`.

The Android demo uses the [Unified Streaming live test feed](https://docs.unified-streaming.com/best-practice/dai.html) and sample streams from the [ExoPlayer demo](https://github.com/google/ExoPlayer/blob/release-v2/demos/main/src/main/assets/media.exolist.json).
