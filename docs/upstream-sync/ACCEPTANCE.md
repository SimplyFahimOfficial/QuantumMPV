# Acceptance tests per work group

Generated. `python3 tools/upstream_sync.py accept [--group WG-xx|14]` runs the auto checks and prints the rest; unknown groups exit 2. A group is done when every auto check passes and the manual checks are signed off in the PR description. The gates fail while any file is pending, so they are expected to fail today.

## WG-01-native-mpvlib (R1)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F340-mpvlib-1.1.11.1`: `1\.1\.11\.1` in `(native-artifacts\.json|libs\.versions\.toml)$`; or an approved ledger decision.

Commands (CI):

- `python3 tools/test_native_artifacts.py`
- `python3 tools/verify_native_artifacts.py --download`

Manual (device):

- [ ] Play a 4K HEVC HDR file and a VP9 file on arm64 and one 32-bit device.
- [ ] Open stats page 2: pass timings are non-zero in standard GPU mode.

## WG-17-build-deps (R1)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.

Commands (CI):

- `./gradlew :app:assembleStandardDebug :app:assembleFongmiDebug :app:assembleNoVulkanDebug`
- `./gradlew :app:dependencies --configuration standardReleaseRuntimeClasspath`

Manual (device):

- [ ] Dependency review job passes; no new repository outside Maven Central/Google/JitPack allow-list.

