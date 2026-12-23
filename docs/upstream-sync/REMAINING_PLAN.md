# Remaining implementation plan to mpvRx v3.4.0
Generated from `data/` by `tools/upstream_sync.py report`. Read PARITY_TRACKER.md for the per-feature view and ACCEPTANCE.md for the tests.
## Reading the numbers
- Git's merge base `a83c34932` is the right ancestor: no upstream release after `v2.2.2` is an ancestor of master, because every later sync was a selective port (docs/UPSTREAM_SYNC.md). A merge would still conflict in nearly every Kotlin file, so the tool compares final states: upstream paths and the `app.gyrolet.mpvrx` package are mapped onto `com.quantummpv.app`, then each file is 3-way merged (base = v2.2.2, ours = master, theirs = v3.4.0) with `git merge-file`.
- Release attribution comes from `git rev-list base..tag` in tag order. A commit counts once, in the first release that contains it.
- Reverted pairs (`Revert "..."`) and commits whose files no longer exist in v3.4.0 are marked obsolete and never planned. A later commit that rewrites the same lines makes the earlier commit `modified-later`; the plan then ports the final file, not the commit.
- Nothing here compiles the result. `clean-patch` means no textual conflict plus no unresolved import or `R.*` reference; the CI jobs in each acceptance section are the real gate.

## Totals
| Class | Files | Meaning |
|---|---|---|
| clean-patch | 97 | 3-way merge is clean; patch bundle available |
| clean-needs-other-group | 13 | clean merge, but imports or resources from another group |
| new-file-copy | 475 | file does not exist in QuantumMPV; package-normalized copy |
| new-file-needs-other-group | 123 | new file that depends on another group's files |
| adapt-small | 111 | conflict with at most 2 hunks and at most 60 changed lines |
| adapt-large | 191 | conflict with at most 8 hunks and at most 400 changed lines |
| architectural | 192 | unresolved symbols or a large conflict; QuantumMPV's design differs |
| binary-review | 5 | binary (native library, archive); needs provenance review |
| decision | 105 | upstream deleted it or QuantumMPV removed it; owner decides |
| done | 189 |  |
| excluded | 251 |  |
| qmpv-only | 402 |  |

## Pull request sequence
10 new PRs, in this order. Existing draft PRs stay as they are; the slots below say which of them each new PR builds on. Settings glue (`WG-09`) travels with the feature that needs it instead of getting its own PR.

### R1: WG-01, WG-17
Native pin and build. Everything else is verified against the new core, so it goes first. #265 already repins mpvlib to v1.1.9: rebase it and take 1.1.11.1 from this PR, do not repin twice.

| Group | Pending files | Lines | Clean | New | Adapt | Arch. | Existing PR overlap (files touched) |
|---|---|---|---|---|---|---|---|
| WG-01-native-mpvlib | 5 | 103 | 0 | 0 | 5 | 0 | - |
| WG-17-build-deps | 9 | 2358 | 1 | 3 | 2 | 3 | #264 (1), #265 (1), #271 (1), #272 (1), #273 (1), #274 (1), #275 (1), #276 (1) |

Features to deliver: `F340-mpvlib-1.1.11.1`.

Steps: (1) `git apply --check .sync-cache/patches/<group>.patch` for each group, then apply; (2) hand-port the `adapt-*` files listed by `python3 tools/upstream_sync.py list --group <group>`; (3) run the group's acceptance tests (R1); (4) update docs/UPSTREAM_SYNC_INVENTORY.md in the same PR.

### R2: WG-02, WG-03
Player core, seeking, crash fixes, controls. Most of 3.4.0's playback value (DV7, VP9, HDR, scrub, Anime4K, shuffle/repeat, subtitle tracking).

| Group | Pending files | Lines | Clean | New | Adapt | Arch. | Existing PR overlap (files touched) |
|---|---|---|---|---|---|---|---|
| WG-02-player-core | 116 | 62621 | 20 | 35 | 46 | 15 | #265 (3), #266 (6), #267 (2), #268 (1), #271 (4), #272 (3), #273 (3), #274 (3), #275 (3), #276 (5) |
| WG-03-player-controls-ui | 88 | 36723 | 5 | 20 | 37 | 26 | #265 (1), #266 (1), #268 (1), #271 (2) |

