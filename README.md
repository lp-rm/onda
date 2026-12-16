# Onda Live

Onda Live plays live TV from your own M3U playlist or Xtream Codes account. On Android and Windows you can also browse movies and series from compatible providers. The Android app adapts to a touchscreen or a TV remote.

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

| Platform | Onda version | Download or build | System requirements |
| --- | --- | --- | --- |
| Android phones and tablets | **1.5.19** | [Latest Onda APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk) | Android 7.0 or later |
| Android TV and Google TV | **1.5.19** | [Same Onda APK](https://github.com/lp-rm/onda/releases/latest/download/Onda.apk) | Android 7.0 or later |
| Windows PC | **1.5.19** | [x64 ZIP](https://github.com/lp-rm/onda/releases/download/windows-v1.5.19/Onda-Live-Windows-x64.zip) · [ARM64 ZIP](https://github.com/lp-rm/onda/releases/download/windows-v1.5.19/Onda-Live-Windows-arm64.zip) | 64-bit Windows 10 or 11 |
| LG webOS TV | 1.1.0 | [Build the LG packages](#build-from-source) | webOS TV 5.x or later, generally 2020 models onward |
| Samsung Tizen TV | 1.1.0 | [Build and sign for your TV](#samsung-tizen) | Tizen 4.0 or later, generally 2018 models onward |

**LG and Samsung are on older builds.** They support live TV, search, favorites and the program guide. Android and Windows also offer Night mode, group search with position recall, pinned groups and custom favorite order. Automatic update downloads are available on Android only.

The LG package choices set the resolution of the **menus**. Video quality depends on the TV and stream. For a brand that sells TVs with different systems, use the row for the operating system shown in the TV settings. [LG model years](https://webostv.developer.lge.com/develop/specifications/web-api-and-web-engine) · [LG graphics and video resolution](https://webostv.developer.lge.com/develop/specifications/app-resolution) · [Samsung model years](https://developer.samsung.com/smarttv/develop/specifications/web-engine-specifications.html)

GitHub releases provide the Android APK and portable Windows ZIPs. For in-app updates on phones, tablets and TVs, [allow Onda Live to install updates](#android-updates). For LG and Samsung, [build the package locally](#build-from-source).

### Channel quality on Android

In **Playlists → Channel quality**, Onda defaults to **Highest available**. Matching versions of a channel share one row when their playlist, group, name and guide ID agree and the quality labels are unambiguous. Choose a quality in the player to remember it for that channel. If playback fails, Onda tries another stream without changing your preference.

Your favorites keep their original stream IDs. If several favorites share a row, Onda shows it at the first saved position. Reordering or removing that row affects all its saved versions. Choose **Grouping off** to manage them individually.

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

On Android and Windows, open **Live TV → All groups**. Search for a group, use the star to pin it to the top, or select its name to browse channels. Reopen the list to return to your search and scroll position.

Select the heart to save a channel. Select it again and choose **Remove** to take the channel out of Favorites. **Cancel** or **Back** keeps it in its original position.

On Android and Windows, open **Favorites → Reorder** with two or more saved channels. On Windows, phones and tablets, use the arrows beside a channel and save the order.

On Android TV or Google TV, use the remote to reorder favorites. Press **Right** to reach **Save** when you're done.

- **Move one channel with the arrows.** With nothing selected, press **OK** to pick up a channel, move it with **Up** or **Down**, then press **OK** to place it.
- **Move one or more channels to a position.** Press **Left** to select or deselect each channel. Press **OK**, enter the starting position and choose **Move**. The channels stay in their current list order. Press **Back** in the list to clear the selection.

On a phone or tablet, tap the channel to enter a position. On Windows, click **Move to…**. Enter the new position (1 is first), choose **Move**, then save the order.

On Windows, Android phones and tablets, choose **Live TV only** when adding a large M3U link to keep recognized live channels. **Refresh** downloads the playlist from the original link and applies the same filter.

Open **Movies & Shows** on Windows or Android TV, or **On demand** on Android phones and tablets. Browsing movies and series requires an Xtream Codes account or a compatible `get.php` playlist link with catalog access.

Choose **Continue watching** to resume a movie or episode, or **Recently watched** to revisit past titles. Use **Start over** in the player to return to the beginning. Onda marks a title as watched at 95% and offers **Play next** when the next episode is available. Progress stays on this device for each playlist. On Windows, select **Remember on this PC** to keep it between sessions.

To adjust embedded subtitles, select a subtitle track in **Audio & subtitles** or **Audio & CC**, then open **Subtitle timing**. Choose **Earlier** or **Later** in 0.1-second steps, or try **Auto-sync** during dialogue. Keep the menu open for about 30 seconds. If the match is unclear, Onda leaves the timing unchanged. Use **Undo** to revert an automatic adjustment or **Reset** to clear the offset.

On Android, use **−5s** or **+5s** to skip five seconds in a movie or episode. On TV, press **Up** from the playback controls to focus the timeline, then **Left** or **Right** to move five seconds at a time. On a touchscreen, drag near the playhead for finer control or tap farther along the bar to jump.

On Android and Windows, the player retries temporary connection failures while a channel is starting. If the attempts run out, retry manually or switch channels.

On phones and tablets that support picture-in-picture (Android 8.0 and newer), go to **Home** while video is playing to keep it in a floating window. Tap the window to expand or close it. Android’s picture-in-picture permission for Onda Live must be enabled. [Android picture-in-picture](https://developer.android.com/develop/ui/views/picture-in-picture)

On Android, choose **Try the demo** to load public test streams before adding a provider. Live rewind, audio selection, and captions depend on the player and the stream.

Android encrypts the saved library with an Android Keystore key. On LG and Samsung, selecting **Remember on this TV** stores provider links in the app’s local storage. Use it on a TV you control. Each device starts with an empty library. [Android Keystore documentation](https://developer.android.com/privacy-and-security/keystore)

### Cast from Android

1. Connect your phone and a TV with Google Cast or a Chromecast to the same Wi-Fi.
2. Open a channel in Onda Live, tap the **Cast** icon in the player, and select your TV.
3. Use the phone to pause, resume, or change channels. Tap **Cast** again and choose **Stop casting** to return playback to the phone.

The receiver opens the stream URL directly. Compatibility depends on the stream format, the provider’s access rules, and the receiver. [Google Cast media support](https://developers.google.com/cast/docs/media)

## Program guide

On Windows and Android TV, compatible Xtream providers supply schedules for individual channels. Onda loads listings for the channels in view, preloads nearby ones and caches the results for later visits.

Onda Live looks for a guide link in each playlist and can detect the standard XMLTV endpoint for compatible provider links. To enter or refresh a guide yourself, open **Playlists** and choose **Program guide (EPG)** or **Guide settings** for the playlist.

The app accepts plain and gzip-compressed XMLTV. It matches schedules by the playlist’s `tvg-id` or channel name, shows what’s on now and next, and displays up to 48 hours of upcoming listings in the phone’s local time. [XMLTV format reference](https://github.com/XMLTV/xmltv/blob/master/xmltv.dtd)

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

On Windows, install Node.js 22.12 or later and Visual Studio 2022 Build Tools with **Desktop development with C++**, the MSVC v143 x64 and ARM64 build tools, and a Windows 10 or 11 SDK. Run the desktop build from the project root.

```powershell
npm --prefix desktop ci
npm --prefix desktop start
npm --prefix desktop run package
```

The first build downloads [VideoLAN.LibVLC.Windows 3.0.24](https://www.nuget.org/packages/VideoLAN.LibVLC.Windows/3.0.24) and the [matching VLC source archive](https://download.videolan.org/pub/videolan/vlc/3.0.24/vlc-3.0.24.tar.xz) and verifies their checksums. The packaging command writes the x64 and ARM64 ZIPs to `build/desktop`. See `resources/vlc/licenses` for the bundled notices and review the licenses for libVLC and its plugins before redistributing.

The Android demo uses the [Unified Streaming live test feed](https://docs.unified-streaming.com/best-practice/dai.html) and sample streams from the [ExoPlayer demo](https://github.com/google/ExoPlayer/blob/release-v2/demos/main/src/main/assets/media.exolist.json).
