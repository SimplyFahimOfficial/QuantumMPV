# Acceptance tests per work group

Generated. `python3 tools/upstream_sync.py accept [--group WG-xx]` runs the checks marked auto and prints the rest. A group is done when every auto check passes and the manual checks are signed off in the PR description. The auto parity gate fails while any file is still `pending`, so it is expected to fail today.

## WG-01-native-mpvlib (R1)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F340-mpvlib-1.1.11.1`: `1\.1\.11\.1` in `(native-artifacts\.json|libs\.versions\.toml)$` found in the tree.

Commands (CI):
- `python3 tools/test_native_artifacts.py`
- `python3 tools/verify_native_artifacts.py --download`

Manual (device):
- [ ] Play a 4K HEVC HDR file and a VP9 file on arm64 and one 32-bit device.
- [ ] Open stats page 2: pass timings are non-zero in standard GPU mode.

## WG-17-build-deps (R1)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.

Commands (CI):
- `./gradlew :app:assembleStandardDebug :app:assembleFongmiDebug :app:assembleNoVulkanDebug`
- `./gradlew :app:dependencies --configuration standardReleaseRuntimeClasspath`

Manual (device):
- [ ] Dependency review job passes; no new repository outside Maven Central/Google/JitPack allow-list.

## WG-11-ytdlp-torrent-flavors (decision-gated)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F311-torrent-downloads`: `TorrentStreamingEngine` found in the tree.
3. Feature probe `F311-flavors-sideload-play`: `sideloadImplementation|flavorDimensions` found in the tree.
4. Feature probe `F300-ytdlp-python`: `libpython` found in the tree.

Commands (CI):
- `python3 tools/check_android_security.py`
- `python3 tools/verify_native_artifacts.py --download`

Manual (device):
- [ ] Every new binary has a recorded source, license and sha256 in native-artifacts.json.

