# Onda Live

Onda Live plays live TV from your M3U playlist or Xtream Codes account. Browse the program guide, search for channels and save favorites. On Android, Windows and Samsung Tizen, you can also resume movies and series from compatible providers.

[Android APK for phones and TVs](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk) · [Windows x64](https://github.com/lp-rm/onda/releases/download/windows-v1.5.19/Onda-Live-Windows-x64.zip) · [Windows ARM64](https://github.com/lp-rm/onda/releases/download/windows-v1.5.19/Onda-Live-Windows-arm64.zip) · [Samsung setup](#samsung-tizen) · [LG setup](#lg-webos)

<table>
  <tr>
    <td rowspan="2" width="35%" align="center">
      <a href="docs/screenshots/android-phone.png"><img src="docs/screenshots/android-phone.png" alt="Android phone showing sample channel search results and program progress in Night mode" width="100%"></a><br>
      <strong>Android phone · Search in Night mode</strong>
    </td>
    <td width="65%" align="center">
      <a href="docs/screenshots/windows.png"><img src="docs/screenshots/windows.png" alt="Onda on Windows with Onda One featured above the live channel list" width="100%"></a><br>
      <strong>Windows · Live TV and guide</strong>
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="docs/screenshots/android-tv.png"><img src="docs/screenshots/android-tv.png" alt="Android TV showing Onda One selected in the Highlights group" width="100%"></a><br>
      <strong>Android TV · Channel groups</strong>
    </td>
  </tr>
</table>

The screenshots use fictional channels and schedules. Onda doesn’t include a TV subscription.

## Downloads and compatibility

Choose the operating system shown in your device settings. The same Android APK adapts to a touchscreen or a TV remote.

| Platform | Version | How to install | Requirements |
| --- | --- | --- | --- |
| Android phones and tablets | 1.5.20 | [APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk) · [Instructions](#android-phones-and-tablets) | Android 7.0 or later |
| Android TV and Google TV | 1.5.20 | [APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk) · [Instructions](#android-tv-and-google-tv) | Android 7.0 or later |
| Windows PC | 1.5.19 | [x64 ZIP](https://github.com/lp-rm/onda/releases/download/windows-v1.5.19/Onda-Live-Windows-x64.zip) · [ARM64 ZIP](https://github.com/lp-rm/onda/releases/download/windows-v1.5.19/Onda-Live-Windows-arm64.zip) · [Instructions](#windows) | 64-bit Windows 10 or 11 |
| Samsung Tizen TV | 1.2.3 source | [Build and sign for your TV](#samsung-tizen) | Tizen 4.0 or later, generally 2018 models onward |
| LG webOS TV | 1.1.0 source | [Build and install an IPK](#lg-webos) | webOS TV 5.x or later, generally 2020 models onward |

**Updates** · Android [downloads updates automatically](#android-updates) and asks you to confirm installation. On Windows, download and extract the new ZIP. Samsung and LG use developer installs from source.

**Windows 1.5.19** · The ZIP includes Continue Watching, episode tracking and subtitle sync. To use channel grouping and quality selection on Windows today, [build from source](#windows-desktop).

The LG package choices set the resolution of the **menus**. Video quality depends on the TV and stream. For a brand that sells TVs with different systems, use the row for the operating system shown in the TV settings. [LG model years](https://webostv.developer.lge.com/develop/specifications/web-api-and-web-engine) · [LG graphics and video resolution](https://webostv.developer.lge.com/develop/specifications/app-resolution) · [Samsung model years](https://developer.samsung.com/smarttv/develop/specifications/web-engine-specifications.html)

### Features by platform

| Feature | Android phone and TV | Windows | Samsung 1.2.3 | LG 1.1.0 |
| --- | --- | --- | --- | --- |
| Live TV, search, favorites and program guide | Yes | Yes | Yes | Yes |
| [Football fixtures and match channels](#football) | Yes | Source build | Yes | — |
| Night mode, pinned groups and favorite reordering | Yes | Yes | Yes | — |
| [Channel grouping and quality selection](#channel-quality) | Yes | Source build | Yes | — |
| [Movies and series](#movies-and-shows), resume and watch history | Yes | Yes | Yes | — |
| [Subtitle timing](#subtitle-timing) | Yes | Yes | Supported tracks | — |
| [Cast to a Google Cast receiver](#cast-from-android) | Phones and tablets | — | — | — |

## Install

### Windows

1. Download the [x64 ZIP](https://github.com/lp-rm/onda/releases/download/windows-v1.5.19/Onda-Live-Windows-x64.zip) for Intel or AMD PCs, or the [ARM64 ZIP](https://github.com/lp-rm/onda/releases/download/windows-v1.5.19/Onda-Live-Windows-arm64.zip) for Windows on Arm. Check **Settings → System → About → System type** if you’re unsure.
2. Right-click the ZIP, choose **Extract All**, and open **Onda Live.exe** in the extracted folder. Keep the extracted files together, including `resources/vlc`. This portable, unsigned build includes libVLC 3.0.24. You don’t need to install VLC separately.
3. Choose **Add playlist** and connect with **Xtream Codes** or add an **M3U** URL or file. Choose **Remember on this PC** to keep the playlist between sessions. Windows encrypts the saved library for your account.

To update, close Onda and extract the newer ZIP into a fresh folder. Open **Onda Live.exe** there and update any shortcut you created. Your saved library stays with your Windows account.

The Windows player supports HLS, MPEG-TS, MP4 and MKV. Press **K** to play or pause, **F** for fullscreen, **M** to mute and **Esc** to go back. For seekable movies and episodes, drag the timeline or press **J** or **L** to jump back or forward 15 seconds. Use **Audio & CC** to choose available tracks and change the subtitle background. Changing the background briefly reloads the video and restores your position in seekable movies and episodes.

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

Starting with **1.5.12**, Onda checks for updates when you open it and downloads them over unmetered Wi-Fi or Ethernet. If you have **1.5.11 or earlier**, install the [latest APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk) over your existing copy to keep your library.

**On Android 8 or later, give Onda Live permission to install updates.** This is separate from the permission you gave your browser or file manager to install the first APK.

1. Open Onda and stay on the channel list until the update prompt appears. Choose **Update now**. On Android TV or Google TV, **Later** is selected first, so press **Left**, then **OK**.
2. If Android opens **Install unknown apps**, select **Onda Live** if a list appears and turn on **Allow from this source**.
3. Press **Back** to return to Onda. Confirm **Update** or **Install** in the Android installer. If the installer doesn’t open, choose **Update now** again.

If the permission screen doesn’t open, look for **Install unknown apps** in Android settings and enable **Onda Live**. On many phones, go to **Settings → Apps → Special app access → Install unknown apps**. TV menu names vary by model. [Android permission help](https://support.google.com/pixelphone/answer/7391672)

As long as the permission stays enabled, you only need to confirm each new installation. See the [Android update guide](tools/ANDROID-UPDATES.md).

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

1. Connect the TV and computer to the same network. Install Node.js, **Tizen Studio**, **Samsung TV Extensions** and **Samsung Certificate Extension** on the computer. [Samsung TV SDK](https://developer.samsung.com/smarttv/develop/getting-started/setting-up-sdk/installing-tv-sdk.html)
2. Enable Developer Mode on the TV and enter the computer’s local IP address. Connect to the TV in Tizen Studio’s **Device Manager**. [Samsung TV connection guide](https://developer.samsung.com/smarttv/develop/getting-started/using-sdk/tv-device.html)
3. In **Certificate Manager**, create a **Samsung TV** certificate profile with the TV’s device ID (DUID). In **Device Manager**, permit app installation on the TV. Keep the author certificate for future updates. [Certificates](https://developer.samsung.com/smarttv/develop/getting-started/setting-up-sdk/creating-certificates.html)
4. From the project root, run the commands below with your certificate profile and TV target names. Use the filename printed by the packaging command if it differs. [Samsung CLI commands](https://developer.samsung.com/smarttv/develop/getting-started/using-sdk/command-line-interface.html)

```powershell
npm ci --prefix tv
node tv/prepare.mjs
tizen build-web -- build/tv/tizen
tizen package -t wgt -s "YourCertificateProfile" -o build/tv -- build/tv/tizen/.buildResult
Copy-Item -LiteralPath "build/tv/Onda Live.wgt" -Destination "build/tv/OndaLive.wgt"
tizen install -t "YourTvTarget" -n OndaLive.wgt -- build/tv
tizen run -t "YourTvTarget" -p OndaLiveTV.OndaLive
```

Open **Playlists → Add playlist** and select **Remember on this TV** to keep your login. To update, repeat the build and install steps with the same signing profile and leave the existing app installed.

**Seeing only initials after upgrading?** Version 1.2.2 automatically requests missing logos in the background for older compatible Xtream libraries. It keeps existing channels and favorites. Channels without usable artwork still show initials.

## Watch

### Live TV

1. Choose **Add playlist**. For **Xtream Codes**, enter the server URL, username and password. For **M3U**, paste a playlist URL or use the file picker where available. For large mixed playlists on Android, Windows and Samsung, select **Live TV only** to keep the live channels. **Refresh** reuses the filter.
2. Browse by group or search using partial words from channel names and groups in any order. On Android, Windows and Samsung, open **Live TV → All groups** to search groups and pin favorites with the star. Reopening the group picker restores your search and position.
3. Select a channel to play it. Open **Channels** in the player to switch channels. On Android phones, tap the full-screen button for landscape playback. On Samsung, open **Schedule** to see upcoming programs.

### Football

Open **Football** for today’s fixtures in local time. Choose **All**, **Live** or **Portugal**. Live games appear first within their competitions. Select a match to see channels from your playlists, ordered by Portugal, Brazil, Spain and then other countries.

During playback, use **Previous** and **Next** to switch channels for the same match. On Android TV remotes without channel buttons, press **OK** to show the controls first. On Windows and Samsung, **Channels** reopens the match picker. Use **Page Up / Page Down** on Windows or **CH+ / CH−** on Samsung.

Onda uses WhichChannel for fixtures and broadcasters, VSPORTS to check Portuguese listings when available, and 365Scores for club crests. It matches your playlist locally. Listings can change and a matched stream can still be offline.

### Channel quality

Available on Android 1.5.19, Samsung 1.2.2 and Windows builds from this source tree.

Onda groups quality variants when the playlist, group, base name and guide ID match and the quality labels are unambiguous. **Playlists → Channel quality** defaults to **Highest available**. You can also prefer FHD, HD or SD, or choose **Grouping off** to see every stream separately.

Select the current quality in the player to save a choice for that channel. If playback fails after retries, Onda tries another available stream without changing your preference. HEVC describes the video codec. When it’s the only quality label on a stream, its resolution is unknown.

**Favorites keep their original stream IDs.** If several favorites share a row, Onda shows it at the first saved position. Moving or removing that row affects all its saved versions. Choose **Grouping off** to manage them individually.

### Favorites

Use the heart or **Save** in the player to add a favorite. Selecting it again asks for confirmation. **Cancel** or **Back** keeps the channel in its original position.

On Android, Windows and Samsung, open **Favorites → Reorder** with at least two saved channels.

| Device | Move a channel | Move to a numbered position |
| --- | --- | --- |
| Android TV, Google TV and Samsung | Press **OK** to pick up a channel, **Up/Down** to move it and **OK** to place it. | Press **Left** to select one or more channels, then **OK**. Enter the first position and choose **Move**. |
| Android phones and tablets | Tap the arrows next to the channel. | Tap the channel and enter its new position. |
| Windows | Click the arrows next to the channel. | Click **Move to…**, enter a position and choose **Move**. |

Save the order when you’re done. On TV, press **Right** to reach the save button. Moving several channels preserves their order.

### Movies and shows

Open **Movies & Shows** on Windows, Samsung or Android TV, or **On demand** on Android phones and tablets. Your Xtream Codes account or compatible `get.php` link must provide catalog access.

- **Continue watching** resumes a movie or episode. Choose **Start over** in the player to return to the beginning.
- **Recently watched** lets you revisit previous titles. Onda marks a title as watched at 95% and offers **Play next** when the next episode is available.
- Progress stays on the device for each playlist. Select **Remember on this PC** or **Remember on this TV** when adding a playlist on Windows or Samsung to keep it between sessions.
- On Android TV and Samsung, press **Up** from the playback controls to focus the timeline and **Left/Right** to move in five-second steps. Press **Up** again to hide the controls. On Android touchscreens, drag near the playhead for finer control. On Windows, **J/L** skips 15 seconds.

### Subtitle timing

For movies and episodes, choose a subtitle track in **Audio & subtitles** or **Audio & CC**, then open **Subtitle timing**. Choose **Earlier** or **Later** in 0.1-second steps. Where available, **Auto-sync** listens for a match during dialogue. Keep the menu open for about 30 seconds. If the match is unclear, Onda leaves the timing unchanged. Choose **Undo** to revert an adjustment or **Reset** to clear the offset.

On Samsung, Onda can delay text captions locally. Advancing captions and automatic matching depend on the TV and track format. [Samsung AVPlay](https://developer.samsung.com/smarttv/develop/api-references/samsung-product-api-references/avplay-api.html)

### Picture-in-picture on Android

On phones and tablets that support picture-in-picture (Android 8.0 and newer), go to **Home** while video is playing to keep it in a floating window. Tap the window to expand or close it. Android’s picture-in-picture permission for Onda Live must be enabled. [Android picture-in-picture](https://developer.android.com/develop/ui/views/picture-in-picture)

### Playlists and saved data

To try public test streams before adding a playlist, choose **Try the demo** on Android phones and tablets or **Try demo** on Android TV and Samsung.

Android encrypts the saved library with an Android Keystore key. On LG and Samsung, selecting **Remember on this TV** stores provider links in the app’s local storage. Use it on a TV you control. Each device starts with an empty library. [Android Keystore documentation](https://developer.android.com/privacy-and-security/keystore)

### Cast from Android

1. Connect your phone and a TV with Google Cast or a Chromecast to the same Wi-Fi.
2. Open a channel in Onda Live, tap the **Cast** icon in the player, and select your TV.
3. Use the phone to pause, resume, or change channels. Tap **Cast** again and choose **Stop casting** to return playback to the phone.

The receiver opens the stream URL directly. Compatibility depends on the stream format, the provider’s access rules, and the receiver. [Google Cast media support](https://developers.google.com/cast/docs/media)

## Program guide

On Android TV, Windows and Samsung, compatible Xtream providers supply schedules for individual channels. Onda loads listings for the channels in view, preloads nearby ones and caches the results for later visits.

Onda Live looks for a guide link in each playlist and can detect the standard XMLTV endpoint for compatible provider links. To enter or refresh a guide yourself, open **Playlists** and choose **Program guide (EPG)** or **Guide settings** for the playlist.

Onda matches XMLTV schedules by the playlist’s `tvg-id` or channel name and shows what’s on now and next. On Android phones, the guide displays up to 48 hours of upcoming listings in local time. [XMLTV format reference](https://github.com/XMLTV/xmltv/blob/master/xmltv.dtd)

## Build from source

Choose the section for your platform and run its commands from the project root.

### Android

Install JDK 17 and Android SDK Platform 36. Set `ANDROID_HOME` to your SDK directory, or open this folder in Android Studio and let it configure the SDK. The app runs on Android 7.0 and newer.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

The installable debug package is at `app/build/outputs/apk/debug/app-debug.apk`.

### LG and Samsung TV

Install Node.js and prepare the shared TV files. The first two commands generate the LG and Samsung project folders. For Samsung, continue with [signing and installation](#samsung-tizen). For LG, run the remaining commands with the webOS CLI to package the UI and playlist download service.

```powershell
npm ci --prefix tv
node tv/prepare.mjs
New-Item -ItemType Directory -Force build/tv/packages-uhd, build/tv/packages-hd
ares-package -o build/tv/packages-uhd build/tv/webos tv/webos/service
ares-package -o build/tv/packages-hd build/tv/webos-hd tv/webos/service
```

The LG build bundles `webOSTV.js` from LG’s webOS CLI template for the service connection. [LG JavaScript service reference](https://webostv.developer.lge.com/develop/guides/js-service-usage)

### Windows desktop

On Windows, install Node.js 22.12 or later and Visual Studio 2022 Build Tools with **Desktop development with C++**, the MSVC v143 x64 and ARM64 build tools, and a Windows 10 or 11 SDK. Run the desktop build from the project root.

```powershell
npm --prefix desktop ci
npm --prefix desktop start
npm --prefix desktop run package
```

The first build downloads [VideoLAN.LibVLC.Windows 3.0.24](https://www.nuget.org/packages/VideoLAN.LibVLC.Windows/3.0.24) and the [matching VLC source archive](https://download.videolan.org/pub/videolan/vlc/3.0.24/vlc-3.0.24.tar.xz) and verifies their checksums. The packaging command writes the x64 and ARM64 ZIPs to `build/desktop`. See `resources/vlc/licenses` for the bundled notices and review the licenses for libVLC and its plugins before redistributing.

### Test the TV and Windows code

After installing the TV and desktop dependencies, run the shared tests from the project root. The Samsung UI tests use Chrome with sample data at 720p and 1080p.

```powershell
node --test tv/test/*.test.cjs desktop/test/*.test.cjs
npm --prefix tv run test:ui
node desktop/build.mjs --ui-only
node --test tv/test/football-ui.cjs
```

The Android and Samsung demos use the [Unified Streaming live test feed](https://demo.unified-streaming.com/k8s/live/scte35.isml/.m3u8) and sample streams from the [ExoPlayer demo](https://github.com/google/ExoPlayer/blob/release-v2/demos/main/src/main/assets/media.exolist.json).
