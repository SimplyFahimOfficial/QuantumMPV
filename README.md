<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/branding/wordmark-dark.png">
  <img src="docs/branding/wordmark-light.png" width="460" alt="QuantumMPV">
</picture>

[![Platform: Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-0B0B0F?style=for-the-badge&logo=android&logoColor=white)](#-download)
[![License: AGPL-3.0](https://img.shields.io/badge/License-AGPL--3.0-6D1FEF?style=for-the-badge)](LICENSE)
[![Latest release](https://img.shields.io/github/v/release/SimplyFahimOfficial/QuantumMPV?style=for-the-badge&logo=github&label=Release&color=FF5F00)](https://github.com/SimplyFahimOfficial/QuantumMPV/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/SimplyFahimOfficial/QuantumMPV/total?style=for-the-badge&color=0B0B0F)](https://github.com/SimplyFahimOfficial/QuantumMPV/releases)
[![GitHub stars](https://img.shields.io/github/stars/SimplyFahimOfficial/QuantumMPV?style=for-the-badge&logo=github&color=6D1FEF)](https://github.com/SimplyFahimOfficial/QuantumMPV/stargazers)
[![Website](https://img.shields.io/badge/Website-QuantumMPV-0B0B0F?style=for-the-badge&logo=googlechrome&logoColor=white)](https://simplyfahim.pages.dev/quantummpv)
[![Report a bug](https://img.shields.io/badge/Report-a_bug-C62828?style=for-the-badge&logo=github&logoColor=white)](https://github.com/SimplyFahimOfficial/QuantumMPV/issues/new/choose)
[![Join the QuantumMPV Telegram group](https://img.shields.io/badge/Join_the-Telegram_group-26A5E4?style=for-the-badge&logo=telegram&logoColor=white)](https://t.me/Quantummpv)

[Features](#-features) · [Screenshots](#-screenshots) · [Links](#-links) · [Download](#-download) · [Build](#-build-from-source) · [Credits](#-credits) · [Contact](#-contact) · [Support](#support)

</div>

---

<a id="features"></a>

## ✨ Features

- 🎬 **Video.** libmpv playback with hardware and software decoding, HDR tools, shaders and Anime4K upscaling.
- 🖐 **Gestures.** Seek, volume, brightness, zoom and two-finger speed control, with button layouts you can rearrange.
- 📝 **Subtitles.** Two tracks at once, full styling and online search.
- 🎵 **Music.** Albums, artists and playlists, synced lyrics with an editor, floating lyrics and AutoEq.
- 🗂 **Library.** Folder browser, playback queue, recents, snapshots, watch statistics and a Secure Folder.
- 🌐 **Network.** SMB, FTP and WebDAV shares, DLNA, Jellyfin, Navidrome and Google Cast (not in the F-Droid build).
- 🎨 **Appearance.** 25+ themes, custom colors, AMOLED black and optional Liquid Glass.
- 🔒 **Privacy.** No ads and no trackers.

<details>
<summary><b>All features in detail</b></summary>
<br>

<details close>
<summary><b>🎨 Theme & Visual System</b></summary>

| Feature | Description |
|---|---|
| **25+ Color Themes** | Default, Dynamic (Material You), Catppuccin, Nord, Tokyo Night, Rose Pine, Gruvbox, Dracula, and many more |
| **AMOLED Pure Black Mode** | Every theme has a dedicated variant with pure black backgrounds |
| **Player Controls Animation** | 5 animation styles: Default, Elastic Bounce, Cinematic Scale, Slide Up, Minimal Fade |
| **Always Dark Mode** | Option to keep player controls in dark theme regardless of app theme |
| **Themed Player Controls** | Adaptive controls that match your app theme or system accent |
| **Material 3 Expressive UI** | Expressive components, spring-based navigation, responsive grids, and polished predictive-back motion |

</details>

<details close>
<summary><b>🖐️ Gesture System</b></summary>

| Feature | Description |
|---|---|
| **Refined Tap Logic** | Configurable double-tap seek zones (left/center/right) with independently assignable actions |
| **Multi-Tap Continuous Seeking** | Triple/quadruple tap to keep seeking further without lifting |
| **Horizontal Swipe to Seek** | Swipe across video to seek with live time/delta overlay |
| **Long-Press Dynamic Speed** | Long-press activates configurable speed boost; swipe left/right to adjust across 8 presets |
| **Subtitle Drag Gesture** | Long-press center screen to drag subtitles vertically when active |
| **Subtitle Zoom & Dialogue Seek** | Pinch subtitle text to resize it and swipe across subtitles to seek between dialogue lines |
| **Pinch-to-Zoom with Pan** | Pinch to zoom (-1x to 3x) with simultaneous pan and single-finger pan after zoom |
| **Volume Boost via Gesture** | Vertical swipe volume can exceed 100% into configurable boost range |
| **Swap Volume/Brightness Sides** | Option to swap which screen side controls volume vs brightness |

</details>

<details>
<summary><b>📺 HDR & Video Pipeline</b></summary>

| Feature | Description |
|---|---|
| **Shader-Based HDR Pipeline** | Powered by [hdr-toys](https://github.com/natural-harmonia-gropius/hdr-toys) — 77 bundled GLSL shaders |
| **Four HDR Modes** | BT.2100 PQ (HDR10), BT.2100 HLG, BT.2020 gamut mapping, Linear HDR |
| **SDR-to-HDR Boost** | Boost SDR content into HDR range when using Linear HDR pipeline |
| **GPU Deband** | CPU (gradfun) or GPU deband with configurable iterations, threshold, range, grain |
| **Smart Render Backend** | Auto-selects between OpenGL/Vulkan and gpu/gpu-next based on device support |
| **Automatic Black-Bar Cropping** | Optional analysis detects and removes encoded black borders on supported videos |

</details>

<details close>
<summary><b>🔥 Thermal & Battery Management</b></summary>

| Feature | Description |
|---|---|
| **ThermalMonitor** | Samples thermal headroom every 10s during playback |
| **Adaptive Shader Budget** | Ambient shader budget auto-capped based on thermal headroom |
| **Anime4K Proactive Throttling** | Auto-downgrades Anime4K quality when thermal headroom drops below 40% |
| **Background Poll Optimization** | Position poll interval doubles when controls are hidden, cutting JNI wake-ups 50% |
| **Stats Poll Backoff** | Stats page poll loop backs off from 1s to 2s when playback is paused |

</details>

<details close>
<summary><b>🧩 Anime4K & Upscaling</b></summary>

| Feature | Description |
|---|---|
| **7 Preset Quality Tiers** | Off, A, B, C, A+, B+, C+ with clean switching |
| **Quality Tiers in Decoder Settings** | Fast / Balanced / High quality choices |
| **4K/8K Safety Guard** | Auto-disables Anime4K for high-resolution content |
| **Thermal-Guarded Selection** | Auto-downgrades quality tier under thermal pressure before frame drops |

</details>

<details close>
<summary><b>💡 Ambient Mode</b></summary>

| Feature | Description |
|---|---|
| **Two Visual Modes** | GLOW and FRAME_EXTEND — both rendered via custom GLSL at runtime |
| **15+ Configurable Parameters** | Blur samples, glow intensity, saturation, warmth, vignette, dither noise, and more |
| **Shader Recompilation Caching** | Skips recompilation when parameters match last compiled version |

</details>

<details close>
<summary><b>📝 Subtitle System</b></summary>

| Feature | Description |
|---|---|
| **Dual Subtitle Support** | Primary + secondary with auto-offset to prevent overlap |
| **ASS Override Modes** | Smart force/scale handling for secondary subtitles |
| **Comprehensive Styling** | Font, size, bold, italic, border, shadow, colors, justification, scale by window |
| **Three Online Search Modes** | Wyzie, SubtitleHub (6 aggregated sources), and Hybrid (both merged) |
| **TMDB Integration** | Full media search with season/episode browsing for subtitles |
| **Subtitle Font Manager** | Choose a font directory, reload fonts, clear the cache, and select a default subtitle font |
| **Speech-to-Subtitle Generation** | Experimental subtitle generation from the active audio using supported cloud or offline Whisper providers |
| **Explicit Subtitle Off** | Disable subtitles directly without cycling through every available track |

</details>

<details close>
<summary><b>🎮 Player Controls</b></summary>

| Feature | Description |
|---|---|
| **Fully Customizable Layout** | Four configurable zones (top-left/right, bottom-left/right) + portrait bottom row |
| **25+ Button Types** | Cast, Mirror, Vertical Flip, A-B Loop, Custom Skip, Background Playback, Ambient, and more |
| **Custom User Buttons** | Create arbitrary buttons executing Lua, JavaScript, or mpv commands |
| **Landscape/Portrait Adaptive Layouts** | Completely different control layouts per orientation |
| **One-Tap Control Unlock** | When playback controls are locked, tap the unlock button at the top-left or top-right according to the side you touch |
| **Double-Back Unlock** | While controls are locked, the first Back press shows a reminder; a second quick press unlocks them |
| **Hide Button Backgrounds** | Transparent buttons with only icons visible |
| **Centralized "More Sheet"** | Quick access to all player buttons and custom controls |
| **In-Player Settings** | Toggle 10+ settings (gestures, PiP, UI behavior) without leaving playback |

</details>

<details close>
<summary><b>📺 Google Cast</b></summary>

| Feature | Description |
|---|---|
| **Native Cast Button** | Standard stateful Google Cast route icon in both portrait and landscape player controls |
| **Device Discovery** | Google Cast framework discovery and native device chooser for Chromecast and Cast-enabled TVs |
| **Position Handoff** | Transfers the current title, play state, duration, and playback position to the receiver |
| **Local File Casting** | Tokenized temporary LAN server exposes `file://` and `content://` media with byte-range seeking and CORS headers |
| **Remote Stream Casting** | Direct handoff for receiver-accessible HTTP and HTTPS media URLs |
| **Expanded Remote Controls** | Cast SDK controller, notification, lock-screen actions, reconnection, and receiver volume controls |
| **Return to Phone** | Restores local playback at the receiver's latest position when the Cast session ends |

> Cast uses Google's Default Media Receiver. The TV/Chromecast must support the media container and codecs; mpv-only formats are not transcoded automatically.

</details>

<details close>
<summary><b>🧭 Smart Orientation</b></summary>

| Feature | Description |
|---|---|
| **8 Orientation Modes** | Free, Video (auto aspect ratio), Portrait, Reverse Portrait, Sensor Portrait, Landscape, Reverse Landscape, Sensor Landscape |
| **Persistent Per-Video** | Orientation remembered per-video across sessions |

</details>

<details close>
<summary><b>🔍 File Browser & Navigation</b></summary>

| Feature | Description |
|---|---|
| **Dual Browser Modes** | Album View (folder grid) and Tree View (file manager hierarchy) |
| **Folder Pinning** | Pin frequently accessed folders to top |
| **Single-Child Auto-Flatten** | Folders with one subfolder auto-flatten for faster browsing |
| **Auto-Scroll to Last Played** | Opens to the last played video position |
| **Recursive File/Folder Counts** | Shows total video count, duration, size computed recursively |
| **"NEW" Badges** | Configurable threshold for new video indicators |
| **Grid/List Layout** | Per-orientation column count settings |
| **Multi-Protocol Network** | Built-in SMB, FTP, and WebDAV clients |
| **Syncplay Rooms** | Join a Syncplay server room to synchronize pause, resume, seeking, and playback position with other viewers |
| **Responsive & Dual-Pane Layouts** | Automatic grid sizing plus optional folder/settings dual-pane views on tablets |
| **Audio Library Mode** | MediaStore and filesystem audio browsing with square artwork, metadata titles, and mixed sibling playlists |
| **Home-First Back Navigation** | Main tabs return to Home before Back exits the app; selection, search, and nested screens handle Back first |
| **Swipeable Main Tabs** | Swipe between main destinations with a sliding dock highlight; nested category tabs remain selectable by tapping |
</details>

<details close>
<summary><b>🎵 Music Library & Audio Player</b></summary>

| Feature | Description |
|---|---|
| **Local Music Library** | Browse songs, albums, artists, and audio playlists with cover art, search, sorting, and grid/list views |
| **Choose Your Music Source** | Switch the Music tab between local storage, Jellyfin, and Navidrome |
| **Library Filters** | Exclude selected audio folders and set a minimum track duration |
| **Dedicated Now Playing View** | Artwork, track metadata, playback controls, and an up-next queue in a music-focused layout |
| **Lyrics** | View local or embedded lyrics, fetch online lyrics from LRCLIB, and switch between available sources |
| **Four Audio Visualizers** | Choose Blob, Galaxy, Cuboid, or Particle visualizations, with an optional audio-reactive wavy seekbar |
| **Audio Playlists & Favorites** | Create local audio playlists, keep favorite tracks together, and start normal or shuffled playback |

</details>

<details close>
<summary><b>🎧 Navidrome / Subsonic Music Streaming</b></summary>

| Feature | Description |
|---|---|
| **Subsonic API Integration** | Stream music from Navidrome and compatible Subsonic servers using token/salt authentication |
| **Multiple Servers** | Save named servers, switch the active server, and manage connections from the app |
| **Flexible Sign-In** | Connect with a username and password, or a supported app password/token |
| **Music Discovery** | Quick mixes, recently added albums, artist browsing, and artwork-rich album and playlist detail views |
| **Library Search** | Search the server for songs, albums, and artists |
| **Server Playlists & Favorites** | Browse server playlists and sync favorite songs, albums, and artists; starred songs appear in a Favorites collection |
| **Play All & Shuffle** | Start an album or playlist as a playback queue with track titles, artists, and cover art |
| **Display Preferences** | Choose grid/list views and track sorting preferences |

> Requires a music-server account and a reachable server. Available functionality depends on the server's Subsonic API and authentication support.

</details>

<details close>
<summary><b>🍿 Jellyfin Client (Expressive Cinematic UI)</b></summary>

| Feature | Description |
|---|---|
| **Native Server Integration** | Direct connection with Jellyfin accounts, fast token authentication, and multi-server management |
| **Material 3 Expressive UI** | Cinematic interface with artwork-rich browsing, detail sheets, and dedicated music views |
| **Featured Hero Banner** | Auto-advancing 16:9 backdrop banner with smooth gradient scrims, ratings, badges, and quick play |
| **Continue Watching & Recently Watched** | Horizontal resume carousels with relative timestamps and progress bars tracking playback progress |
| **Library Filter Chips** | Instant switching between Movies, TV Shows, Anime, Music, and BoxSets with dynamic item counts |
| **Poster & Backdrop Cards** | 2:3 vertical posters and 16:9 backdrop cards with community ratings, release years, and unplayed badges |
| **Cinematic Detail Sheet** | Full-bleed modal sheet with backdrops, floating posters, storyline synopsis, and season/episode picker |
| **Server-Synced Favorites** | Heart action synced bidirectionally with your Jellyfin server account (`UserData.IsFavorite`) |
| **Direct & Transcoded Streaming** | High-performance direct stream playback with audio track and subtitle stream switching |

</details>

<details close>
<summary><b>⚡ Unified Media & Torrent Streaming</b></summary>

| Feature | Description |
|---|---|
| **Sequential Torrent Engine** | Powered by high-speed native Go bridge (`anacrolix/torrent`) with sequential piece prioritization |
| **Instant Streaming** | Stream magnet links, `.torrent` files, direct web streams (HLS, MP4), and YouTube URLs |
| **Cinematic Discovery** | Hero banner carousel, Continue Watching row, and 2:3 vertical poster cards for saved media |
| **Automated TMDB Enrichment** | Fetches posters, backdrops, storyline synopsis, release years, and media types via Wyzie/TMDB |
| **Cinematic Media Details** | Modal bottom sheet with floating poster, metadata badges, "Watch Now / Resume", and "Copy Magnet" |
| **Intelligent Episode Parser** | Robust parser supporting anime numbering, season/episode formats (S01E02, 1x02), and quality tags |
| **Episode Search & Sorting** | Filter and sort episodes within multi-file torrents with watched status checkmarks |
| **Unified Media Hub** | Save direct streams, YouTube links, and torrents into your collection with one-tap ingestion |

</details>

<details close>
<summary><b>🤖 AI Integration</b></summary>

| Feature | Description |
|---|---|
| **Provider Support** | OpenAI, Anthropic, Groq, OpenRouter, Together, OpenCode Zen, and a custom OpenAI-compatible server (HTTPS, or plain HTTP only on this device or a private LAN address) with provider-specific models and API protocols |
| **AI Subtitle Translation** | Translate subtitles with custom prompts |
| **AI Subtitle Formatting** | Reformat subtitle styling with custom prompts |
| **AI File Renaming** | Bulk rename video files with custom rename prompts |
| **Reasoning-Safe Parsing** | Removes reasoning blocks and code fences while accepting structured provider responses and citations |
| **Speech Providers** | Cloud transcription plus experimental offline Whisper subtitle generation |

</details>

<details close>
<summary><b>📜 Scripting & Editor</b></summary>

| Feature | Description |
|---|---|
| **Dual Language** | Lua (.lua) and JavaScript (.js) script support |
| **Sora Code Editor** | Built-in editor with TextMate syntax highlighting |
| **Runtime Script Loading** | Enable/disable scripts without restarting |
| **Lua Module Support** | Recursive `script-modules/` synchronization enables custom scripts to use `require()` helpers |
| **Config Editor** | Built-in editor for mpv.conf and input.conf |

</details>

<details close>
<summary><b>⚙️ Utilities</b></summary>

| Feature | Description |
|---|---|
| **Stats Page 6** | Live system monitor: FPS, dropped frames, codecs, network sparkline, battery |
| **Video Compressor** | Built-in FFmpeg-based compression with presets |
| **12 Video Filter Presets** | Vivid, Cinematic, Dramatic, Ghibli Style, Neon Pop, Deep Black, and more |
| **Custom Skip Segments** | Intro/outro/recap/credits/preview detection from IntroDB, TIDB, AniSkip, Anime Skip |
| **A-B Loop** | In-player looping with visual markers on seekbar |
| **Frame Navigation** | Frame-by-frame forward/backward with frame number display |
| **Sleep Timer** | Built-in with quick presets (15/30/45/60 min) |
| **Adaptive Background Playback** | Auto-PiP on Home, auto-resume after screen unlock |
| **Unified Background Playback** | One persistent audio/video switch; Back can return to browser lists without stopping the current media |
| **Notification Styles** | None, Media, or Progress with Chapters (Android 16+) |
| **Safe Area / Window Offset** | Prevents camera notch overlap |
| **Display Cutout Mode** | Full-bleed on notch devices |
| **Remember Brightness** | Persists brightness level set during playback |
| **M3U Playlist Support** | Parse and play local M3U playlists |
| **yt-dlp Integration** | High-performance streaming support for YouTube, Twitch, Bilibili, and more via a native Python bridge (SDK 29+ bypass) |
| **yt-dlp Quality Controls** | Independent codec, resolution, FPS, HDR, container, and audio-bitrate preferences |
| **Dynamic Refresh Rate** | Matches supported display refresh rates to the current video's frame rate for smoother motion |
| **Secure Folder** | PIN-protected access with optional biometrics, media move/restore actions, and a hideable entry point |
| **Screenshot Templates** | Filename placeholders for source name, playback position, and millisecond-accurate timestamps |

</details>

</details>

[Full changelog](CHANGELOG.md)

<a id="showcase"></a>

## 📸 Screenshots

<div align="center">

<img src="docs/branding/showcase/01-local-media.webp" width="100%" alt="QuantumMPV: local media playback">

<img src="docs/branding/showcase/02-video-library.webp" width="49%" alt="QuantumMPV: video library">
<img src="docs/branding/showcase/03-up-next.webp" width="49%" alt="QuantumMPV: now playing queue">

<img src="docs/branding/showcase/04-music-library.webp" width="49%" alt="QuantumMPV: music library">
<img src="docs/branding/showcase/05-now-playing.webp" width="49%" alt="QuantumMPV: music player">

<img src="docs/branding/showcase/06-profile.webp" width="49%" alt="QuantumMPV: profile screen">
<img src="docs/branding/showcase/07-about.webp" width="49%" alt="QuantumMPV: About screen">

</div>

## 🔗 Links

<div align="center">

<a href="https://t.me/Quantummpv"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/support/telegram-card-dark.svg"><img src="docs/assets/support/telegram-card-light.svg" width="100%" alt="Join the QuantumMPV Telegram group: release updates, help and feedback. Opens t.me/Quantummpv"></picture></a>

<a href="https://simplyfahim.pages.dev/pay-options"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/support/support-card-dark.svg"><img src="docs/assets/support/support-card-light.svg" width="100%" alt="Support my work: see all the ways to send a tip. Opens simplyfahim.pages.dev/pay-options"></picture></a>

<a href="https://simplyfahim.pages.dev/contactme"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/support/contact-card-dark.svg"><img src="docs/assets/support/contact-card-light.svg" width="100%" alt="Contact me: email and social links. Opens simplyfahim.pages.dev/contactme"></picture></a>

</div>

## 📥 Download

Signed builds are published on [GitHub Releases](https://github.com/SimplyFahimOfficial/QuantumMPV/releases/latest). Most phones need the `arm64-v8a` APK. Version 2.0.0 is based on [mpvRx v3.4.0](https://github.com/Riteshp2001/mpvRx).

```bash
sha256sum QuantumMPV-arm64-v8a-<version>.apk   # compare with the SHA-256 shown on the release page
gh attestation verify QuantumMPV-arm64-v8a-<version>.apk --repo SimplyFahimOfficial/QuantumMPV
```

### Release Variants

| Variant | Description |
|---|---|
| `standard` | Main release with in-app update support |
| `noVulkan` | Vulkan-free native distribution, packaged as a universal APK |
| `fongmi` | Alternate native distribution with MediaCodec/Vulkan support, packaged as a universal APK |
| `playstore` | Google Play App Bundle: no self-update, yt-dlp, torrents or payment links |
| `fdroid` | No Google Cast or Play services, self-update, yt-dlp or torrents; [not yet in the F-Droid catalogue](docs/STORE_DISTRIBUTION.md) |

### APK Variants

| Variant | Description |
|---|---|
| `universal` | Works on all supported devices |
| `arm64-v8a` | Recommended for most current Android devices |
| `armeabi-v7a` | For older 32-bit ARM devices |
| `x86` | For 32-bit Intel and AMD Android devices |
| `x86_64` | For 64-bit Intel and AMD Android devices |

> **Updating an older preview install?** If in-app update checking fails, open the [current preview manifest](https://simplyfahimofficial.github.io/QuantumMPV/latest.json), choose the `assets` entry matching your app flavor and device ABI, and download its APK. If an asset URL still uses `fahimofficial.github.io` and returns 404, replace only that hostname with `simplyfahimofficial.github.io`. Install the APK over the existing app. Preview and stable builds use the same signing key; do not uninstall first, so Android can preserve your app data.

For help, reproducible bug reports, or feature suggestions, start with the [support guide](SUPPORT.md) and [existing issues](https://github.com/SimplyFahimOfficial/QuantumMPV/issues). [Report a bug](https://github.com/SimplyFahimOfficial/QuantumMPV/issues/new?template=bug_report.md) · [Suggest a feature](https://github.com/SimplyFahimOfficial/QuantumMPV/issues/new?template=feature_request.md). Contributions, testing, documentation and translations are welcome through pull requests.

## 🔋 Battery Optimization guide for Mpv

Start with the default configuration and add options only when you need them.

- **Use `gpu` not `gpu-next`** — gpu-next is a Vulkan-based renderer that keeps the GPU awake for no reason when playing normal video. The classic `gpu` backend is lighter and uses the OpenGL driver stack, which on most Android devices has better power characteristics.
- **Disable Vulkan entirely.** Vulkan is great for Video Playback but also Heavy.
- **Use the `fast` mpv profile.** It's literally built into QuantumMPV use that Mpv Profiles and Set it to Default  or in _mpv.conf_ `profile=fast`
- **Consider shader cost.** Effects such as Anime4K process frames during playback and can increase GPU workload and battery use. Disable them or choose a lighter preset when battery life is a priority.
- **Use custom scaling selectively.** Filters such as `scale=ewa_lanczossharp`, `dscale=mitchell`, and `cscale=sinc`, as well as multiple `glsl-shaders`, can require more GPU work than default settings. Add them incrementally and compare battery use on your device.

mpv's default config with `profile=fast` and the `gpu` backend can be a lower-workload starting point. Battery use varies by device, video, renderer, and configuration, so add custom filters or shaders one at a time and compare their impact during playback.

_The battery readings noted here come from my own testing and may vary by device, video, and configuration. Playback measurements are available on Page 6 under More Settings._

<a id="build"></a>

## 🔨 Build from source

### Requirements

- JDK 17
- Android SDK with modern build tools installed
- Git
- Python 3

### Debug Build

```powershell
python tools/verify_native_artifacts.py --download
./gradlew.bat :app:assembleStandardDebug
```

<a id="release-notes-for-maintainers"></a>

## 🚀 Release Notes For Maintainers

The full procedure, required secrets and verification steps are in [docs/RELEASE.md](docs/RELEASE.md); the CI/CD architecture is described in [docs/CI_CD.md](docs/CI_CD.md).

To cut a signed GitHub release through Actions, configure these secrets (preferably as environment secrets of the `production` and `preview` environments):

| Secret Name | Description |
|---|---|
| `SIGNING_KEYSTORE` | Base64-encoded keystore file (`.jks` or `.keystore`) |
| `SIGNING_KEY_ALIAS` | Key alias inside the keystore |
| `SIGNING_STORE_PASSWORD` | Password for the keystore |
| `KEY_PASSWORD` | Password for the signing key |

Then bump the version in a pull request with `python3 tools/prepare_release.py X.Y.Z` (this updates `versionName` and `releaseVersionCode` in `app/build.gradle.kts`), rename the existing `## Unreleased` heading in `CHANGELOG.md` to `## X.Y.Z` (do not add a new version heading above it), and merge after CI passes. Run the **Prepare Release** workflow, or create a tag on that master commit and push it. Replace `X.Y.Z` below with the prepared `versionName`:

```bash
git fetch origin master
VERSION=X.Y.Z
RELEASE_COMMIT=origin/master
git tag -a "v${VERSION}" "$RELEASE_COMMIT" -m "Release version ${VERSION}"
git push origin "v${VERSION}"
```

Confirm `RELEASE_COMMIT` is the prepared merge commit from fetched `master`; if `master` has advanced, use that commit's SHA instead of `origin/master`. The release workflow verifies that the tagged commit is on `master`, its `versionName` and first changelog heading match, and its required checks passed.

Preview releases use the prepared `versionName`; replace the `X.Y.Z` placeholder below with that version:

```bash
git tag -a "vX.Y.Z-preview.N" -m "Preview release X.Y.Z"
git push origin "vX.Y.Z-preview.N"
```

Replace `N` with the next unused preview sequence number for that version, following the **Prepare Release** workflow.

<a id="acknowledgements"></a>

<a id="credits--third-party-licenses"></a>

## 🙏 Credits

### QuantumMPV credits
QuantumMPV is an independent continuation and rebrand of the mpvRx codebase, maintained by **FAHIM**. The project name, logo, repository, and current maintainership belong to **FAHIM**; upstream projects and community contributions remain credited below.

### Built with open source
Thank you to the player projects, music apps, libraries, and individual contributors whose work makes QuantumMPV possible.

| Explore the credits | Includes |
|---|---|
| [Playback & player projects](CITATION.md#playback--player-projects) | mpv-android, mpvExtended, mpvKt, MpvRex, Next Player |
| [Music & media apps](CITATION.md#music--media-apps) | PixelPlayer, Gramophone, AFinity, Chora |
| [Video processing & streaming](CITATION.md#video-processing--streaming) | hdr-toys, anacrolix/torrent |
> Special thanks to [SunnyVishnu3](https://github.com/SunnyVishnu3) for the `yt-dlp` native integration and SDK 29+ bypass logic.

See the complete [credits and citation information](CITATION.md), including the upstream [mpvRx project](https://github.com/Riteshp2001/mpvRx), inspiration projects, third-party libraries, and individual contributors.

[All QuantumMPV contributors](https://github.com/SimplyFahimOfficial/QuantumMPV/graphs/contributors)

> Special thanks to [SunnyVishnu3](https://github.com/SunnyVishnu3) for the `yt-dlp` native integration and SDK 29+ bypass logic.

<a id="license"></a>

## 📄 License

Distributed under **GNU Affero General Public License v3.0 (AGPL-3.0-or-later)**. See [LICENSE](LICENSE). Code of conduct: [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md). Privacy: [PRIVACY.md](PRIVACY.md).

<a id="community"></a>

## 📬 Contact

<div align="center">

<a href="https://instagram.com/SimplyFahimofficial"><img src="https://img.shields.io/badge/Instagram-@SimplyFahimofficial-E4405F?style=for-the-badge&logo=instagram&logoColor=white" alt="Instagram: @SimplyFahimofficial"></a>
<a href="mailto:SimplyFahim@tuta.io"><img src="https://img.shields.io/badge/Tuta_Mail-SimplyFahim@tuta.io-850122?style=for-the-badge&logo=tuta&logoColor=white" alt="Tuta Mail: SimplyFahim@tuta.io"></a>
<a href="mailto:simplyfahimofficial@gmail.com"><img src="https://img.shields.io/badge/Gmail-simplyfahimofficial@gmail.com-EA4335?style=for-the-badge&logo=gmail&logoColor=white" alt="Gmail: simplyfahimofficial@gmail.com"></a>
<br>
<a href="https://SimplyFahim.pages.dev"><img src="https://img.shields.io/badge/Website-SimplyFahim.pages.dev-111827?style=for-the-badge&logo=googlechrome&logoColor=white" alt="Website: SimplyFahim.pages.dev"></a>
<a href="https://github.com/SimplyFahimOfficial"><img src="https://img.shields.io/badge/GitHub-SimplyFahimOfficial-24292F?style=for-the-badge&logo=github&logoColor=white" alt="GitHub: SimplyFahimOfficial"></a>

</div>

## Star History

<a href="https://www.star-history.com/#SimplyFahimOfficial/QuantumMPV&type=date&legend=top-left">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=SimplyFahimOfficial/QuantumMPV&type=date&theme=dark&legend=top-left" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/svg?repos=SimplyFahimOfficial/QuantumMPV&type=date&legend=top-left" />
   <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=SimplyFahimOfficial/QuantumMPV&type=date&legend=top-left" />
 </picture>
</a>

---

<a id="support"></a>
<a id="support-development"></a>
<a id="simplyfahimsbi"></a>

<div align="center">

## 💚 Support the Project

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/support/banner-dark.svg">
  <img src="docs/assets/support/banner-light.svg" width="100%" alt="Support the project: QuantumMPV">
</picture>

QuantumMPV is free and ad-free. If it makes your movie nights better, a small donation keeps development going.

<a href="https://simplyfahim.pages.dev/pay/"><img src="docs/branding/upi-card.png" width="360" alt="UPI QR code to pay Md Fahim, UPI ID SimplyFahim@sbi. Tap to open UPI payment options."></a>

### 👆 Tap the card to open UPI payment options

**Payee:** Md Fahim · **UPI ID** (tap the copy button)

```
SimplyFahim@sbi
```

<a href="https://simplyfahim.pages.dev/pay/"><img src="https://img.shields.io/badge/Pay_with-UPI-6D1FEF?style=for-the-badge&logo=googlepay&logoColor=white" height="44" alt="Pay with UPI"></a>
<a href="https://simplyfahim.pages.dev/pay-options"><img src="https://img.shields.io/badge/More_ways-to_pay-0B0B0F?style=for-the-badge" height="44" alt="More ways to pay"></a>

<sub>You choose the amount. Check that your UPI app shows <b>Md Fahim</b> before you pay.</sub>

</div>
