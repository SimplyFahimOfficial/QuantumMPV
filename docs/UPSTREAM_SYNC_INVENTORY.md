# Upstream synchronization inventory: mpvRx 3.2.0

The standing record of what QuantumMPV has taken from [Riteshp2001/mpvRx](https://github.com/Riteshp2001/mpvRx),
what it has not, and why. It answers issues #235 (v3.1.1) and #243 (v3.2.0). Update it in the same pull request
as every later port. Policy: [UPSTREAM_SYNC.md](UPSTREAM_SYNC.md). Earlier reviews:
[UPSTREAM_3_0_SYNC_REVIEW.md](UPSTREAM_3_0_SYNC_REVIEW.md), [upstream-sync-audit-2026-11.md](upstream-sync-audit-2026-11.md).

This is the playback phase ("Prompt 1"). QuantumMPV is **not** fully synchronized with upstream: library,
networking, lyrics, TV and interface work is deferred to a second phase ("Prompt 2") and listed below with its
dependency. No upstream commit was merged; nothing here records upstream ancestry.

## Pinned references

| What | Value |
| --- | --- |
| QuantumMPV base of this review | `master` at `5468d751` (2026-12-03), version 2.0.0 |
| Last shared commit | `a83c3493` (2026-08-21), upstream tag `v2.2.2` |
| Upstream `v3.0.2` | `f6c14077` (2026-10-25) |
| Upstream `v3.1.1` | `501f1099` (2026-11-23) |
| Upstream `v3.2.0` (stable baseline) | `5866ca52` (2026-11-28) |
| Upstream `master` evaluated | `3b97256f` (2026-12-04), 32 commits after `v3.2.0` |
| Upstream `master` read for later changes | `6b4a01f4` (2026-12-04), 10 commits after the pin, marked "post-pin" |
| Native backend | [mpvlibAndroid `v1.1.8.9`](https://github.com/Riteshp2001/mpvlibAndroid/releases/tag/v1.1.8.9), used by `v3.2.0` and by `6b4a01f4` |

Upstream tags are source references only. QuantumMPV keeps its own version, application id, signing, updater
and release channels.

## Status words

| Status | Meaning |
| --- | --- |
| Already implemented | QuantumMPV had it, from an earlier port or its own work. |
| Imported | Taken in this pull request with upstream's logic. |
| Adapted | Taken in this pull request, changed to fit QuantumMPV. The row says how. |
| Intentionally different | QuantumMPV keeps its own behaviour, usually because upstream removed or replaced a feature QuantumMPV keeps. The row says why. |
| Rejected | Not wanted, with the technical reason. |
| Deferred to Prompt 2 | Library, networking, feature or interface work for the second phase. The row names the dependency. |

## How the two trees were compared

A plain merge or diff is useless here: upstream code lives in `app.gyrolet.mpvrx` and QuantumMPV's in
`com.quantummpv.app`, so every Kotlin file differs by path. `tools/upstream_sync_compare.py` maps upstream paths
and package names onto QuantumMPV's and sorts every file by what happened to it since the shared commit:

```sh
git clone https://github.com/Riteshp2001/mpvRx /tmp/mpvRx
python3 tools/upstream_sync_compare.py /tmp/mpvRx v3.2.0
python3 tools/upstream_sync_compare.py /tmp/mpvRx v3.2.0 --list upstream-changed-only
```

Result for `v3.2.0` against `5468d751` (Kotlin sources under `app/src/main/java`):

| What happened since `a83c3493` | Kotlin files | Meaning for a sync |
| --- | --- | --- |
| Changed in both | 282 | Hand port only. Includes `PlayerViewModel` (7,239 lines here, 9,151 upstream), `PlayerActivity`, `PlaybackSession` (2,029 against 3,972) and `MediaPlaybackService`. |
| Added in both, differently | 134 | Features both sides built or QuantumMPV ported and then changed. |
| Only upstream changed it | 81 | Candidates for a direct import, but most call code from the two rows above. |
| New upstream, absent here | 274 | Upstream-only features (floating lyrics, TV controls, frame capture, DLNA, ...). |
| New here, absent upstream | 90 | QuantumMPV-only work (Media3 session layer, glass renderer, intent sanitizer, auto crop, ...). |
| Deleted upstream, still here | 25 | Mostly features upstream removed and QuantumMPV keeps. |
| Identical | 49 | |

Because the file view says nothing about behaviour, every one of the 358 commits after `v3.0.2` was then
classified: the 240 that touch `ui/player` and every playback-relevant one outside it (preferences, mpv options,
native pins, manifest, HDR assets) were read as diffs against QuantumMPV's code; the rest were judged from the
files they touch and a search of QuantumMPV, and say so. The result, one row per commit, is
[UPSTREAM_SYNC_INVENTORY_COMMITS.md](UPSTREAM_SYNC_INVENTORY_COMMITS.md). No file was overwritten with its
upstream version and no conflict side was taken wholesale.

## Native playback backend: Imported

| Item | Before | Now |
| --- | --- | --- |
| Standard, no-Vulkan | mpvlib 1.0.10 (mpv 0.41-dev, FFmpeg n9.0) | mpvlib 1.1.8.9 (mpv 0.42.0, FFmpeg n9.1) |
| FongMi | mpvlib-fongmi 1.0.9 | mpvlib-fongmi 1.1.8.9 (FongMi mpv 0.42.0-dev `g78fcc8320`, FongMi FFmpeg `1a6411b`) |

Files: `native-artifacts.json`, `native-artifacts.properties`, `app/src/main/assets/native-build-metadata.properties`,
`tools/verify_native_artifacts.py`, `tools/test_native_artifacts.py`. Verification, the changed package check and
the behaviour that changes with the native side are in [NATIVE_ARTIFACT_AUDIT.md](../NATIVE_ARTIFACT_AUDIT.md),
section "mpvlib 1.1.8.9".

- No JNI binding in the app had to change: the standard and no-Vulkan Java API only gained members. FongMi-only
  calls (`attachOsdSurface`, `detachOsdSurface`, `replaceSurface`) are looked up by reflection behind
  `BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS` / `MPV_SUPPORTS_DOLBY_VISION_DIRECT`.
- Motion interpolation, Vulkan frame import, Profile 7 handling, MediaCodec direct output and in-place Surface
  replacement are all FongMi-only and gated by those flags. The options they set exist only in the FongMi
  library (`vo=mediacodec_embed` exists in all three, but direct output needs FongMi's subtitle overlay).
- Build variants, ABI splits, signing and version codes are untouched. mpvlib 1.1.9 (needed by upstream's
  post-pin FongMi PCM visualizer, `f0f823d5`) is not pinned.

## Playback features

Upstream hashes in the second column. "This PR" is a commit on branch `reason/quantummpv-mpvrx-v3-2-0-ee9f84f5`
after `2b12e866`; "Earlier" is one of the branch's first nine commits. Nothing was played on hardware; the last
section lists what a device must confirm.

### Engine, lifecycle and performance

| Feature | Upstream | Status | What QuantumMPV does now |
| --- | --- | --- | --- |
| Thermal headroom interpretation | `4b30db33` | Adapted (Earlier) | `PowerManager.getThermalHeadroom` reports the envelope in use (1.0 is severe throttling); it was read as margin left. Converted, with `NaN` and rate-limit handling and ambient bands at 0.05/0.15/0.30. `ThermalMonitor.kt`, `ThermalMonitorTest`. |
| Audio at the start of a file | `96be9000` | Adapted (Earlier) | A load stays paused inside mpv until `PLAYBACK_RESTART`, unmutes, then starts; 1.5 s failsafe; also on the saved-position path. `PlaybackStartGate.kt`, `PlaybackStartGateTest`. |
| Non-blocking seeking and scrubbing | `00ef73c7`, `9506a5ff`, `741f09bb`, `6cf3a2d7`, `1fccb345` | Adapted (This PR) | Drag previews, release seeks and coalesced double-tap seeks leave through one serialized worker; pending double-tap offsets sit behind one lock with a ticket, so an older worker cannot take or clear newer taps; a preview is dropped once the release cancelled it (checked under the native lock) and every seek carries its file's generation. A seekbar or swipe release at the end seeks to 100% exactly; other seeks keep their mode. Swipe seeking needs a duration. Kept: QuantumMPV's opt-in precise seeking and its seek audio guard. `PlayerViewModel.seekDispatcher`, `PlaybackSession.commandForGenerationIf`. |
| Safe playback property caching | `a63ed8da`, `24ff86b5` | Adapted (This PR) | Main-thread reads of an observed property return mpv's last report instead of waiting on the native lock; for 500 ms after the app writes a property, reads go to mpv (mpv reports only changed values), so read-modify-write callers see their own write. Other threads read mpv. Seeding reads mpv, so no value outlives its core. The pause start hold answers without the lock. `hasNext`/`hasPrevious` read the immutable queue. The lock stays fair (upstream made it unfair). |
| Observers off the native lock | none (review of `2b12e866`) | Fixed (This PR) | On FongMi, events are processed on a worker under the lock; observer callbacks (audio focus binder calls, UI) now run right after it is released, in order, and are dropped if the core was destroyed in between. |
| Lightweight background video decoding | `0571a576`, `69dd8b7b` | Adapted (This PR) | QuantumMPV never deselected `vid` on Surface loss, so the cache always survived. Now, after 1.5 s without a Surface, the kept track decodes keyframes in software (`hwdec=no`, `vd-lavc-skipframe=nonkey`); the previous values return before `vo` when a Surface comes back, and a decoder choice made meanwhile applies then. An option mpv.conf owns (decoder group, which includes `vd-lavc-skipframe`) is never touched, and each option is switched and restored on its own, so one failed write cannot leave the other changed. The delay keeps mini player, PiP and rotation hand-offs from switching decoders twice; upstream switches at once because it has no video mini player. |
| Paused frame after a resize | `69dd8b7b` | Adapted (This PR) | A paused player redraws once 150 ms after a Surface resize (`osd-overlay` with no content), off the main thread and only for the same Surface. |
| Detached playback when the service is destroyed | `c4caa905` | Adapted (This PR) | `onDestroy` released mpv access first, which made its final stop a no-op, so audio could keep playing with no service and no notification. The detached generation is captured first and stopped only if it is still current and no Surface took it back, atomically (`PlaybackSession.stopIfDetached`). Mini player, PiP and hand-back to the player are excluded by the existing flags. |
| Stale-file events | `c4caa905` | Intentionally different | QuantumMPV filters queued FongMi events by core epoch (`PlaybackEventQueue`) and every media command by load generation; Surfaces bind synchronously, so upstream's 5 s Surface wait does not apply. |
| Startup script cache | `a8675ce4` | Intentionally different | QuantumMPV never blocks start on `runBlocking`; user scripts are keyed by `activeUserScriptsKey`. |
| PiP action receiver | `ff5bcfc7`, `1407597a` | Adapted (This PR) / Already implemented | `onStop` removed the PiP button receiver and `onStart` never restored it; now restored and idempotent. The source-rect hint is already skipped inside PiP. |
| Shuffle from media controllers | `0fd6535a` | Adapted (This PR) | A shuffle change from the notification, Bluetooth or Android Auto updates the player's state. Notification actions stay in QuantumMPV's Media3 session layer. |
| Resume hold for never-played videos | `dd817561` | Intentionally different | QuantumMPV's resume hold also adds launch subtitles and applies preferred-language tracks before audio starts; skipping it would switch audio tracks audibly. |
| Manual rotation kept for the session | `b56459f9` | Intentionally different | QuantumMPV's rotation button is temporary for the current video; the orientation preference applies again on the next one, as documented in `cycleScreenRotations`. |
| Album art is not video geometry | `a17e3a3c` | Already implemented | Audio uses the audio orientation before the video preference (`PlayerActivity.setOrientation`). |
| Paused position poll in the background | `1ab3ef3d` | Rejected (part) | The visualizer and capture already stop off screen (Earlier). QuantumMPV has no app-foreground signal, the poll is 1 Hz when paused, and the mini player reads the position. |
| Cache preservation across Surface loss | `0571a576`, `b9edf984` | Already implemented | No `vid` change on Surface hand-off; READY does not wait for `current-vo`. |
| Aspect preset resets zoom, exact seeks, `#` in file names | `b27989cb`, `66d1a4d6`, `18470efc` | Already implemented | Earlier ports. Forcing exact seeks for short clips and A-B loops stays opt-in (Intentionally different). |

### Video and HDR

| Feature | Upstream | Status | What QuantumMPV does now |
| --- | --- | --- | --- |
| Dolby Vision decoder gate | `39472fff`, `9ff79362` | Adapted (Earlier) | Direct output only with a Dolby Vision MediaCodec decoder. `DolbyVisionDirect.kt`. |
| Dolby Vision Profile 7 | `a064c699` | Adapted (Earlier) | FongMi only; Automatic keeps QuantumMPV's existing P7-to-8.1 conversion for direct output. |
| Vulkan frame import | `a064c699` | Adapted (Earlier) | FongMi-only Auto/Direct/Compute/Fragment; Auto stays default. |
| GPU motion interpolation | `76fe0bce`, `1da59efd` | Adapted (Earlier) | FongMi only, off by default, paused by the thermal monitor. `MotionInterpolation.kt`. Upstream's `eb50303b` switches HDR output on when motion is enabled: Intentionally different, a setting is never changed behind the user's back. |
| MediaCodec embedding, direct output | `8c388a23`, `0bdd6f33` | Adapted (Earlier) + This PR | Experimental, off by default, FongMi only. This PR: auto crop reports unsupported under direct output, horizontal/vertical flip explain why they cannot apply, screenshots fail cleanly when the frame does not fit in memory. |
| In-place Surface switching | `5b1a87cf` | Adapted (Earlier) | FongMi `replaceSurface` only on an unchanged output; otherwise detach/attach. |
| MediaCodec screenshots and teardown | `823afc1d`, `0bf19eb8` | Adapted (Earlier) | PixelCopy capture; terminal exit retires the swapchain on an IO worker. |
| Linear HDR passthrough | `d9bbe4fe`, `ad0c1563` | Adapted (Earlier) + This PR | `LINEAR_PASSTHROUGH` appended to `HdrScreenMode` (no stored value changes). This PR: when mpv.conf sets `vo` or `gpu-api`, the mode that renderer can run is applied once mpv.conf is read. The player uses the same renderer to judge modes afterwards, so a saved PQ/HLG mode survives an mpv.conf `vo=gpu-next`. HDR output on by default: Rejected (upstream reverted it in `65b004bb`). Forcing inverse tone mapping and clip for Linear (`eb50303b`): Intentionally different, QuantumMPV keeps its SDR-boost switch. |
| HLS quality selection | `19851bc3` | Adapted (Earlier) | Editions for HLS variants and MPEG-TS programs; `hls-bitrate=no` stays the default. |
| HW+ limits | `a748a5c7` | Adapted (This PR) | Flip filters explain that HW+ (`mediacodec`, no copy) cannot apply them. Upstream's "switch to HW" toast action needs the Prompt 2 toast component. |
| Custom video filter presets | `85c5dba5` | Adapted (This PR) | Save, apply, rename and delete named presets next to the built-ins; JSON under `filter_custom_presets`, malformed entries skipped, values clamped, 24-character unique names, at most 50. Built-ins unchanged. `CustomFilterPreset.kt`, `CustomFilterPresetTest`. |
| Automatic black-bar cropping | `247dec5f`; removed upstream in `6cabae8b` | Intentionally different (kept) + Adapted retry | QuantumMPV keeps auto crop. A failed analysis retries once after 10 s per file; upstream retries every 10 s, but a probe can switch the decoder. |
| Pinch-zoom aspect caching | `bedd156f`, `e92e9780` | Intentionally different | QuantumMPV transforms the Android view and glass and never reads the aspect per zoom frame. |
| gpu-next by default | `50ec85c8` (post-pin) | Intentionally different | Would change HDR, motion and Anime4K availability on every install and on low-end GLES devices; `gpu_next` stays false. |

### Audio

| Feature | Upstream | Status | What QuantumMPV does now |
| --- | --- | --- | --- |
| Audio output and surround passthrough | `7711a516`, `39472fff` | Adapted (Earlier) | Auto/AudioTrack/AAudio/OpenSL ES and off/AC3/E-AC3/DTS/HD; defaults Auto/off. The system media-output device sheet (`c58c6dfa`) is Prompt 2 UI. |
| Stereo widening | `883f2acc` | Adapted (Earlier) | Off by default, stereo sources only, rides on the session's `af` writes. |
| SOFA/HRTF spatial audio | `a45ed217`, `9def3430` | Rejected upstream | Upstream deleted its HRTF filter, SOFA asset and settings in `9def3430`; nothing remains to port. QuantumMPV's spatial audio is the stereo widening above. |
| Audio focus and background | `56a7deff`, `ef3f8f9e` | Adapted (Earlier) | Focus on every start; the background queue keeps its own file's state. |
| External audio discovery | `45832909` | Adapted (Earlier) | `Movie.mka` beside `Movie.mkv` added unselected. Not setting `cover-art-auto=no` is Intentionally different: QuantumMPV relies on mpv's cover-art discovery for audio files. |
| Manual audio-track memory | `1ec7b08b`, `38263c7a`, `134b8e4d` | Adapted (Earlier) | Room 26→27 adds `aidManual` and `externalAudio`; rows holding an audio track are marked manual. Rows saved with audio off (`aid <= 0`) are not, so such a file opens with the preferred language once. External audio restore, user adds and the saved list all use the load generation they were made for; a content-URI track is keyed by its URI, not its one-shot `fd://`, and a keyless pick never lands on an external track; a screen that reattaches saves for the loaded file only; the in-memory pick marks keep the 64 most recently used. `MpvRxDatabaseMigrationTest`, `ManualAudioSelectionTest`. |
| Matroska audio metadata | `64e2333f`, `956fffd6` | Adapted (Earlier) + This PR | `.mka` tags and embedded cover. This PR bounds the parser for untrusted files (65,536 element headers, 512 tags, 64 seek targets). |
| Ignore audio focus, equalizer, AutoEq | `fd7e000f`, `a45ed217`, `ea449b49` | Already implemented | Earlier ports. |

### Subtitles

| Feature | Upstream | Status | What QuantumMPV does now |
| --- | --- | --- | --- |
| Nested subtitle discovery | `4937ad50` | Adapted (This PR) | Up to two folder levels below the video with upstream's bounds; episode/season filtering, language-only names, no duplicates. Different: links are never followed, the secure folder is never entered from a parent, numbered tracks (`Movie.1.srt`) still load unless that name is a video in the folder, and network autoload keeps working when mpv.conf owns `sub-auto` (mpv only sees a proxy URL). |
| Window scaling and margins | `d4c4edee` | Adapted (This PR) | An mpv.conf `sub-use-margins` no longer locks the window-scaling switch. Upstream later removed window scaling (`a4707b78`): Intentionally different, QuantumMPV keeps it. |
| Rounded background boxes | `ca5937fa` | Adapted (This PR) | 0-40 radius slider for the background-box style, `sub_back_radius` default 0 (square, as before), in the mpv.conf override list. |
| Seeking beside subtitle panels | `0a53cf61` | Adapted (This PR) | Swipe seeking works beside the subtitle delay and settings panels and follows "allow gestures in panels"; a tap still closes the panel. |
| Secondary subtitle delay | `85c5dba5` | Adapted (This PR) | A saved per-file delay and a hash-matched download's zero delay also reach the secondary track. |
| yt-dlp subtitle languages | `9def3430` | Adapted (This PR) | Regional variants (`en-US`, `en-orig`) through yt-dlp's regex syntax; explicit (no-)write-auto-subs. The live reload on setting change is not ported. |
| Hold and pinch to resize a subtitle | `762257f3` | Intentionally different | QuantumMPV already resizes subtitles by pinching over them; a second recognizer inside the hold would compete with it and the two-finger speed swipe. |
| Subtitle track matching order | `a93802da` | Intentionally different | QuantumMPV keeps its own TrackSelector and progressive-narrowing title matcher. |
| Font downloader for undrawable scripts | `d02073b4` | Rejected | Upstream removed it again (`2ab65372`). QuantumMPV keeps its bundled, checksum-verified fallback font. |
| Hangul composition, fontconfig fallback | native 1.1.8.x | Imported | With mpvlib 1.1.8.9. |

### Statistics, OSD, skip markers, screenshots

| Feature | Upstream | Status | What QuantumMPV does now |
| --- | --- | --- | --- |
| Statistics page persistence and app overlay | `37b87218`, `881aef15`, `de07fc46` | Adapted (Earlier) | `StatisticsPages.kt`; the saved page comes back on a new core. |
| Bundled and localized stats.lua, app diagnostics page | `881aef15`, `770bea79`, `74224350`, `1f23fe03` | Rejected in Phase 2 | Upstream ships a 3,652-line fork of stats.lua with translations inside it (770bea79). QuantumMPV keeps mpv's built-in stats script and its own statistics pages; Phase 2 added the battery charge drawn since the power page opened (ff76156a, reduced) and fixed the cache line, which read sub-paths mpv does not resolve and always showed 0 B (f6abebcc). |
| OSD above Ambient | `a0d9b2fc` | Intentionally different | QuantumMPV draws the OSD on its own `OsdOverlayHost` Surface. |
| Multilingual skip markers | `edaa07c7`, `c63d9cac` | Adapted (This PR) | NFKD/diacritics/CamelCase/NFKC normalization, whole words, post-credits excluded, intro+credits counts as intro. `SkipMarkerResolverTest`. |
| Stream screenshot names | `a9125b49` | Adapted (This PR) | Named after the title, not `videoplayback?...` or `master.m3u8`. `ScreenshotTemplateTest`. |

### Live streams, radio, Cast

| Feature | Upstream | Status | What QuantumMPV does now |
| --- | --- | --- | --- |
| SHOUTcast and ICY radio | `89bc3c59`, `1885ea53`, `29a078f0` | Adapted (This PR) | FFmpeg 9.1 rejects `ICY 200 OK`, so these stations had stopped playing. `IcyCompatibilityProxy` relays a registered plain-http mount on 127.0.0.1: 192-bit token per stream, origin fixed at registration, credential-free http only, 16 KiB heads with deadlines, 16 connections, no redirects followed, no URLs or tokens logged, sockets closed on release. Radio mounts bypass yt-dlp, count as audio, are not offered as downloads, and use the `libmpv` user agent when the default is browser-like (an mpv.conf user agent is kept). |
| Live HLS picker | `19851bc3` | Adapted (Earlier) | Through the edition quality sheet. |
| DLNA live streams | `24459317` | Deferred to Prompt 2 | Needs the DLNA client and discovery. |
| Cast session reliability | `053333f4` | Adapted (This PR) | Process-wide `CastRemote`: the remote survives the player closing and process recreation, the local file server stops whenever the session ends, receiver callbacks are registered once per client and stale sessions ignored, failed starts reset the state, a connecting state, polling only while observed, and a notification forwarder (`CastNotificationActivity`) so a tap no longer clears the player's task. `CastMediaServer`'s LAN-only binding and token are unchanged. |
| Cast on another subnet | `4c4216c8` | Already implemented | |

### Music/video layout switching foundations

| Item | Upstream | Status | Notes |
| --- | --- | --- | --- |
| Player presentation switch (audio in video layout and back) | `38333856`, `774b9eb7`, `d875d695` | Deferred to Prompt 2 | Depends on upstream's in-app music player (`InAppMusicPlayer.kt`) and its layout, which QuantumMPV does not have. Engine foundations it needs are already here: `vid` kept across Surface hand-offs and the audio orientation applied to album art. When porting, keep the video Surface visible in the audio-in-video layout because mpv draws the OSD on it. |

## Where upstream removed something QuantumMPV keeps

Intentionally different. Nothing below was removed, and no existing preference key or default changed in this
pull request. New settings default to the old behaviour.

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
| Media3 session layer for notifications and controllers | Notification rewrites `19be6845`, `641a2f2d`, `0fd6535a` |
| Thumbnail core and size limits | "Always every core, no size limit" `61b6045b` (Rejected: battery and heat) |
| No third-party telemetry | Measure SDK `5a4d3a21`, `549a6eea` (Rejected; upstream removed it in `8cca98f9`) |
| Dependabot | Removed in `5324f9c4` (Rejected) |
| HDR screen output off by default | On by default in `d9bbe4fe`, off again in `65b004bb` |
| `gpu_next` off by default | On by default in `50ec85c8` (post-pin) |

## Phase 2 (pull request #257)

Upstream pinned at `origin/master` `12363acd` (2026-12-05), tag v3.3.0 `a877dd40`. Per-commit status is in
[UPSTREAM_SYNC_INVENTORY_COMMITS.md](UPSTREAM_SYNC_INVENTORY_COMMITS.md).

| Area | Done in Phase 2 |
| --- | --- |
| Player interface | Player settings panel hosting QuantumMPV's settings pages over the playing video, with search limited to those pages and pinned Favorites (26df448a); animated glass toast inside the player, tap or swipe to dismiss, Android's toast when the player is hidden or in PiP (87243a5b, without Sonner); opt-in text format badges below the title (34e4029d); audio output sheet with Android's output picker and media volume (c58c6dfa); zoom sheet readout and a single Pan & Zoom switch target (979187fb); a tap clears volume/brightness feedback and turned-off feedback no longer hides the controls (75f85d71); the audio button is highlighted while an audio filter runs (366f17cf partly); wider sheets on tablets and landscape sheets that keep part of the picture in view (4528aadf, 4e64b677 partly); the seekbar lands on seeks and restores instead of springing (59b71cf5 partly); music/video layout switching for the current file, with the system bars and video surface following the layout (38333856, 774b9eb7, f66e6a43 partly); controls stay hidden after closing a sheet or panel on touch devices (4a71b84e); mpv.conf `title=` in the title bar (3f6397ee); title marquee, which honours the player's "Reduce player animation" (on by default, so it scrolls only once that is turned off) (90e855dd); numeric fields with locale input and validation (6e400969); queue rows keep their identity through reordering (1f40eb7c); portrait play/pause above the seekbar (f28627bf); "Swipe between pages" switch (b72bdd6f); lyrics and mini visualizer drawn without per-frame recomposition (a483ba92, 5a4780cd partly); SDR colours in direct-output screenshots (306471d8, fe518cff); the chapters sheet keeps its scroll (4f825937); bottom controls keep their place while the navigation bar auto-hides (a1a9bd46). A picker or other result launch with no handling app shows a toast instead of crashing (da921f75 partly); opt-in Confirm before leaving playback, also leaving the app on TV (599ee8e5). A home-screen playback widget (cover art as a 192 px copy made once per cover, title, artist, previous / play-pause / next dimmed at the queue ends, a favourite heart, and from Android 12 a shuffle toggle once the widget is resized to 360 dp or wider; a tap opens the player) pushed by the playback service without polling; one copy confirmation instead of two on Android 13+ (f090f932 partly). A closing player sheet hands the player back once off screen, and its scrim takes taps exactly while the sheet is on screen (9a7591a1); every dropdown uses one 20 dp, height-capped app menu panel, and every menu row, exposed pickers included, is a connected row on the 20 dp panel (1d9053bc, 6995626c partly); opt-in landscape playback buttons in the button row above the seekbar (59b71cf5 partly). An option set in mpv.conf also owns its mpv alias, so the app never overrides it under the other name (b6e86ea5 partly); the controls drawer uses the plain panel style (38cb5711); a switch setting row is one accessible toggle (7bbd9bfd partly); the predictive back preview runs only when Back leaves the player and no longer reveals hidden controls (ac54d0e8 partly). |
| Gestures | Optional single-tap actions for the left and right sides (f1896790); the center single-tap action is limited to the middle 30% height (cbaae405); the playlist swipe-up also starts on the controls in the lower middle third and no longer needs another vertical gesture turned on (1a590cfd). |
| Music | Optional dual-pane tablet layout (5f9584b6); lyrics translation in a player sheet (e7f90092); opt-in More lyrics sources, LRC.red and Better Lyrics (883f2acc follow-up); opt-in floating lyrics over other apps, hidden while any QuantumMPV window is visible, split screen, freeform and PiP included (888486a3, reduced); the lyric editor applies the player's sync correction to every timed line (ad3d9bb0 follow-up); opt-in Online cover art from iTunes Search (b0f93b1c, stills only); particle visualizer follows touch or hover (51a0df5a); particle visualizer trails independent of refresh rate, bloom refreshed every frame, and no GL texture deletes across contexts (51a0df5a partly); previous/next disabled at the queue ends (92d004d9); sleep timer in the music queue (7770c641); a video switched to the music player plays in the background like music (d875d695); embedded lyric vocalist labels removed (7a08b571, partly); lighter music sorting and volume sync (3c54fb11, partly); Matroska artwork decodes in full colour on first display (f75d2653, partly); the music layout keeps its insets when the system bars return (4f0b913a partly); thumbnail, remote image and album art caches give memory back when Android asks (ec569a6c, memory part). |
| Library | Free-space check before copy/move (039aaa46); no crash opening a deleted video, and the library refreshes (81f2ba6f); 32-bit metadata probe without libmediainfo (9c9c089f); MediaStore thumbnail batches serialized (f812d1c2); MediaStore resolution in the chip (047b18ee); opt-in grey watched thumbnails (65e1a019, ee6fc142); eye-off badge on hidden folders (de935cf7); grey watched items on the profile shelf (d909e459); opt-in Recently added profile shelf that reads only the newest index entries (037fc1ab); copy progress published at most every 50 ms (5a4780cd); the last-played marker appears once a folder loads (49b7cb50 partly); Profile sections to reorder and hide shelves (b556889c) and an opt-in Continue watching shelf (e8b3d579); opt-in ZIP archives in the file browser, played in place through mpv's archive:// with nothing extracted, with thumbnails for entries stored uncompressed, decoded in place (16780b31); opt-in Images in the file browser with a pinch-zoom viewer; external SRT/WebVTT subtitles burnt into clips, document-picked ones included, decoded by BOM, UTF-8 or windows-1252; an unreadable or oversize one fails the export with its own message and one without cues in the clip exports without burn-in (01f2c499); a metadata probe no longer blanks known frame rate, codec or subtitle values (a675cf17 partly); one library scan at a time; media-only folder delete is recursive and neither delete mode follows symbolic links (ea95208b). ZIPs declaring over 100,000 entries or a 16 MB central directory, and truncated ones, are refused before opening, duplicate names are listed once, and a ZIP is copied, moved, deleted and renamed as one file; unreadable pictures show a message. Pictures and ZIPs keep their folders in the file browser tree at any depth, read from MediaStore (no extra storage walk), with the persisted scan index key unchanged and rows from older key formats pruned; a late secure-folder unlock never replaces another screen (ea893f8b), and the screen-lock option is offered only on Android 11+, where a key-bound prompt can use it (8cca98f9 partly). Folder copy and move keep pictures, ZIPs (as files) and nested folders whatever the browser shows; playback still receives only playable media. They follow no symbolic link, carry nothing from outside the selected folder, refuse a destination inside it, and a folder picked with the system picker gets the same structure (ea95208b rule). On Android 10 and older a screen-lock-only device unlocks and recovers the secure folder through Keyguard, proven by a 15 s keystore key (8cca98f9). ZIP entries stay in Recently played and Continue watching while their ZIP exists; a video saved without a known length is not counted as watched. A Cancel between folder-transfer batches shows as cancelled, a folder level with nothing left to transfer is skipped, and Done appears only after the last batch. |
| Privacy | No automatic notification or microphone prompts (18334573). |
| Networking | FTP listing without globbing (2722632b, 6b4a01f4 partly); SFTP channel cap, cancellation-safe opens, per-session slots (c3708c23); SMB shared opens; DLNA/UPnP browsing and playback with same-host-only redirects, host-pinned URLs and bounded XML (be027ffb, 24459317), including live streams of unknown length through the proxy; opt-in, bounded SSDP scan pinned to the answering device, hostname LOCATIONs verified by resolution (e92e9780), which declares the normal permission ACCESS_NETWORK_STATE; a DLNA server on a LAN that is not the default network is reached through that LAN. SMB streams no longer query the server on every available() and close handles without waiting; an unregistered proxy stream cannot reconnect (f42c35cb partly); a discovered DLNA description keeps its query; a busy DLNA server is not latched as a failed size probe; opt-in YouTube cookie import that keeps only youtube.com cookies in no-backup storage (0258efb7 partly). WebDAV ISO seeks need real byte ranges (24ff86b5 partly). Jellyfin home Studios row, opening a studio across libraries, and a genre spotlight row (c2f14860 partly); cast and crew on a title's details open the person's biography and their movies and series on the server (mpvRx 25706b6d, pre-pin). Removing imported YouTube cookies tries every file and says when one could not be deleted. A YouTube load that yt-dlp refuses for sign-in shows an error card that imports cookies.txt and retries (0258efb7). A .torrent's verified metadata is kept (64 files, 32 MB, app cache) so its magnet reopens from history without a metadata exchange, and a torrent file can be downloaded from the picker through the download service with an engine of its own, into `Torrents/<title> [<hash8>]/` with its path inside the torrent and a numbered name when taken; Cancel also stops the copy-out, a failed download leaves no partial file, and finishing any download never replaces a file (the name is reserved with an exclusive create); a Cancel racing the worker on a queued row is never lost (ef78e6a5). An opt-in custom OpenAI-compatible AI provider: HTTPS anywhere, plain HTTP only to this device or a private LAN address literal, no redirects, the optional key stored encrypted (ea74d898). A Jellyfin search inside a studio is scoped to that studio. Videos inside a ZIP show progress and watched state (3912b3a5 partly). A folder copy or move stops at the first failed or cancelled batch. |

Not done in Phase 2. Six commits stay "Deferred (not ported in Phase 2)" in the commit list: the TV storage picker and its search (7d32137b, 1e005aa0: an exported documents provider is a new IPC surface that needs a security review and a TV), the LAN subnet sweep (589ad5d3: a port scan needs an opt-in, rate-limited design), the visualizer shader and vocal tracking retune (3d819864, 2bb53b9d: only a device's GPU shows its look and cost) and the FongMi PCM feed (f0f823d5: the 1.1.9 FongMi AAR is verified API-compatible, but re-pinning all three AARs, with 1.1.10 now out, and the real-time PCM reader need device testing). Parts of adapted commits also not done: per-option startup gating in the settings panel, app-wide typed toast stacks, the custom theme editor redesign and upstream's expressive fields, the music player's expressive controls, queue artwork swipes and audio properties sheet (ad3d9bb0, e17c41b2), the other lyrics providers (they need scraped pages, session tokens or URLs named by the response), floating lyrics' drag and transport controls (the gap between songs is bridged, 5aec120d partly), Android TV pairing
(needs an authenticated local listener) and TV controls, resuming failed torrent downloads, the portrait subtitle windowing of 59b71cf5, the rest of the Jellyfin home redesign (c2f14860; the Studios row and cast and crew are done), thumbnails for compressed ZIP entries (they would need inflating), embedded or bitmap subtitles in clips, upstream's indexer rework (5417e4df, 9af6a129), and follow-ups to upstream features QuantumMPV does not have (toast stacks, SVG format logos, motion artwork); upstream's responsive sheet revamp (0fcf938f, c6c3ce64) is recorded as intentionally different. The 49 commits classified as intentionally different in the previous round were read again for functional fixes; the predictive back fix (ac54d0e8) was taken, and the rest restyle or restructure screens QuantumMPV draws itself, or fix code QuantumMPV does not have (each row says which). Each remaining item needs its own design pass against Quiet
Geometry and Liquid Glass, and most need a device to verify. The scraped-token lyrics and motion-artwork providers were judged unsafe to ship and are not planned; the listener and cookie items must be built opt-in with the limits named in the Phase 2 brief. The overlay, extra lyrics sources and cover art that were built are opt-in and off by default.

Checked on this branch: standard, FongMi and noVulkan compile, the full standard unit suite, ktlint, detekt and the repo checks. Not exercised on a device: DLNA
against a real server, the SSDP scan, FTP/SFTP/SMB servers, the deleted-file launch, the marquee, layout switching,
single-tap gestures, the center tap band, queue reordering, the above-seekbar layout, the Recently added shelf, the player settings panel and its Favorites, the sheet sizes, the new badges, the in-player toast, the audio output sheet, the lyrics translate sheet and the visualizer trail timing.

## Deferred to Prompt 2

Not playback-engine work. Each needs the named dependency first.

| Area | Upstream work | Dependency |
| --- | --- | --- |
| Library, thumbnails, MediaStore | Metadata versioning, watched threshold UI | The library/indexer port; QuantumMPV keeps its own indexer (5417e4df, 9af6a129 are recorded as intentionally different). |
| Lyrics and artwork | Other lyrics providers; the music player's expressive controls and audio properties sheet (ad3d9bb0, e17c41b2) | Providers that need scraped pages or session tokens are not planned; the music player rework needs its own design pass. Motion artwork is rejected (c6899e66). The lyric editor itself is done. |
| Network | LAN subnet sweep (589ad5d3) | An opt-in, rate-limited design for the port scan. The custom AI endpoint is done (ea74d898). |
| Android TV and remote | TV pickers (exported documents provider, 7d32137b, 1e005aa0), pairing server and phone remote | Evaluated in Phase 2: upstream's pairing (ECDH P-256 per connection, a committed-nonce six-digit code the TV user compares, HMAC proofs, HKDF keys, AES-GCM with counter nonces, 64 KB frames, 4 connections, a 20 s denial cooldown) is a sound design, but its server binds every interface (mobile data and VPN included) and needs two devices to test. To port: opt-in, bind only to the Wi-Fi or Ethernet address, stop when the TV sleeps. |
| In-app music player | Visualizer feed from mpv's decoded audio on FongMi (f0f823d5); visualizer shader retune (3d819864, 2bb53b9d) | A native update of all three AARs and a device. |
| Player controls and sheets | Seek waves, the "switch to HW" toast action, per-option startup gating in the player settings panel | The interface port, reviewed against Quiet Geometry and Liquid Glass; startup gating needs each setting checked on a device. |
| Snapshots; thumbnails for compressed ZIP entries; embedded-subtitle clip burn-in | New features or follow-ups (Phase 2 added opt-in ZIP folders with stored-entry thumbnails, an image viewer, text-subtitle burn-in and a playback widget with shuffle; upstream's widget at the pin has no seek bar either) | Their own ports; snapshots need a Room migration, compressed thumbnails would need inflating. |
| Resumable torrent downloads | Follow-up | Torrent downloads restart after a failure. Cookie import, the YouTube sign-in recovery, torrent metadata retention and torrent downloads are done (0258efb7, ef78e6a5). |

## What was checked for this pull request

Run locally on a Linux machine with JDK 17, Android SDK platform 37.2, build-tools 37.0.0, NDK 27.3.13750724 and
the three pinned AARs (downloaded and verified by `tools/verify_native_artifacts.py --download`):

- Kotlin compilation of the standard, noVulkan and FongMi debug variants.
- `:app:testStandardDebugUnitTest`: 688 tests, 0 failures.
- `:app:ktlintCheck` and `ktlintKotlinScriptCheck`: clean. detekt 1.23.8 (CI's pinned jar): 0 findings.
- `tools/validate_quantummpv_identity.py`, `test_quantummpv_custom_features.py`, `test_upstream_release_ports.py`,
  `validate_p0_files.py`, `check_android_security.py`, `test_native_artifacts.py`: all pass.

Android lint, the debug APK build, native APK contents and the Room migration instrumentation tests (API 30 and
34 emulators) run in CI; the pull request records the result for its head commit. The API 30 failure at
`2b12e866` was Maven Central answering HTTP 429 during dependency resolution, not a test; the re-run passed.

## Physical-device verification still required

Nothing was played on hardware. These need a device (FongMi where noted) before release:

1. Seeking feel: drag previews, release at the end, double-tap bursts near a file change, network streams.
2. Background: leave the player with video playing, wait more than 1.5 s, return; check no visible stutter on
   return, lower battery use in the background, and the decoder choice (HW, HW+, direct output) restored.
3. Service teardown: background playback, then disabling notifications or background playback; audio must stop
   with the service. Mini player and PiP must keep playing.
4. Paused mini player, rotation and PiP: the paused frame redraws at the new size.
5. SHOUTcast `/;` mounts and fastcast4u relays over plain http; https stations play directly.
6. Cast: start, close the player mid-cast, control from the notification and the remote, end on the TV; the
   local file server must stop.
7. FongMi: MediaCodec direct output, Dolby Vision Profile 7, Vulkan frame import, motion interpolation with the
   thermal monitor, in-place Surface swaps.
8. HDR display: Linear passthrough, and an mpv.conf `vo=gpu-next` with the setting on `gpu`.
9. Subtitles: rounded boxes, nested folders on SMB/WebDAV, seeking beside the subtitle panels.
10. Receiver: surround passthrough.
11. Phase 2: torrent downloads (two files with one name, Cancel during the copy-out), folder transfers cancelled
    between batches, clip export with a legacy-encoded SRT, floating lyrics over another app and hidden over every
    QuantumMPV screen, ZIP entries in Recently played, the statistics cache and battery lines, memory trim under
    pressure, and TalkBack on switch setting rows.
12. This round: a custom AI server (LM Studio or Ollama on the LAN, and an HTTPS gateway), floating lyrics in split
    screen and freeform windows, the lyric editor's Apply sync correction, the widget's shuffle on a resized widget,
    thumbnails of stored ZIP entries, the predictive back preview on Android 14+, and Cancel on a queued download.

## Suggested order for Prompt 2

1. Device pass over this pull request (the list above).
2. Player controls and sheets, ported into Quiet Geometry.
3. Networking: DLNA, FTP listing, SMB/WebDAV hardening.
4. Library and metadata, then the in-app music player and layout switching.
5. Lyrics and artwork after the privacy review; TV after the security review.
