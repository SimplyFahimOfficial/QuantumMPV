# Upstream synchronization inventory: mpvRx 3.2.0

The standing record of what QuantumMPV has taken from [Riteshp2001/mpvRx](https://github.com/Riteshp2001/mpvRx),
what it has not, and why. It answers issues #235 (v3.1.1) and #243 (v3.2.0). Update it in the same pull request
as every later port. Policy: [UPSTREAM_SYNC.md](UPSTREAM_SYNC.md). Earlier reviews:
[UPSTREAM_3_0_SYNC_REVIEW.md](UPSTREAM_3_0_SYNC_REVIEW.md), [upstream-sync-audit-2026-11.md](upstream-sync-audit-2026-11.md).

## Pinned references

| What | Value |
| --- | --- |
| QuantumMPV base of this review | `master` at `5468d751` (2026-12-03), version 2.0.0 |
| Last shared commit | `a83c3493` (2026-08-21), upstream tag `v2.2.2` |
| QuantumMPV commits since then | 1,884 |
| Upstream `v3.0.2` | `f6c14077` (2026-10-25), 1,018 commits after the shared commit |
| Upstream `v3.1.1` | `501f1099` (2026-11-23), 1,258 commits |
| Upstream `v3.2.0` (stable baseline) | `5866ca52` (2026-11-28), 1,345 commits |
| Upstream `master` evaluated | `3b97256f` (2026-12-04), 32 commits after `v3.2.0` |
| Native backend | [mpvlibAndroid `v1.1.8.9`](https://github.com/Riteshp2001/mpvlibAndroid/releases/tag/v1.1.8.9), used by `v3.2.0` and by `3b97256f` |

Upstream tags are source references only. QuantumMPV keeps its own version, application id, signing, updater
and release channels.

## Status words

| Status | Meaning |
| --- | --- |
| Already implemented | QuantumMPV has it, from an earlier port or its own work. |
| Imported | Taken in this pull request with upstream's logic. |
| Adapted | Taken in this pull request, changed to fit QuantumMPV. The row says how. |
| Pending for the next PR | Wanted or plausible, not ported yet. The row says what it waits on. |
| Intentionally different | QuantumMPV keeps its own behaviour, usually because upstream removed or replaced a feature QuantumMPV keeps. |
| Rejected | Not wanted, with the technical reason. |

## How the two trees were compared

A plain merge or diff is useless here: upstream code lives in `app.gyrolet.mpvrx` and QuantumMPV's in
`com.quantummpv.app`, so every Kotlin file differs by path. `tools/upstream_sync_compare.py` maps upstream paths
and package names onto QuantumMPV's and then sorts every file by what happened to it since the shared commit:

```sh
git clone https://github.com/Riteshp2001/mpvRx /tmp/mpvRx
python3 tools/upstream_sync_compare.py /tmp/mpvRx v3.2.0
python3 tools/upstream_sync_compare.py /tmp/mpvRx v3.2.0 --list upstream-changed-only
```

Result for `v3.2.0` against `5468d751` (Kotlin sources under `app/src/main/java`; `3b97256f` differs by a
handful of files):

| What happened since `a83c3493` | Kotlin files | Meaning for a sync |
| --- | --- | --- |
| Changed in both | 282 | Hand port only. Includes `PlayerViewModel` (7,239 lines here, 9,151 upstream), `PlayerActivity`, `PlaybackSession` (2,029 against 3,972) and `MediaPlaybackService`. |
| Added in both, differently | 134 | Features both sides built or QuantumMPV ported and then changed. |
| Only upstream changed it | 81 | Candidates for a direct import, but most call code from the two rows above. |
| New upstream, absent here | 274 | Upstream-only features (motion interpolation, floating lyrics, TV controls, frame capture, DLNA, ...). |
| New here, absent upstream | 90 | QuantumMPV-only work (Media3 session layer, glass renderer, intent sanitizer, auto crop, ...). |
| Deleted upstream, still here | 25 | Mostly features upstream removed and QuantumMPV keeps. |
| Identical | 49 | |

No file was overwritten with its upstream version and no conflict side was taken wholesale.

## Native playback backend: Imported

| Item | Before | Now |
| --- | --- | --- |
| Standard, no-Vulkan | mpvlib 1.0.10 (mpv 0.41-dev, FFmpeg n9.0) | mpvlib 1.1.8.9 (mpv 0.42.0, FFmpeg n9.1) |
| FongMi | mpvlib-fongmi 1.0.9 | mpvlib-fongmi 1.1.8.9 (FongMi mpv 0.42.0-dev `g78fcc8320`, FongMi FFmpeg `1a6411b`) |

Files: `native-artifacts.json`, `native-artifacts.properties`, `app/src/main/assets/native-build-metadata.properties`,
`tools/verify_native_artifacts.py`, `tools/test_native_artifacts.py`. Verification, the changed package check and
the behaviour that changes with the native side are in [NATIVE_ARTIFACT_AUDIT.md](../NATIVE_ARTIFACT_AUDIT.md),
section "mpvlib 1.1.8.9".

- No JNI binding in the app had to change: the standard and no-Vulkan Java API only gained members, and the
  FongMi-only calls the app uses (`attachOsdSurface`, `detachOsdSurface`) are still looked up by reflection
  behind `BuildConfig.MPV_SUPPORTS_DOLBY_VISION_DIRECT`.
- `MPV_SUPPORTS_FONGMI_EXTENSIONS` gates the newly ported Vulkan frame-import and Profile 7 controls. It is
  false in standard/noVulkan and true only in FongMi. The pinned FongMi ELF contains both option names;
  the other two libraries do not. Motion interpolation and in-place Surface-swap flags remain unported.
- Build variants, ABI splits, signing and version codes are untouched.

## Playback features

Commits are upstream hashes. "Device" means the change cannot be judged without playing media on hardware,
which was not available for this review.

| Feature | Upstream | Status | Notes |
| --- | --- | --- | --- |
| Thermal headroom interpretation | `4b30db33` | Adapted | QuantumMPV had the same bug: `PowerManager.getThermalHeadroom` reports the envelope **in use** (1.0 is severe throttling) and it was read as margin left, so a cool phone was capped to 4 to 8 ambient samples and lost Anime4K quality while a hot one was uncapped. Now converted, with `NaN` and rate-limit handling. Upstream kept the ambient bands at 0.40/0.60/0.80 of remaining headroom, which after the fix cap everything above roughly 33 °C skin temperature; here they are 0.05/0.15/0.30 (1.5, 4.5 and 9 °C below severe throttling, from Android's 30 °C linear scale). The ambient cap, the Anime4K downgrade and the 10 s sampling loop are all kept. `ThermalMonitor.kt`, `PlayerViewModel.kt`, `ThermalMonitorTest`. Not checked on a device. |
| Dolby Vision passthrough | `39472fff`, `9ff79362` | Already implemented; decoder gate Adapted | Direct output was ported earlier. New: it is offered and used only when the device has a Dolby Vision MediaCodec decoder; without one direct output left audio with no picture. `DolbyVisionDirect.kt`. |
| Dolby Vision Profile 7 configuration | `a064c699` | Adapted | Four-way setting (automatic, preserve, HDR10, Profile 8.1), FongMi only. Automatic retains QuantumMPV's existing P7-to-8.1 conversion for direct output and preserve otherwise, instead of changing to upstream's newer decoder-matched `auto`. Explicit choices survive output changes; `mpv.conf` ownership wins. `FongMiPlaybackOptions.kt`, `DecoderPreferencesScreen.kt`, `PlaybackSession.kt`, `PlaybackOptionsTest`. Device. |
| HLS quality selection | `19851bc3` | Adapted | mpv lists HLS variants and MPEG-TS programs as editions and shows only the selected one's tracks, so the quality sheet had nothing to offer for a master playlist. The sheet now lists the editions and switches with the `edition` property; for these streams mpv 0.42.0 switches the tracks in place without reloading (`player/command.c`; not confirmed for the FongMi fork). Different from upstream: limited to `hls` and `mpegts` so Matroska editions are not shown as qualities, and `edition` is set back to `auto` before the next load because it is a global option. The default stays `hls-bitrate=no` (first variant); upstream switched to the highest bitrate, which raises decode load and data use, so that is left as an owner decision. `PlayerNodes.kt`, `PlaybackSession.selectEdition`, `PlayerViewModel.kt`, `EditionQualityTest`. Device. |
| Audio at the start of a file | `96be9000` | Adapted | The transition mute was lifted 180 ms after playback restarted, cutting the first 0.2 to 0.7 s. A load now stays paused inside mpv until `PLAYBACK_RESTART`, unmutes, then starts; a 1.5 s failsafe ends the hold. Different from upstream: the hold also covers the saved-position path (`completePositionRestore`), which is the default for video here; pause reads, writes and events during the hold use the requested state; the pause button's `set pause` command is recorded as a pause request so the release cannot override it; and a seek during the transition mute no longer leaves audio muted. `PlaybackSession.kt`. `PlaybackStartGateTest` exercises eight load/restore/pause/restart/failsafe/stop interleavings through the production gate. Native timing and audio still require a device. |
| Reduced background CPU | `1ab3ef3d` | Adapted | The 30 Hz visualizer loop and the audio capture stop while the player is not visible. Not taken: the crash-monitor part (no such class here) and suspending the paused position poll, which needs a foreground signal that can wake it. `BlobComposable.kt`, `AudioPlayerControls.kt`. |
| Cache preservation across Surface loss | `0571a576`, `69dd8b7b` | Already implemented; light decoding Pending | QuantumMPV never deselects the video track when a Surface goes away, which is the fix upstream arrived at. Decoding a kept track cheaply in the background (`hwdec=no`, keyframes only) is not ported. Device. |
| Aspect preset resets zoom, PiP source rect, exact seeks | `b27989cb`, `1407597a`, `66d1a4d6` | Already implemented | Earlier ports and checks. |
| Ignore audio focus | `fd7e000f` | Already implemented | |
| Equalizer and AutoEq | `a45ed217`, `ea449b49` | Already implemented | AutoEq with upstream's download rules. The SOFA/HRTF half is under spatial audio. |
| Cast from another subnet | `4c4216c8` | Already implemented | |
| GPU motion interpolation | `76fe0bce`, `1da59efd`, `eb50303b` | Pending | FongMi only. The pinned FongMi library now has the option; the controller, sheet and settings (about 850 lines) are not ported. It is GPU-heavy and must stay off by default and behind the thermal monitor. Device. |
| MediaCodec embedding | `8c388a23`, `0bdd6f33` | Pending | Needs upstream's surface host and `android-video-rect` placement. Conflicts with shaders, HDR modes and the glass renderer, so it needs a policy like `PlayerGlassPolicy`. Device. |
| Vulkan frame import | `a064c699` | Adapted | FongMi-only Auto/Direct/Compute/Fragment setting for `android-vulkan-aimagereader-backend`, gated by Vulkan support and the user's Vulkan switch. Auto remains the default and native fallback is retained. Config ownership is available. `DecoderPreferences.kt`, `FongMiPlaybackOptions.kt`, `MPVView.kt`, `PlaybackSession.kt`. Device. |
| In-place Surface swap | `5b1a87cf` | Pending | FongMi `replaceSurface`. QuantumMPV switches renderers by owner token today. |
| Last-frame retention between videos | `keep-open` handling | Already implemented | `keep-open=yes` and the end-of-file handling exist here. Upstream's guard against showing the old frame while an audio file loads belongs to layout switching. |
| Linear HDR passthrough | `d9bbe4fe`, `0d67ef73`, `5a2b9cee`, `ad0c1563` | Pending | New hdr-toys PQ output mode plus an Astra update. QuantumMPV's four HDR modes are unchanged. A wrong HDR output is very visible, so this waits for an HDR display. Turning HDR output on by default is Rejected; upstream reverted that itself (`65b004bb`). |
| Custom video filter presets | `VideoSettingsFilterPresetsCard` changes | Pending | Interface work on a file both sides changed. |
| Live stream playback | `24459317`, `89bc3c59`, `29a078f0` | Pending | DLNA live streams and the SHOUTcast relay; DLNA itself is not ported. |
| Non-blocking seeking and scrubbing | `00ef73c7`, `741f09bb`, `9506a5ff`, `04c9d59f`, `a63ed8da` | Pending | Reworks scrubbing across seven files and serves main-thread reads from a cache. The cache needs an audit of every read-after-write call site first. Device. |
| Audio output selection, surround passthrough | `7711a516`, `c58c6dfa`, `39472fff` (part) | Adapted (driver/settings); system device sheet Pending | Auto/AudioTrack/AAudio/OpenSL ES and off/AC3/E-AC3/DTS/HD passthrough settings. Defaults stay Auto/off. Explicit drivers retain mpv's fallback list; passthrough temporarily uses AudioTrack without changing the stored output preference. Runtime reconfiguration is off the main thread, and `ao`/`audio-spdif` can be config-owned independently. `AudioPlaybackOptions.kt`, `AudioPreferencesScreen.kt`, `MPVView.kt`, `PlayerViewModel.kt`, `PlaybackOptionsTest`. No HDMI receiver available; actual bitstreaming unverified. The system media-output device picker from `c58c6dfa` remains pending. |
| Spatial audio | `883f2acc`, `a45ed217` (part) | Pending | The pinned libraries now link libmysofa, which the SOFA filter needs. |
| External audio discovery | `45832909`, `4937ad50` | Pending | |
| Subtitle rendering, styling, gestures | `762257f3`, `0a53cf61`; `d4c4edee`, `a4707b78` | Pending; window scaling Intentionally different | Native side is in (Hangul composition, fontconfig fallback, rounded boxes). Pinch-resize and panel gestures need a device. Upstream removed subtitle window scaling; QuantumMPV keeps its options. |
| Playback statistics and OSD layering | `37b87218`, `881aef15`, `de07fc46`, `a0d9b2fc` | Pending | Tied to layout switching. |
| Aspect ratio, zoom and pan | `bedd156f`, `e92e9780` | Intentionally different (zoom); DLNA Pending | QuantumMPV's `PlayerActivity.setupVideoTransformObserver` transforms the Android view/glass and compensates window-scaled subtitles; it never reads video aspect per zoom frame, so the aspect-cache fix has no corresponding read to fix. Preserve the custom subtitle scaling and glass path. The unrelated DLNA changes remain pending with that integration. |
| Audio focus and background reliability | `56a7deff`, `d875d695`, `ef3f8f9e` | Pending | The focus state machines differ (Media3 session layer). Device. |
| Music/video layout switching | `38333856`, `774b9eb7`, `a17e3a3c` | Pending | Depends on upstream's in-app music player (788 lines) that QuantumMPV does not have. |
| MediaCodec screenshot and teardown | `823afc1d`, `0bf19eb8` | Pending | Only meaningful with MediaCodec embedding. |
| Matroska | `64e2333f`, `956fffd6` | Pending | `.mka` tags and embedded artwork for the music library. `flatten-editions` handling exists. |
| Cast session | `053333f4` | Pending | Upstream refactor; QuantumMPV's controller differs. |
| Manual audio track memory | `1ec7b08b`, `38263c7a`, `134b8e4d` | Pending | Adds a database column, so it needs its own Room migration and migration test. |
| Start without the resume hold | `dd817561` | Pending | Playback would begin before saved tracks are restored. Device. |

Every upstream commit after `v3.0.2`, with its area and status, is in
[UPSTREAM_SYNC_INVENTORY_COMMITS.md](UPSTREAM_SYNC_INVENTORY_COMMITS.md).

## Where upstream removed something QuantumMPV keeps

These are Intentionally different. Nothing below was removed, and no existing preference key, default or
database schema changed in this pull request. New opt-in output settings do not migrate existing values.

| QuantumMPV keeps | Upstream change |
| --- | --- |
| Video mini player and swipe-down to minimize | Removed in `ea29fdb6` |
| Automatic black-bar cropping (`AutoCropAnalyzer`) | Added `5538710d`, made opt-in `d3a0be73`, removed `6cabae8b` |
| Background playback options | Collapsed into one switch in `bff78dd4`, `869748cb` |
| Playback continues after the task is cleared from Recents | Ended in `2bfe4c05` |
| Preview and stable update channels, updater, APK integrity check | Preview channel removed in `f9ddf21b`; signed CI beta updates `7115e340` |
| Two-finger speed swipe | Reverted in `a8f31f6e` |
| Subtitle window scaling | Removed in `a4707b78` |
| Bundled, checksum-verified subtitle fallback font | Font downloader added `d02073b4`, removed `2ab65372` |
| Baseline profiles | Removed in `7920c3cc`, `87187c32` |
| Quiet Geometry, themes, Liquid Glass as opt-in, launcher identity | Expressive redesign, Lavender default `7e73fec8`, festival and launcher icons |
| Thumbnail core and size limits | "Always every core, no size limit" `61b6045b` (Rejected: battery and heat) |
| No third-party telemetry | Measure SDK `5a4d3a21`, `549a6eea` (Rejected; upstream removed it in `8cca98f9`) |
| Dependabot | Removed in `5324f9c4` (Rejected) |
| HDR screen output off by default | On by default in `d9bbe4fe`, off again in `65b004bb` |

## Everything else

Not playback, so out of scope for this pull request. All Pending unless marked.

| Area | Upstream work | Status |
| --- | --- | --- |
| Library, thumbnails, MediaStore | Metadata versioning, watched threshold, hidden-folder badges, format badges, Media Info rebuild | Pending. Touches the indexer QuantumMPV customized. |
| Lyrics and artwork | Provider registry, floating lyrics, high-quality and motion artwork | Pending a privacy review: new third-party services and an overlay permission. |
| Network | DLNA, LAN discovery, SMB hardening | Pending; needs real servers. |
| Android TV and remote | TV controls, file picker, pairing server | Pending a security review (opens a local listener). |
| Snapshots, image viewer, ZIP media, media widget | New features | Pending. Snapshots need a Room migration. |
| Sheets, panels, toasts, theme controls | Interface redesign | Intentionally different where it replaces Quiet Geometry; otherwise Pending. |
| Play Store flavor | Scoped storage build | Intentionally different. |
| Torrent downloads, YouTube cookie recovery | New features | Pending a security review. |

## What was checked for this pull request

See the pull request for the commands and results. In short: the native artifact checks ran on the real AARs;
the thermal mapping, start gate, and output policy have unit tests that ran; changed Kotlin passes ktlint and
detekt locally. Compilation, full unit tests, Room migration instrumentation and Android lint run in CI; the PR
records the exact head and result rather than assuming a started job passed. Nothing was played on hardware, so
every behaviour above that depends on mpv, the decoder or the display is unverified.

## Suggested order for the next pull requests

1. Device pass over this pull request (start-of-file audio, HLS quality sheet, thermal caps, FongMi build).
2. Seeking and scrubbing rework, with the main-thread property cache (the stable property-flow identity part of `00ef73c7` is already imported).
3. Audio: system device picker, spatial audio, external audio discovery; receiver validation of output/passthrough settings.
4. FongMi: device validation of frame import/Profile 7 settings; motion interpolation (off by default).
5. Linear HDR passthrough and the hdr-toys update, on an HDR display.
6. MediaCodec embedding with its screenshot and teardown fixes.
7. Audio focus and background hand-off fixes; manual audio track memory with its migration.
