<p align="center">
  <img src="windows/src/main/resources/share2image.png" width="80" alt="Share2Image icon">
</p>

<h1 align="center">Spotify-Share2Image</h1>

<p align="center"><a href="README.md">简体中文</a> · <strong>English</strong></p>

<p align="center">
  <a href="https://github.com/39Asterisk/Spotify-Share2Image/actions/workflows/ci.yml"><img src="https://github.com/39Asterisk/Spotify-Share2Image/actions/workflows/ci.yml/badge.svg?branch=main" alt="Windows and Android builds"></a>
</p>

<p align="center">
  Turn a Spotify track, album, or playlist link into a PNG card.<br>
  <strong>v1.0.3-Release · Windows 10 / 11 x64 · Android 10+</strong>
</p>

<p align="center">
  <a href="#downloads">Downloads</a> ·
  <a href="#quick-start">Quick start</a> ·
  <a href="#windows-command-line">Windows CLI</a> ·
  <a href="#build-from-source">Build from source</a> ·
  <a href="#release-history">Release history</a> ·
  <a href="#credits">Credits</a>
</p>

Paste a public Spotify link to preview a card. Share2Image picks up to six colors from the cover art. Use the suggested background, choose another color, or export the card with transparent corners. You can get started without a Spotify account or API key.

<p align="center">
  <img src="docs/images/windows-playlist-en.png" width="710" alt="Windows editor showing a square playlist preview beside layout, color, Save as PNG, and Copy to clipboard controls">
  <br>
  <sub>Windows editor with sample artwork and offline test tracks.</sub>
</p>

## Downloads

**New in v1.0.3** — Both apps now have a paste button and optional clipboard detection on startup. Windows settings open in the main window. Returning to the editor keeps your preview, layout, and color.