Features to deliver: `F340-scrub-seek`; `F340-anime4k-applied`; `F340-dv7-vp9-hdr-crashes`; `F340-subtitle-manual-tracking`; `F340-reset-speed-longpress`; `F340-shuffle-repeat-per-type`; `F340-crossfade`; `F340-skip-silence`; `F340-keep-music-after-recents`; `F300-ambient-modes`; `F300-subtitle-gestures`.

Steps: (1) `git apply --check .sync-cache/patches/<group>.patch` for each group, then apply; (2) hand-port the `adapt-*` files listed by `python3 tools/upstream_sync.py list --group <group>`; (3) run the group's acceptance tests (R2); (4) update docs/UPSTREAM_SYNC_INVENTORY.md in the same PR.

### R3: WG-05, WG-04
Music, lyrics, visualizers. Overlaps #266 (visualizers) and #270 (lyrics policies); build on them.

| Group | Pending files | Lines | Clean | New | Adapt | Arch. | Existing PR overlap (files touched) |
|---|---|---|---|---|---|---|---|
| WG-05-visualizer | 34 | 2856 | 13 | 6 | 14 | 1 | #266 (6) |
| WG-04-music-lyrics | 77 | 24615 | 3 | 49 | 12 | 13 | #270 (1) |

Features to deliver: `F340-music-volume-slider`; `F340-song-metadata-autofill` (needs decision); `F340-lyrics-ttml-gaps`; `F340-lyrics-fullscreen-button`; `F330-visualizer-voice`; `F320-sleep-timer-end-of-song`.

Steps: (1) `git apply --check .sync-cache/patches/<group>.patch` for each group, then apply; (2) hand-port the `adapt-*` files listed by `python3 tools/upstream_sync.py list --group <group>`; (3) run the group's acceptance tests (R3); (4) update docs/UPSTREAM_SYNC_INVENTORY.md in the same PR.

### R4: WG-06
Library and UI behavior: scrollbar, tab order, quick-play, thumbnails, tablet mini player. Overlaps #267.

| Group | Pending files | Lines | Clean | New | Adapt | Arch. | Existing PR overlap (files touched) |
|---|---|---|---|---|---|---|---|
| WG-06-library-thumbnails | 137 | 36531 | 10 | 71 | 24 | 32 | #265 (3), #267 (6), #269 (2), #271 (2), #272 (2), #273 (2), #274 (2), #275 (2), #276 (2) |

Features to deliver: `F340-quickplay-resume-per-section`; `F340-scrollbar`; `F340-tablet-miniplayer`; `F340-thumbnail-throttle`; `F330-folder-emblems-counts`.

Steps: (1) `git apply --check .sync-cache/patches/<group>.patch` for each group, then apply; (2) hand-port the `adapt-*` files listed by `python3 tools/upstream_sync.py list --group <group>`; (3) run the group's acceptance tests (R4); (4) update docs/UPSTREAM_SYNC_INVENTORY.md in the same PR.

### R5: WG-07
Networking: FTP, SMB, SFTP, Jellyfin downloads, SkipDB. Overlaps #269 and #276 (SkipDB). Credentials stay behind the existing JellyfinClient/MediaServerPreferences protections.

| Group | Pending files | Lines | Clean | New | Adapt | Arch. | Existing PR overlap (files touched) |
|---|---|---|---|---|---|---|---|
| WG-07-network-servers | 77 | 23362 | 10 | 13 | 34 | 20 | #264 (4), #265 (1), #269 (2), #271 (1), #272 (1), #273 (1), #274 (1), #275 (1), #276 (1) |

Features to deliver: `F340-jellyfin-downloads-watched`; `F330-ftp-listing`; `F330-smb-sftp-stability`; `F34x-skipdb`.

Steps: (1) `git apply --check .sync-cache/patches/<group>.patch` for each group, then apply; (2) hand-port the `adapt-*` files listed by `python3 tools/upstream_sync.py list --group <group>`; (3) run the group's acceptance tests (R5); (4) update docs/UPSTREAM_SYNC_INVENTORY.md in the same PR.