## WG-08-database-snapshots-stats (R6)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F300-profile-hub`: `ProfileScreen` found in the tree.
3. Feature probe `F300-snapshots`: `SnapshotFolder` found in the tree.
4. Feature probe `F300-watch-stats`: `WatchStatsRepository` found in the tree.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest --tests '*Migration*' --tests '*Snapshot*' --tests '*WatchStats*'`
- `./gradlew :app:connectedStandardDebugAndroidTest --tests '*MigrationTest*'`

Manual (device):
- [ ] Upgrade a device from the current release with data: library, history, playlists, bookmarks intact.
- [ ] Take a snapshot; it appears on Profile; watch stats accumulate across a played file.

## WG-05-visualizer (R3)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F330-visualizer-voice`: `VoiceBand|trackball` found in the tree.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest --tests '*Visualizer*'`

Manual (device):
- [ ] Galaxy and Blob visualizers react to voice and rotate 360 degrees on a mid-range GPU; reduced-motion disables rotation.

## WG-04-music-lyrics (R3)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F340-music-volume-slider`: `audio_show_volume_slider` found in the tree.
3. Feature probe `F340-song-metadata-autofill`: `SongMetadataAutofill` found in the tree.
4. Feature probe `F340-lyrics-ttml-gaps`: `withInstrumentalGaps` AND `stripDoctype|timedParagraphs` found in the tree.
5. Feature probe `F340-lyrics-fullscreen-button`: `onToggleLyricsFullscreen` found in the tree.
6. Feature probe `F320-sleep-timer-end-of-song`: `SleepTimer` AND `sleep_timer_end_of_song|SleepTimerEndOfSong|endOfSong` found in the tree.
7. Feature probe `F311-lyrics-editor-floating`: `LyricsEditor` AND `FloatingLyrics` found in the tree.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest --tests '*Lyrics*' --tests '*Ttml*' --tests '*SleepTimer*'`

Manual (device):
- [ ] Lyrics fullscreen toggle works and does not auto-trigger after 5 s idle.
- [ ] Instrumental gap shows travelling-pulse dots; TTML file parses with word sweep.
- [ ] Privacy review recorded before any new network lyric or metadata source ships.

## WG-13-media-tools (R5b)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F340-screenshot-sdr-editor-crashes`: `captureDirectVideoFrame` AND `LayoutStateChangeEvent|interceptTargets` found in the tree.
3. Feature probe `F311-format-badges-mediainfo`: `MediaFormatBadge` found in the tree.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest --tests '*Screenshot*' --tests '*MediaInfo*' --tests '*Editor*'`

Manual (device):
- [ ] HDR screenshot has SDR-correct colors; script editor opens on a release build without crashing.

## WG-02-player-core (R2)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F340-scrub-seek`: `awaitScrubSeekSettled|SCRUB_SEEK_STEP_SECONDS` found in the tree.
3. Feature probe `F340-anime4k-applied`: `selectThermalSafeAnime4K` AND `player_anime4k_unavailable` found in the tree.
4. Feature probe `F340-dv7-vp9-hdr-crashes`: `applyDolbyVisionProfile7HwdecGuardLocked` AND `hardwareSupportsVp9Profile` AND `isSecondarySubtitleActiveCached|getCachedPropertyString` found in the tree.
5. Feature probe `F340-subtitle-manual-tracking`: `ManualSubtitleSelectionTracker` found in the tree.
6. Feature probe `F340-shuffle-repeat-per-type`: `shuffle_enabled_audio` AND `repeat_mode_audio` found in the tree.
7. Feature probe `F340-crossfade`: `crossfadeSeconds|audio_crossfade_seconds` found in the tree.
8. Feature probe `F340-skip-silence`: `audio_skip_silence` found in the tree.
9. Feature probe `F340-keep-music-after-recents`: `audio_keep_on_task_removed` found in the tree.
10. Feature probe `F320-layout-switch`: `switchPlayerLayout|SwitchToAudio|LayoutSwitch` found in the tree.
11. Feature probe `F320-linear-passthrough`: `linear.?passthrough` found in the tree.
12. Feature probe `F311-motion-interpolation`: `motion_interpolation|MotionInterpolation` found in the tree.
13. Feature probe `F300-ambient-modes`: `ambient_ambilight_intensity` AND `ambient_mirror_opacity` found in the tree.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest --tests '*PlaybackSession*' --tests '*Scrub*' --tests '*SubtitleSelection*' --tests '*Shuffle*'`
- `python3 tools/test_upstream_release_ports.py`

Manual (device):
- [ ] Scrub slowly across a 60 s keyframe gap in both seek modes: the frame updates under the finger; release lands within 0.1 s.
- [ ] Select each Anime4K mode: the chip and the mpv shader chain match; with mpv.conf shaders the app says so.
- [ ] Play DV P7, a VP9 profile 2 file and enable HDR on a Samsung device: no crash.
- [ ] Crossfade and skip silence: autoplay advances after a skipped silent tail.

## WG-03-player-controls-ui (R2)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F340-reset-speed-longpress`: `resetPlaybackSpeed` found in the tree.
3. Feature probe `F340-playlist-swipe-remove`: `removePlaylistItem` found in the tree.
4. Feature probe `F311-live-player-settings`: `PlayerSettingsPanel` found in the tree.
5. Feature probe `F300-subtitle-gestures`: `SubtitleDrag|subtitle_drag|subtitleReposition` found in the tree.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest --tests '*PlayerControls*'`
- `python3 tools/test_quantummpv_custom_features.py`

Manual (device):
- [ ] Long-press speed pill resets to 1.0x.
- [ ] Swipe a playlist row away in audio and video; the current item never disappears.

## WG-07-network-servers (R5)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F340-jellyfin-downloads-watched`: `groupJellyfinSeries` AND `EpisodeDownloadState` found in the tree.
3. Feature probe `F330-ftp-listing`: `ListingFtpClient` found in the tree.
4. Feature probe `F330-smb-sftp-stability`: `NetrShareEnum` found in the tree.
5. Feature probe `F330-shoutcast`: `shoutcast` found in the tree.
6. Feature probe `F320-nearby-servers`: `Ssdp` found in the tree.
7. Feature probe `F311-dlna`: `Dlna` found in the tree.
8. Feature probe `F34x-skipdb`: `SkipDb` found in the tree.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest --tests '*Ftp*' --tests '*Smb*' --tests '*Jellyfin*' --tests '*Dlna*' --tests '*Syncplay*'`
- `python3 tools/validate_quantummpv_identity.py`

Manual (device):
- [ ] FTP server with bracketed folder names lists correctly; macOS SMB share enumeration works.
- [ ] Jellyfin downloads grouped by series, multi-select delete, per-episode watched toggle updates server.

## WG-06-library-thumbnails (R4)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F340-quickplay-resume-per-section`: `showNothingToResume` AND `matchesSearchTokens` found in the tree.
3. Feature probe `F340-scrollbar`: `scrollbar_drag_label_scale|thumbThickness` AND `lazycolumnscrollbar` in `(libs\.versions\.toml|\.gradle\.kts)$` found in the tree.
4. Feature probe `F340-tab-order`: `savedOrder` found in the tree.
5. Feature probe `F340-tablet-miniplayer`: `canPlaceMiniPlayerBeside` found in the tree.
6. Feature probe `F340-thumbnail-throttle`: `backgroundParallelism` in `ThumbnailRepository` found in the tree.
7. Feature probe `F330-folder-emblems-counts`: `FolderEmblem` found in the tree.
8. Feature probe `F320-watched-threshold`: `watched_threshold` found in the tree.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest --tests '*Folder*' --tests '*Thumbnail*' --tests '*Search*'`

Manual (device):
- [ ] Reorder tabs so Videos is last: first tab is the app's default root after restart.
- [ ] Scrollbar: thin at rest, fat while dragging, letters only while dragging; works with 10k-item library.
- [ ] Tablet: mini player sits beside the navbar; IME open does not move navbar.

## WG-14-security-updates (R8)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest --tests '*UpdateIntegrity*' --tests '*SecureFolder*'`