## WG-11-ytdlp-torrent-flavors (#273 + G1 (gated))

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F311-torrent-downloads`: `TorrentStreamingEngine`; or an approved ledger decision.
4. Feature `F311-flavors-sideload-play`: `sideloadImplementation|flavorDimensions`; or an approved ledger decision.
5. Feature `F300-ytdlp-python`: `libpython`; or an approved ledger decision.

Commands (CI):

- `python3 tools/check_android_security.py`
- `python3 tools/verify_native_artifacts.py --download`

Manual (device):

- [ ] Every new binary has a recorded source, license and sha256 in native-artifacts.json.

## WG-08-database-snapshots-stats (#271)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F300-profile-hub`: `ProfileScreen`; or an approved ledger decision.
4. Feature `F300-snapshots`: `SnapshotFolder` OR alternative `SnapshotRepository|SnapshotLibraryPolicy` with test `SnapshotLibraryPolicy|SnapshotMapper`; or an approved ledger decision.
5. Feature `F300-watch-stats`: `WatchStatsRepository`; or an approved ledger decision.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest --tests '*Migration*' --tests '*Snapshot*' --tests '*WatchStats*'`
- `./gradlew :app:connectedStandardDebugAndroidTest --tests '*MigrationTest*'`

Manual (device):

- [ ] Upgrade a device from the current release with data: library, history, playlists, bookmarks intact.
- [ ] Take a snapshot; it appears on Profile; watch stats accumulate across a played file.

## WG-05-visualizer (#266)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F330-visualizer-voice`: `VoiceBand|trackball` OR alternative `VoiceBandTracker|TrackballRotation` with test `Trackball|VoiceBand`; or an approved ledger decision.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest --tests '*Visualizer*'`

Manual (device):

- [ ] Galaxy and Blob visualizers react to voice and rotate 360 degrees on a mid-range GPU; reduced-motion disables rotation.

## WG-04-music-lyrics (#270)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F340-music-volume-slider`: `audio_show_volume_slider`; or an approved ledger decision.
4. Feature `F340-song-metadata-autofill`: `SongMetadataAutofill`; or an approved ledger decision.
5. Feature `F340-lyrics-ttml-gaps`: `withInstrumentalGaps` AND `stripDoctype|timedParagraphs` OR alternative `LyricsTimingPolicy` with test `Lyrics.*Timing|Ttml`; or an approved ledger decision.
6. Feature `F340-lyrics-fullscreen-button`: `onToggleLyricsFullscreen`; or an approved ledger decision.
7. Feature `F320-sleep-timer-end-of-song`: `SleepTimer` AND `sleep_timer_end_of_song|SleepTimerEndOfSong|endOfSong`; or an approved ledger decision.
8. Feature `F311-lyrics-editor-floating`: `LyricsEditor` AND `FloatingLyrics`; or an approved ledger decision.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest --tests '*Lyrics*' --tests '*Ttml*' --tests '*SleepTimer*'`

Manual (device):

- [ ] Lyrics fullscreen toggle works and does not auto-trigger after 5 s idle.
- [ ] Instrumental gap shows travelling-pulse dots; TTML file parses with word sweep.
- [ ] Privacy review recorded before any new network lyric or metadata source ships.

## WG-13-media-tools (distributed)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F340-screenshot-sdr-editor-crashes`: `captureDirectVideoFrame` AND `LayoutStateChangeEvent|interceptTargets`; or an approved ledger decision.
4. Feature `F311-format-badges-mediainfo`: `MediaFormatBadge`; or an approved ledger decision.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest --tests '*Screenshot*' --tests '*MediaInfo*' --tests '*Editor*'`

Manual (device):

- [ ] HDR screenshot has SDR-correct colors; script editor opens on a release build without crashing.

## WG-02-player-core (#265)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F340-scrub-seek`: `awaitScrubSeekSettled|SCRUB_SEEK_STEP_SECONDS`; or an approved ledger decision.
4. Feature `F340-anime4k-applied`: `selectThermalSafeAnime4K` AND `player_anime4k_unavailable`; or an approved ledger decision.
5. Feature `F340-dv7-vp9-hdr-crashes`: `applyDolbyVisionProfile7HwdecGuardLocked` AND `hardwareSupportsVp9Profile` AND `isSecondarySubtitleActiveCached|getCachedPropertyString`; or an approved ledger decision.
6. Feature `F340-subtitle-manual-tracking`: `ManualSubtitleSelectionTracker`; or an approved ledger decision.
7. Feature `F340-shuffle-repeat-per-type`: `shuffle_enabled_audio` AND `repeat_mode_audio`; or an approved ledger decision.
8. Feature `F340-crossfade`: `crossfadeSeconds|audio_crossfade_seconds`; or an approved ledger decision.
9. Feature `F340-skip-silence`: `audio_skip_silence`; or an approved ledger decision.
10. Feature `F340-keep-music-after-recents`: `audio_keep_on_task_removed`; or an approved ledger decision.
11. Feature `F320-layout-switch`: `SWITCH_PLAYER_LAYOUT`; or an approved ledger decision.
12. Feature `F320-linear-passthrough`: `linear.?passthrough`; or an approved ledger decision.
13. Feature `F311-motion-interpolation`: `motion_interpolation|MotionInterpolation`; or an approved ledger decision.
14. Feature `F300-ambient-modes`: `ambient_ambilight_intensity` AND `ambient_mirror_opacity`; or an approved ledger decision.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest --tests '*PlaybackSession*' --tests '*Scrub*' --tests '*SubtitleSelection*' --tests '*Shuffle*'`
- `python3 tools/test_upstream_release_ports.py`

Manual (device):

- [ ] Scrub slowly across a 60 s keyframe gap in both seek modes: the frame updates under the finger; release lands within 0.1 s.
- [ ] Select each Anime4K mode: the chip and the mpv shader chain match; with mpv.conf shaders the app says so.
- [ ] Play DV P7, a VP9 profile 2 file and enable HDR on a Samsung device: no crash.
- [ ] Crossfade and skip silence: autoplay advances after a skipped silent tail.

## WG-03-player-controls-ui (#271)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F340-reset-speed-longpress`: `resetPlaybackSpeed`; or an approved ledger decision.
4. Feature `F340-playlist-swipe-remove`: `removePlaylistItem`; or an approved ledger decision.
5. Feature `F311-live-player-settings`: `PlayerSettingsPanel`; or an approved ledger decision.
6. Feature `F300-subtitle-gestures`: `SubtitleDrag|subtitle_drag|subtitleReposition`; or an approved ledger decision.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest --tests '*PlayerControls*'`
- `python3 tools/test_quantummpv_custom_features.py`

Manual (device):

- [ ] Long-press speed pill resets to 1.0x.
- [ ] Swipe a playlist row away in audio and video; the current item never disappears.

## WG-07-network-servers (#269)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F340-jellyfin-downloads-watched`: `groupJellyfinSeries` AND `EpisodeDownloadState`; or an approved ledger decision.
4. Feature `F330-ftp-listing`: `ListingFtpClient` OR alternative `FtpListing` with test `FtpListing|MLSD`; or an approved ledger decision.
5. Feature `F330-smb-sftp-stability`: `NetrShareEnum`; or an approved ledger decision.
6. Feature `F330-shoutcast`: `shoutcast`; or an approved ledger decision.
7. Feature `F320-nearby-servers`: `Ssdp` OR alternative `LanDiscoveryPolicy` with test `LanDiscovery|Ssdp`; or an approved ledger decision.
8. Feature `F311-dlna`: `Dlna`; or an approved ledger decision.
9. Feature `F34x-skipdb`: `SkipDb`; or an approved ledger decision.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest --tests '*Ftp*' --tests '*Smb*' --tests '*Jellyfin*' --tests '*Dlna*' --tests '*Syncplay*'`
- `python3 tools/validate_quantummpv_identity.py`

Manual (device):

- [ ] FTP server with bracketed folder names lists correctly; macOS SMB share enumeration works.
- [ ] Jellyfin downloads grouped by series, multi-select delete, per-episode watched toggle updates server.

## WG-06-library-thumbnails (#267)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F340-quickplay-resume-per-section`: `showNothingToResume` AND `matchesSearchTokens`; or an approved ledger decision.
4. Feature `F340-scrollbar`: `scrollbar_drag_label_scale|thumbThickness` AND `lazycolumnscrollbar` in `(libs\.versions\.toml|\.gradle\.kts)$`; or an approved ledger decision.
5. Feature `F340-tab-order`: `bottom_navigation_tab_order`; or an approved ledger decision.
6. Feature `F340-tablet-miniplayer`: `canPlaceMiniPlayerBeside`; or an approved ledger decision.
7. Feature `F340-thumbnail-throttle`: `backgroundParallelism` in `ThumbnailRepository`; or an approved ledger decision.
8. Feature `F330-folder-emblems-counts`: `FolderEmblem`; or an approved ledger decision.
9. Feature `F320-watched-threshold`: `watched_threshold`; or an approved ledger decision.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest --tests '*Folder*' --tests '*Thumbnail*' --tests '*Search*'`

Manual (device):

- [ ] Reorder tabs so Videos is last: first tab is the app's default root after restart.
- [ ] Scrollbar: thin at rest, fat while dragging, letters only while dragging; works with 10k-item library.
- [ ] Tablet: mini player sits beside the navbar; IME open does not move navbar.

## WG-14-security-updates (#264)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F330-beta-update`: `BetaUpdate`; or an approved ledger decision.
4. Feature `F300-securefolder-pin-length`: `PinLengthSelector|SUPPORTED_PIN_LENGTHS` AND `VerifyPinDialog` OR alternative `requiredPinLength|LEGACY_PIN_LENGTH` with test `SecureFolderPreferencesTest`; or an approved ledger decision.
5. Feature `F300-securefolder-settings-screen`: `SecureFolderSettingsScreen|secure_folder_destroy_title|ForgotPinStep` OR alternative `SecureFolderResetProof`; or an approved ledger decision.
6. Feature `F302-update-persistent-downloads`: `UpdateNotifications|UpdateWork` AND `UpdateInstaller` OR alternative `UpdateWorker` AND `UpdatePreflight` with test `UpdateIntegrity|UpdateInstallActivity`; or an approved ledger decision.
7. Feature `F302-crash-monitor`: `CrashMonitor`; or an approved ledger decision.
8. Feature `F300-debug-logs-share-save`: `shareDebugLogsFile|saveDebugLogsToConfigDir`; or an approved ledger decision.
9. Scope gate: CHECKPOINTS.csv holds exactly the plan's 62 scopes and 163 checkpoints, each with the right PR, no duplicate or fabricated ids and a valid tracker.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest --tests '*UpdateIntegrity*' --tests '*SecureFolder*'`