### R5b: WG-13
Media tools: screenshots, script editor crash fixes, Media Info, clip. Pending count is mostly asset files (format logos, TextMate grammars); the code is small. Can run in parallel with R5.

| Group | Pending files | Lines | Clean | New | Adapt | Arch. | Existing PR overlap (files touched) |
|---|---|---|---|---|---|---|---|
| WG-13-media-tools | 224 | 12172 | 3 | 210 | 7 | 4 | #267 (1) |

Features to deliver: `F340-screenshot-sdr-editor-crashes`.

Steps: (1) `git apply --check .sync-cache/patches/<group>.patch` for each group, then apply; (2) hand-port the `adapt-*` files listed by `python3 tools/upstream_sync.py list --group <group>`; (3) run the group's acceptance tests (R5b); (4) update docs/UPSTREAM_SYNC_INVENTORY.md in the same PR.

### R6: WG-08
Room migration for snapshots and watch statistics. Collides with #271 (see Existing PRs).

| Group | Pending files | Lines | Clean | New | Adapt | Arch. | Existing PR overlap (files touched) |
|---|---|---|---|---|---|---|---|
| WG-08-database-snapshots-stats | 57 | 18024 | 10 | 22 | 17 | 8 | #267 (1), #271 (2), #276 (1) |

Features to deliver: `F300-snapshots`.

Steps: (1) `git apply --check .sync-cache/patches/<group>.patch` for each group, then apply; (2) hand-port the `adapt-*` files listed by `python3 tools/upstream_sync.py list --group <group>`; (3) run the group's acceptance tests (R6); (4) update docs/UPSTREAM_SYNC_INVENTORY.md in the same PR.

### R7: WG-10
UI kit. Only the pieces other PRs need; Liquid Glass stays player-only; no launcher icon work.

| Group | Pending files | Lines | Clean | New | Adapt | Arch. | Existing PR overlap (files touched) |
|---|---|---|---|---|---|---|---|
| WG-10-theme-ui-kit | 71 | 15349 | 6 | 28 | 22 | 15 | #265 (1), #271 (1), #272 (1), #273 (1), #274 (1), #275 (1), #276 (1) |

Steps: (1) `git apply --check .sync-cache/patches/<group>.patch` for each group, then apply; (2) hand-port the `adapt-*` files listed by `python3 tools/upstream_sync.py list --group <group>`; (3) run the group's acceptance tests (R7); (4) update docs/UPSTREAM_SYNC_INVENTORY.md in the same PR.

### R8: WG-14, WG-15
Remaining misc: AI endpoint, DI, device utilities, crash screen, and the Secure Folder / update-flow delta. #264 (PR-02) is the reference design there: review each file against its checks and keep them; this audit did not judge the remaining upstream delta in that group.

| Group | Pending files | Lines | Clean | New | Adapt | Arch. | Existing PR overlap (files touched) |
|---|---|---|---|---|---|---|---|
| WG-14-security-updates | 24 | 6817 | 3 | 6 | 10 | 5 | #264 (6) |
| WG-15-ai-misc | 52 | 9548 | 7 | 10 | 25 | 10 | #269 (1), #271 (1), #275 (1), #276 (1) |

Steps: (1) `git apply --check .sync-cache/patches/<group>.patch` for each group, then apply; (2) hand-port the `adapt-*` files listed by `python3 tools/upstream_sync.py list --group <group>`; (3) run the group's acceptance tests (R8); (4) update docs/UPSTREAM_SYNC_INVENTORY.md in the same PR.

### R9: WG-16
Strings for every locale via the keyed merge patch, applied last so no unused-resource lint noise.

| Group | Pending files | Lines | Clean | New | Adapt | Arch. | Existing PR overlap (files touched) |
|---|---|---|---|---|---|---|---|
| WG-16-resources-i18n | 90 | 31320 | 11 | 75 | 4 | 0 | #264 (1), #275 (1) |

Steps: (1) `git apply --check .sync-cache/patches/<group>.patch` for each group, then apply; (2) hand-port the `adapt-*` files listed by `python3 tools/upstream_sync.py list --group <group>`; (3) run the group's acceptance tests (R9); (4) update docs/UPSTREAM_SYNC_INVENTORY.md in the same PR.