| Platform | v1.0.3 | Installation |
| --- | --- | --- |
| Windows x64 | [Installer (.exe)](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.3-release/Spotify-Share2Image_v1.0.3-Release_Windows-x64-Installer.exe) | Run the installer. Keep the PATH option selected to use the `ssti` command from any folder. |
| Windows x64 | [Portable app (.zip)](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.3-release/Spotify-Share2Image_v1.0.3-Release_Windows-x64-Portable.zip) | Extract the entire archive into a new folder. Open `Share2Image/Share2Image.exe` and keep the DLLs and subfolders together. |
| Android 10+ | [Universal APK](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.3-release/Spotify-Share2Image_v1.0.3-Release_Android-Universal.apk) | Install the signed APK (version code 8). |
| Source | [Source archive (.zip)](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.3-release/Spotify-Share2Image_v1.0.3-Release_Source.zip) | Matches the [v1.0.3-release tag](https://github.com/39Asterisk/Spotify-Share2Image/tree/v1.0.3-release). |

Verify the four downloads with [SHA256SUMS.txt](https://github.com/39Asterisk/Spotify-Share2Image/releases/download/v1.0.3-release/SHA256SUMS.txt). Both Windows packages include Java 21 and Windows App Runtime 1.8.12 x64. The Windows executables are unsigned. The desktop editor requires native title bar customization support.

**Upgrading from Android Beta 3 or earlier?** Save anything you need first. Those builds used a debug certificate, so uninstall the old app before installing the release APK. Uninstalling clears private app data, including appearance settings. Users of v1.0.0, v1.0.1, and v1.0.2 stable can install this update directly.

## Quick start

**Switch to English.** The app starts in Simplified Chinese. On Windows, click the gear beside the minimize button. On Android, tap **设置** in the bottom bar. Under **语言**, choose **English**. Both platforms apply the change immediately. On Windows, use the back arrow or press Esc to return to the editor. Switches save automatically. Only the HTTP proxy requires **Save**.

**Paste or clear a link.** Use the clipboard icon at the end of an empty link field to paste. Once the field contains text, use the × in the same spot to clear it.

**Auto-paste on startup** is off by default. When enabled, the app checks the clipboard once at launch and loads a preview only if it finds a single valid Spotify link. Android gives priority to restored edits and incoming shares. Switching back from another app does not trigger another clipboard read.

Each device remembers your language choice. Switching languages keeps your current link, layout, and color. Playlist credits follow the interface language. Titles and artist names keep their original spelling.

### Windows

1. Paste a full Spotify URL into **Share link**. The editor detects the content type.
2. For a playlist, choose **Track list** or **Cover card**. Select **With background** or **Card only** and check the preview.
3. Click **Copy to clipboard** and press **Ctrl+V** in an app that accepts images. To save a file, click **Save as PNG** and choose a folder. If a filename already exists, Share2Image adds `-2`, `-3`, and so on.

The first desktop launch loads a sample track, *千本桜*. Click **×** to clear it. The installer and portable app share this first-run setting for each Windows user.

### Android

1. Open the share menu for a track, album, or playlist in Spotify and choose **Share2Image**, or paste the URL on the **Create** tab.
2. Choose a layout and export area. Tap **Auto color** to preview background colors, then tap **Apply** or **Cancel**.
3. Tap **Export PNG**. Choose **Save to gallery** to save under `Pictures/Share2Image`, or **Share image** to open the Android share sheet.

A fresh install shows a sample track on the first launch from the home screen. Opening the app from Spotify first uses your shared link instead. Under **Settings → Appearance**, choose **System default**, **Light**, or **Dark**. Android 12 and later also support dynamic colors. Your card keeps its selected background across theme changes.

### Layouts and image sizes

| Content | Layout | With background (px) | Card only (px) |
| --- | --- | --- | --- |
| Track or album | Portrait with cover, title, and artist | 1080 × 1920 | 954 × 1296 |
| Playlist | **Track list** (default) with cover, creator, and up to four tracks | 1080 × 1080 | 1000 × 1000 |
| Playlist | **Cover card** with large artwork, title, and creator | 1080 × 1920 | 954 × 1296 |

Switching playlist layouts keeps your export area and color. **Card only** removes the outer background and leaves the rounded corners transparent. Switch back to **With background** to adjust the color again.

### Windows command line

Open a new terminal after installation and change to the folder where you want to save the image. For the portable app, run these commands from the extracted app folder using `.\ssti.exe` in place of `ssti`.

```powershell
ssti https://open.spotify.com/track/1c8gk2PeTE04A1pIDH9YMk
ssti https://open.spotify.com/album/7D2XQNI2pQylrjDB1jsB8J
ssti https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M
ssti --cover https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M
```

Each command writes one PNG to the current folder and prints its full path. Filenames follow the patterns `<ID>.song.png`, `<ID>.album.png`, and `<ID>.playlist.png`.

- **Playlist layout** — Use `--list` (default) or `--cover` before the URL. For tracks and albums, use `ssti URL`.
- **Card only** — In the desktop editor, open **Settings → Command line** and turn on **Export card only**. This preference applies to future CLI commands.
- **Query strings** — Quote URLs containing `&` or remove the query string starting at `?`.
- **Exit codes** — `0` means success, `1` indicates a loading, rendering, configuration, or file error, and `2` indicates invalid arguments or a bad link. Errors and layout fallback notices go to stderr.

## Supported links and data sources

Use one full `https://open.spotify.com/` link at a time. Supported paths include `track/`, `album/`, and `playlist/`, optionally preceded by a locale such as `/intl-en/`. Each resource ID contains 22 letters or digits. Expand short links before pasting them.

Share2Image reads public Spotify pages and downloads artwork. It builds requests from the resource type and ID, ignoring sharing parameters such as `si`, `utm_source`, and `sci`. Color extraction and rendering run locally. To configure an HTTP proxy, open **Settings → Network** on either platform. Leave the field blank to use system settings. The Windows editor and CLI share the proxy setting.

Playlists follow the order on the public page. Missing track thumbnails appear as numbers. If the creator avatar is unavailable, the card omits it. When only the title and cover are available, the app uses **Cover card** and displays a notice. This also applies to `ssti --list`.

Private content, regional restrictions, changes to Spotify pages, or a failed cover download can prevent an export. Line breaks and rendering may vary slightly between platforms.

## Build from source

Run PowerShell 7 from the repository root on Windows. Set `JAVA_HOME` for the target platform. The first build downloads dependencies.

| Target | Requirements | Output |
| --- | --- | --- |
| Windows | JDK 21, Gradle 9.1.0, MSYS2 UCRT64 g++ | `dist/windows/Share2Image/`, `dist/Share2Image-Setup.exe`, `dist/Share2Image-Windows-x64-Portable.zip` |
| Android | JDK 17, Android SDK Platform 36, Build-Tools 36.0.0, Platform-Tools | `dist/Share2Image.apk` |

```powershell
# Test and build the Windows app, then package the installer and portable ZIP
pwsh -File .\windows\build.ps1
pwsh -File .\tools\package-windows.ps1

# Build the Android debug APK and run lint
pwsh -File .\tools\android-build.ps1 -Lint
```

See the [Android build and signing guide](docs/implementation.md#android), [test reports](docs/test-report.md), and [acceptance criteria](spec/acceptance.json) for details.

### GitHub Actions

[Share2Image CI](https://github.com/39Asterisk/Spotify-Share2Image/actions/workflows/ci.yml) checks both platforms on pushes and pull requests to `main`. Use **Run workflow** to generate the Windows installer, portable ZIP, and Android debug APK. These artifacts expire after seven days. The debug APK uses a different signing certificate from the release APK.

Maintainers configure the [Android signing environment](docs/implementation.md#配置-android-签名环境) before the first release. Creating a beta or release tag on a commit in the history of `main` triggers the [release workflow](https://github.com/39Asterisk/Spotify-Share2Image/actions/workflows/release.yml). It signs and verifies the APK and prepares a draft for review. Published builds are available under [Releases](https://github.com/39Asterisk/Spotify-Share2Image/releases).

## Release history

| Release | App version | Guide | Original build | Highlights |
| --- | --- | --- | --- | --- |
| [v1.0.3-Release](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.3-release) | `1.0.3-Release` | [Guide (Chinese)](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.3-release/README.md) | [v1.0.3-release](https://github.com/39Asterisk/Spotify-Share2Image/tree/v1.0.3-release) | Paste and optional auto-paste on both platforms, in-window settings on Windows |
| [v1.0.2-Release](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.2-release) | `1.0.2-Release` | [Guide (Chinese)](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.2-release/README.md) | [v1.0.2-release](https://github.com/39Asterisk/Spotify-Share2Image/tree/v1.0.2-release) | English and Simplified Chinese on both platforms, clipboard export on Windows |
| [v1.0.1-Release](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.1-release) | `1.0.1-Release` | [Guide (Chinese)](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.1-release/README.md) | [v1.0.1-release](https://github.com/39Asterisk/Spotify-Share2Image/tree/v1.0.1-release) | HTTP proxy support on both platforms |
| [v1.0.0-Release](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.0-release) | `1.0.0-Release` | [Guide (Chinese)](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.0-release/README.md) | [v1.0.0-release](https://github.com/39Asterisk/Spotify-Share2Image/tree/v1.0.0-release) | Automated Android release signing and an accessible label for Export PNG |
| [v1.0.0-beta.3](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.0-beta.3) | `1.0.0-beta.3` | [Guide (Chinese)](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.0-beta.3/README.md) | [d396652](https://github.com/39Asterisk/Spotify-Share2Image/commit/d3966527d6b8e2f50dc75133fab98a04b0393c7d6a02d1af5b2a8450699e3dd0) | Faster previews, a first-run sample, and a native Windows title bar |
| [v1.0.0-beta.2](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.0-beta.2) | `0.1.1` | [Guide (Chinese)](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.0-beta.2/README.md) | [db6f113](https://github.com/39Asterisk/Spotify-Share2Image/commit/db6f113ba898c9b5119b33be0dedf8bcd00572de21a9ff6b44816e375a7a845d) | Album and public playlist support, portable Windows package |
| [v1.0.0-beta.1](https://github.com/39Asterisk/Spotify-Share2Image/releases/tag/v1.0.0-beta.1) | `0.1.0` | [Guide (Chinese)](https://github.com/39Asterisk/Spotify-Share2Image/blob/v1.0.0-beta.1/README.md) | [8f58af4](https://github.com/39Asterisk/Spotify-Share2Image/commit/8f58af4bf8d17af91ea893af9e1a69521c5f2a66e00c8e47647d8b4fc588cd7d) | Track cards and the Windows CLI |

Beta 1 and Beta 2 retain their original app version numbers after the tags were renamed. All three beta tags include later documentation edits. To reproduce a beta build, use its release source archive or the original commit linked above.

## Credits

### Cover colors

The [icyhy/color_analyzer demo](https://github.com/icyhy/color_analyzer/blob/master/public/index_vanilla.html#L292-L339) inspired the color picker. It uses [Color Thief 2.3.0](https://github.com/lokesh/color-thief/blob/v2.3.0/src/color-thief.js) and [quantize](https://github.com/lokesh/quantize) to group similar colors into six candidates.

Both apps use the shared Kotlin implementation in [Palette.kt](core/src/main/kotlin/app/share2image/core/Palette.kt). It recommends the color closest to a brightness of 57 on a 0–255 scale. For playlists with a nearly black recommendation, it tries a midtone gradient and keeps the dark color available for manual selection. Single-color covers retain their original color.

### Development and packaging

| Project | Role |
| --- | --- |
| [Kotlin](https://github.com/JetBrains/kotlin) · [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) | Shared logic, background tasks, and cancellation |
| [jsoup](https://github.com/jhy/jsoup) | HTML parsing for public Spotify pages |
| [Jetpack Compose](https://developer.android.com/develop/ui/compose) · [Material 3](https://developer.android.com/develop/ui/compose/designsystems/material3) | Android UI, themes, and dynamic colors |
| [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform) | Windows desktop editor |
| [Skiko](https://github.com/JetBrains/skiko) · [Skia](https://github.com/google/skia) | Rendering and PNG encoding for the desktop editor and CLI |
| [Gradle](https://github.com/gradle/gradle) · [JUnit 4](https://github.com/junit-team/junit4) | Builds and Windows tests |
| [Inno Setup](https://github.com/jrsoftware/issrc) · [Tools.InnoSetup](https://github.com/vslavik/nuget-tools-innosetup) · [Simplified Chinese translation](https://github.com/kira-96/Inno-Setup-Chinese-Simplified-Translation) | Windows installer, compiler distribution, and Chinese localization |

## License and trademarks

Share2Image is licensed under the [GNU Affero General Public License v3.0](LICENSE). See [third-party notices](licenses/NOTICES.md) for component and asset licenses.

Share2Image is an independent project unaffiliated with Spotify. The logo on the cards comes from [Spotify’s official brand assets](https://developer.spotify.com/images/guidelines/design/2024-spotify-full-logo.zip). Trademarks, music metadata, and cover art belong to their respective owners. Only export and share content you have permission to use.

See Spotify’s [design guidelines](https://developer.spotify.com/personal/documentation/design), [developer terms](https://developer.spotify.com/terms), and [platform policy](https://developer.spotify.com/policy).