Manual (device):

- [ ] Updater still verifies package, version, signer and ABI before install.

## WG-12-tv-remote (#272 + G2 (gated))

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F311-tv-file-picker`: `DocumentsProvider`; or an approved ledger decision.
4. Feature `F300-remote-pairing`: `PairingServer|RemotePairing`; or an approved ledger decision.

Commands (CI):

- `python3 tools/check_android_security.py`
- `./gradlew :app:testStandardDebugUnitTest --tests '*Tv*' --tests '*Remote*'`

Manual (device):

- [ ] Pairing listener is opt-in, LAN-only, rate-limited; verified with a port scan from another host while disabled.

## WG-10-theme-ui-kit (#274)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F300-liquid-glass`: `LiquidGlass`; or an approved ledger decision.
4. Feature `F300-animated-backgrounds`: `path:/ui/background/`; or an approved ledger decision.
5. Feature `F300-icon-builder`: `LauncherIconManager`; or an approved ledger decision.
6. Feature `F300-m3-expressive`: `AppToast|Sonner`; or an approved ledger decision.

Commands (CI):

- `python3 tools/test_quantummpv_custom_features.py`

Manual (device):

- [ ] Surface-style picker still offers only Classic and Clear Glass.
- [ ] Liquid Glass (if built) is player-only, off by default, and falls back below Android 12.

## WG-09-settings-prefs (distributed)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.
3. Feature `F340-playback-notification-prefs`: `PlaybackNotificationPreferencesScreen|playback_notification_mode`; or an approved ledger decision.
4. Feature `F330-predictive-back-styles`: `BackAnimationStyle|back_animation`; or an approved ledger decision.
5. Feature `F302-settings-restore-guard`: `SettingsRestoreGuard` OR alternative `SettingsRestorePlanner` with test `SettingsRestorePlanner`; or an approved ledger decision.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest --tests '*Preferences*'`

Manual (device):

- [ ] Every new preference key has a default, a settings row, a string, and is in backup/restore.

## WG-15-ai-misc (R3)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.

Commands (CI):

- `./gradlew :app:testStandardDebugUnitTest`

Manual (device):

- [ ] Custom AI endpoint still HTTPS-only with redacted logs.

## WG-16-resources-i18n (R2)

Auto:

1. Parity gate: no file of this group is in a pending class (clean-patch, clean-needs-other-group, new-file-copy, new-file-needs-other-group, adapt-small, adapt-large, architectural, needs-other-group, binary-review, decision) when `files --target HEAD` runs.
2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.

Commands (CI):

- `./gradlew :app:lintStandardDebug`
- `python3 tools/upstream_sync.py files --target HEAD`

Manual (device):

- [ ] No 'mpvRx' string visible in any locale.