### Decision-gated groups (no PR until the owner decides)
- **WG-11-ytdlp-torrent-flavors** (39 pending files): `F311-flavors-sideload-play` Architectural: changes build flavors, ships libpython .so binaries and a Python zip. Needs owner decision and provenance review.; `F300-ytdlp-python` Binary libraries need provenance; QuantumMPV has its own yt-dlp persistence design (docs/yt-dlp-download-persistence.md).
- **WG-12-tv-remote** (14 pending files): `F311-tv-file-picker` Exported documents provider is a new IPC surface. Phase 2 deferred it pending security review.; `F300-remote-pairing` Opens a local network listener; requires opt-in design and security review (Phase 2 evaluation).

### Distributed
- **WG-09** settings: each feature PR adds its own preference keys. Missing upstream keys: 233 (full list in data/signals.json); only the keys of ported features are added.

## Cross-cutting upstream changes with no match in master
Flags come from commit subjects and touched paths (`commits.csv`, column `flags`). They only prioritise review; a flagged commit may already be covered by a differently shaped QuantumMPV change.

**Security-relevant** (7 commits)

| Commit | Release | Subject |
|---|---|---|
| `186bd654f` | v3.0.0 | refactor(ui): sanitize liquid glass and fix yt-dlp startup regression |
| `43ecfc909` | v3.0.0 | feat(permission): enhance storage permission handling for Play Store builds |
| `24935b6ed` | v3.0.0 | feat(secure-folder): add Secure Folder Settings screen with destroy, hide/unhide and gate settin |
| `623d675f7` | v3.0.0 | feat(secure-folder): settings screen, PIN-gated biometric enable, 4/6 digit PIN option |
| `f892227aa` | v3.0.0 | i18n: translate Secure Folder settings strings |
| `74f7d6371` | v3.0.0 | feat(permission): implement PermissionRecovery for handling revoked runtime permissions feat: Ap |
| `0bb996675` | v3.0.0 | Show all native dependencies exported by mpvlib in Device Info |

**Database or schema** (25 commits)