Manual (device):
- [ ] Updater still verifies package, version, signer and ABI before install.

## WG-12-tv-remote (decision-gated)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F311-tv-file-picker`: `DocumentsProvider` found in the tree.
3. Feature probe `F300-remote-pairing`: `PairingServer|RemotePairing` found in the tree.

Commands (CI):
- `python3 tools/check_android_security.py`
- `./gradlew :app:testStandardDebugUnitTest --tests '*Tv*' --tests '*Remote*'`

Manual (device):
- [ ] Pairing listener is opt-in, LAN-only, rate-limited; verified with a port scan from another host while disabled.

## WG-10-theme-ui-kit (R7)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F300-m3-expressive`: `AppToast|Sonner` found in the tree.

Commands (CI):
- `python3 tools/test_quantummpv_custom_features.py`

Manual (device):
- [ ] Surface-style picker still offers only Classic and Clear Glass.
- [ ] Liquid Glass (if built) is player-only, off by default, and falls back below Android 12.

## WG-09-settings-prefs (distributed)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.
2. Feature probe `F340-playback-notification-prefs`: `PlaybackNotificationPreferencesScreen|playback_notification_mode` found in the tree.
3. Feature probe `F330-predictive-back-styles`: `BackAnimationStyle|back_animation` found in the tree.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest --tests '*Preferences*'`

Manual (device):
- [ ] Every new preference key has a default, a settings row, a string, and is in backup/restore.

## WG-15-ai-misc (R8)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.

Commands (CI):
- `./gradlew :app:testStandardDebugUnitTest`

Manual (device):
- [ ] Custom AI endpoint still HTTPS-only with redacted logs.

## WG-16-resources-i18n (R9)
Auto:
1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review) when `files --target HEAD` runs.

Commands (CI):
- `./gradlew :app:lintStandardDebug`
- `python3 tools/upstream_sync.py files --target HEAD`

Manual (device):
- [ ] No 'mpvRx' string visible in any locale.