| Commit | Release | Subject |
|---|---|---|
| `c5eb9c837` | v2.7.0 | feat(audiobooks): add online cover art and metadata fetching for local and Audiobookshelf |
| `c449d827a` | v2.7.0 | feat: update PlayerSheetHeader layout and add imePadding to SharedAddServerDialog |
| `396c19dad` | v2.7.0 | feat(browser,about): update manual grid controls and contributor profile merging |
| `f811d7512` | v2.7.0 | feat(playlist): support network videos in regular playlists |
| `19ed36b7b` | v2.7.0 | fix(playlist): keep entries usable when a connection is re-created |
| `704197589` | v2.7.0 | feat(playlists): discover local IPTV files automatically |
| `553b46631` | v2.7.0 | feat(snapshots): capture frames into a snapshots tab |
| `3500e9b31` | v2.7.0 | feat(snapshots): organise snapshots into folders |
| `6d89061e5` | v2.7.0 | feat(playlists): persist read-only ZIP archives (#764) |
| `7a9d980b1` | v2.7.0 | feat(snapshots): add a mosaic layout for frames in a folder |
| `ed3949375` | v3.0.0 | feat(browser): add Profile hub and redesign playlists |
| `36ecf82c5` | v3.0.0 | feat(playlist): render stacked playlist artwork and add delete action in profile |
| `6d6020b8e` | v3.0.0 | fix(player): stop subtitle-touch crash and merge overlay zoom options |
| `24935b6ed` | v3.0.0 | feat(secure-folder): add Secure Folder Settings screen with destroy, hide/unhide and gate settin |

...and 11 more in `data/commits.csv`.

**Native library or cpp** (2 commits)

| Commit | Release | Subject |
|---|---|---|
| `50cf4a1c0` | v3.0.0 | Exclude yt-dlp and libtorrent payloads from the Play Store build |
| `a2e7757b0` | v3.0.0 | Wire the yt-dlp source set and Play payload exclusion into the build |

## Existing draft PRs: reuse and interaction
| PR | Head | State | Commits | Files | Shared commits | Room v | Closer to v3.4.0 | Farther | No upstream counterpart | Groups touched |
|---|---|---|---|---|---|---|---|---|---|---|
| #264 | 8d21633d | behind | 5 | 27 | 0 | 27 | 4 | 9 | 13 | WG-07, WG-09, WG-14, WG-16, WG-17 |
| #265 | dd923764 | behind | 7 | 25 | 5 | 27 | 6 | 3 | 14 | WG-02, WG-03, WG-06, WG-07, WG-09, WG-10, WG-17 |
| #266 | 179b0970 | behind | 9 | 28 | 0 | 27 | 0 | 15 | 12 | WG-02, WG-03, WG-05, WG-09 |
| #267 | e0942ff9 | behind | 8 | 21 | 0 | 27 | 1 | 9 | 11 | WG-02, WG-06, WG-08, WG-13 |
| #268 | b0c12e8d | behind | 5 | 11 | 0 | 27 | 0 | 3 | 8 | WG-02, WG-03, WG-09 |
| #269 | 0456bae7 | behind | 11 | 19 | 0 | 27 | 0 | 3 | 14 | WG-06, WG-07, WG-15 |
| #270 | 62780226 | behind | 6 | 8 | 0 | 27 | 0 | 1 | 7 | WG-04 |
| #271 | 31ba094f | dirty | 15 | 38 | 5 | 28 | 5 | 4 | 23 | WG-02, WG-03, WG-06, WG-07, WG-08, WG-09, WG-10, WG-15, WG-17 |
| #272 | 797a5bfa | behind | 13 | 23 | 5 | 27 | 5 | 2 | 14 | WG-02, WG-06, WG-07, WG-09, WG-10, WG-17 |
| #273 | 8acdda8a | behind | 9 | 21 | 5 | 27 | 5 | 2 | 11 | WG-02, WG-06, WG-07, WG-09, WG-10, WG-11, WG-17 |
| #274 | 4e341451 | behind | 7 | 20 | 5 | 27 | 5 | 2 | 11 | WG-02, WG-06, WG-07, WG-09, WG-10, WG-17 |
| #275 | 32cb0c91 | behind | 11 | 31 | 5 | 27 | 5 | 8 | 15 | WG-02, WG-06, WG-07, WG-09, WG-10, WG-15, WG-16, WG-17 |
| #276 | 881a463b | behind | 9 | 28 | 5 | 27 | 5 | 6 | 15 | WG-02, WG-06, WG-07, WG-08, WG-09, WG-10, WG-15, WG-17 |

How to read it: these PRs are QuantumMPV-original designs (policy classes, hardening), not ports, so almost no file reaches upstream's text (`closes` is 0 for every PR). `Farther` means the PR changes a pending file in a direction that increases the line distance to upstream; that is expected when the PR adds QuantumMPV-only logic and is not a defect. Files that master changed after the PR forked are counted as `stale-base`, not compared.

Interactions the tool found:
- 5 commits are identical (same patch-id) in #265, #271, #272, #273, #274, #275, #276: "PR-03: decouple autoplay queue and serialize native events"; "PR-03: extract player orientation policy"; "PR-03: extract player orientation policy with tests"; "PR-03: repin mpvlib v1.1.9 and enable player predictive back"; "PR-03: wire predictive back and TV focus in player sheets". Land the PR that owns them first (#265, PR-03); the others shrink after a rebase. Never cherry-pick the shared commits twice, and take mpvlib from R1, not from the repin inside them.
- Room: master is at schema 28 (`MIGRATION_27_28` and `28.json`, added by #263). #271 also claims schema 28 with its own `27 -> 28` migration and `28.json`. Only one can own 28. Renumber the PR's migration to 29 after rebasing, and let R6 add upstream's snapshot and watch-statistics tables on top of that. Upstream's own number (35) is not a target.
- Every PR branch forked at `08fbbe36`, before master gained #263. Rebase onto current master before review; `mergeable_state` above is GitHub's view.

## Dependencies, native libraries, migrations
- Version-catalog entries that changed upstream since the ancestor: 81 (27 absent from master, 29 different, 25 already equal). Details: `data/signals.json`.
- Native: master `v1.1.8.9`, upstream `1.1.11.1`. Update `native-artifacts.json` with the new release's sha256, source and mpv/ffmpeg revisions and run `tools/verify_native_artifacts.py`; QuantumMPV does not resolve mpvlib through Gradle.
- Room: upstream tables not in master: frame_captures, snapshot_folders.
- Catalog entries upstream added or changed that master lacks (27): `androidsvg`, `androidsvg`, `androidx-core-splashscreen`, `androidx-media3-exoplayer-core`, `androidx-media3-exoplayer-hls`, `androidx-media3-ui`, `androidx-work-runtime`, `androidxCoreSplashScreen`, `androidxMaterial3`, `dcerpc`, `dcerpc`, `guava`, `guava`, `haze`, `haze-blur`, `ktlintCli`, `lazyColumnScrollbar`, `mediainfo-lib`, `mpvlib`, `mpvlib-fongmi`, `mpvlib-no-vulkan`, `mpvlib-standard`, `telephoto`, `telephoto-zoomable`, `timber`, `timber`, `workManager`. Take only those a ported feature imports; the Dependabot PRs own routine bumps.
- Manifest items added upstream and absent in master: activity: .ClassicLauncher, .ClassicMainActivity, .IconAmberBlack, .IconAmberWhite, .IconAzureBlack, .IconAzureClassic; activity-alias: .ClassicLauncher, .IconAmberBlack, .IconAmberWhite, .IconAzureBlack, .IconAzureClassic, .IconAzureGradient; provider: .presentation.crash.CrashReportProvider, .ui.tv.TvDocumentsProvider, androidx.startup.InitializationProvider; receiver: .ui.player.MediaPlayerPillWidget, .ui.player.MediaPlayerWidget, .ui.preferences.LauncherIconRepairReceiver; service: androidx.work.impl.foreground.SystemForegroundService; uses-feature: android.hardware.wifi; uses-permission: android.permission.CHANGE_WIFI_MULTICAST_STATE, android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION, android.permission.VIBRATE. Each is security-reviewed before it is copied (permissions, exported components, foreground service types).

## Largest architectural conflicts (top 6 per group)
Full list: `data/files.csv`, filter `class = architectural`.

**WG-17-build-deps**: `AndroidManifest.xml` (14 hunks, 1570 lines); `build.gradle.kts` (16 hunks, 392 lines); `libs.versions.toml` (10 hunks, 111 lines)

**WG-11-ytdlp-torrent-flavors**: `AppDownloadManager.kt` (0 hunks, 1178 lines)

**WG-08-database-snapshots-stats**: `ProfileScreen.kt` (0 hunks, 1966 lines); `SecureFolderRepository.kt` (5 hunks, 784 lines); `PlaylistRepository.kt` (20 hunks, 688 lines); `SnapshotScreen.kt` (0 hunks, 653 lines); `28.json` (0 hunks, 537 lines); `SnapshotFolderScreen.kt` (0 hunks, 438 lines)

**WG-05-visualizer**: `ParticleFeedbackRenderer.kt` (10 hunks, 333 lines)

**WG-04-music-lyrics**: `MusicLibraryContent.kt` (69 hunks, 3227 lines); `AudiobookLibraryScreen.kt` (0 hunks, 1975 lines); `PlaylistDetailScreen.kt` (14 hunks, 1413 lines); `FloatingLyricsPill.kt` (0 hunks, 1348 lines); `LyricsRepository.kt` (15 hunks, 988 lines); `LyricsTranslationService.kt` (0 hunks, 769 lines)

**WG-13-media-tools**: `ClipOverlayView.kt` (0 hunks, 1809 lines); `MediaInfoActivity.kt` (40 hunks, 1189 lines); `MpvHelpData.kt` (1 hunks, 1149 lines); `PlaybackMediaInfoSheet.kt` (0 hunks, 276 lines)

**WG-02-player-core**: `PlayerViewModel.kt` (121 hunks, 6695 lines); `PlayerActivity.kt` (0 hunks, 6467 lines); `PlaybackSession.kt` (89 hunks, 3832 lines); `MediaPlaybackService.kt` (55 hunks, 3057 lines); `MPVView.kt` (20 hunks, 1327 lines); `TrackSelector.kt` (9 hunks, 859 lines)

**WG-03-player-controls-ui**: `AudioPlayerControls.kt` (50 hunks, 5371 lines); `PlayerControls.kt` (50 hunks, 4863 lines); `GestureHandler.kt` (39 hunks, 2171 lines); `PlayerControlsShared.kt` (30 hunks, 1888 lines); `LyricsView.kt` (27 hunks, 1431 lines); `Seekbar.kt` (34 hunks, 1243 lines)

**WG-07-network-servers**: `JellyfinViewModel.kt` (56 hunks, 2449 lines); `JellyfinCards.kt` (37 hunks, 2133 lines); `JellyfinContent.kt` (40 hunks, 2019 lines); `JellyfinDetailSheet.kt` (21 hunks, 1288 lines); `NetworkStreamingProxy.kt` (13 hunks, 1058 lines); `SmbClient.kt` (8 hunks, 725 lines)

**WG-06-library-thumbnails**: `MainScreen.kt` (25 hunks, 2420 lines); `FolderListScreen.kt` (30 hunks, 1892 lines); `FileSystemBrowserScreen.kt` (28 hunks, 1527 lines); `VideoListScreen.kt` (20 hunks, 1457 lines); `VideoCard.kt` (35 hunks, 1338 lines); `DownloadsScreen.kt` (0 hunks, 1259 lines)

**WG-14-security-updates**: `SecureFolderGateScreen.kt` (8 hunks, 702 lines); `CrashActivity.kt` (1 hunks, 654 lines); `UpdateManager.kt` (18 hunks, 509 lines); `UpdateViewModel.kt` (11 hunks, 408 lines); `SecureFolderSettingsScreen.kt` (0 hunks, 331 lines)

**WG-12-tv-remote**: `RemoteControlScreen.kt` (0 hunks, 496 lines); `TvFocusNavigation.kt` (0 hunks, 320 lines)

**WG-10-theme-ui-kit**: `PlayerSheet.kt` (14 hunks, 733 lines); `Theme.kt` (11 hunks, 489 lines); `AppTheme.kt` (10 hunks, 464 lines); `ScreenNavigation.kt` (0 hunks, 444 lines); `LiquidGlassUtils.kt` (0 hunks, 437 lines); `NavigationTransitions.kt` (0 hunks, 395 lines)

**WG-09-settings-prefs**: `FoldersPreferencesScreen.kt` (11 hunks, 2118 lines); `SearchablePreference.kt` (15 hunks, 1825 lines); `AppearancePreferencesScreen.kt` (24 hunks, 1422 lines); `PlayerPreferencesScreen.kt` (18 hunks, 1375 lines); `SubtitlesPreferencesScreen.kt` (12 hunks, 1375 lines); `AudioPreferencesScreen.kt` (14 hunks, 1323 lines)

**WG-15-ai-misc**: `MediaFileRepository.kt` (11 hunks, 981 lines); `MainActivity.kt` (21 hunks, 867 lines); `IntroDbRepository.kt` (3 hunks, 814 lines); `SeerrRepository.kt` (0 hunks, 751 lines); `DatabaseModule.kt` (13 hunks, 738 lines); `JellyfinRepository.kt` (8 hunks, 722 lines)

## Preserved on purpose
- Branding, application id, launcher icon and `QuantumMPV-` APK naming: exclusions `launcher-identity` and `upstream-ci-release` in the config. `protected` paths (manifest, `app/build.gradle.kts`, updater, Jellyfin client, network security config, workflows, README, CHANGELOG, `native-artifacts.*`) are never put in a patch bundle.
- Security work: #263 (merged), #264 and the S01-S16 findings. A port that touches `UpdateManager`, `JellyfinClient`, `MediaServerPreferences` or the network security config needs a human diff review.
- QuantumMPV-only features (Support screen, custom commands, Quiet Geometry, Classic/Clear Glass) are `qmpv-only` and never overwritten: the merge keeps master's side wherever both changed the same lines.
