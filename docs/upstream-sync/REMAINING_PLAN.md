# Remaining implementation plan to mpvRx v3.4.0

Generated from `data/` by `tools/upstream_sync.py report`. Plan only: nothing here changes a draft PR, and adding work to a draft happens only after you approve it.

## Reading the numbers

- Git's merge base `a83c34932` is the right ancestor: no upstream release after `v2.2.2` is an ancestor of master, because every later sync was a selective port (docs/UPSTREAM_SYNC.md). A merge would still conflict almost everywhere, so the tool compares final states: upstream paths and the `app.gyrolet.mpvrx` package map onto `com.quantummpv.app`, then each file is 3-way merged (base v2.2.2, ours master, theirs v3.4.0) with `git merge-file`.
- Reverted pairs and commits whose files no longer exist in v3.4.0 are obsolete and never planned. A commit rewritten later in upstream is `modified-later`; the plan ports the final file, not the commit.
- Nothing is compiled. `clean` means no textual conflict and no unresolved import or `R.*` reference. Bundle manifests record textual applicability (`git apply --check`) separately from build compatibility, which is always `not-verified` here.

## Totals

| Class | Files |
|---|---|
| clean-patch (3-way merge is clean; patch bundle available) | 86 |
| clean-needs-other-group (clean merge, but imports or resources from another group) | 9 |
| new-file-copy (file does not exist in QuantumMPV; package-normalized copy) | 425 |
| new-file-needs-other-group (new file that depends on another group's files) | 84 |
| adapt-small (conflict with at most 2 hunks and at most 60 changed lines) | 133 |
| adapt-large (conflict with at most 8 hunks and at most 400 changed lines) | 194 |
| architectural (unresolved symbols or a large conflict; QuantumMPV's design differs) | 197 |
| binary-review (binary (native library, archive); needs provenance review) | 5 |
| decision (upstream deleted it or QuantumMPV removed it; no approved ledger decision yet) | 104 |
| decided-keep (approved ledger decision: keep QuantumMPV's version) | 6 |
| done | 233 |
| excluded | 276 |
| qmpv-only | 445 |

## Consolidated sequence

The first plan proposed 10 new PRs. This one puts work into the 10 existing drafts that already own the same subject, adds 3 new PRs (R1, R2, R3) and holds 2 behind decisions. Plan validation: passes (no PR combines two high-risk categories; every group has a destination; every host is a parity PR).

| Group | Destination | High-risk category | Pending files | Lines | Host files touched | Why |
|---|---|---|---|---|---|---|
| WG-01-native-mpvlib | R1 | native | 5 | 8 | - | - |
| WG-17-build-deps | R1 | - | 8 | 2367 | - | - |
| WG-11-ytdlp-torrent-flavors | #273 + G1 (gated) | binaries | 47 | 6390 | 1 | only the torrent staging part; flavors and bundled Python stay gated |
| WG-08-database-snapshots-stats | #271 | migration | 57 | 18024 | 2 | PR-09 already adds the snapshot table and its migration; keep all Room changes in it |
| WG-05-visualizer | #266 | - | 34 | 2856 | 6 | PR-04 owns visualizer input, trackball rotation and voice-band tracking |
| WG-04-music-lyrics | #270 | - | 77 | 24615 | 1 | PR-08 owns lyrics timing, parsing and provider policy |
| WG-13-media-tools | distributed | - | 224 | 12172 | - | split by audit scope: S22 clip export to #271, S35/S36 image previews and Media Info to #272, S55 editor to #275 |
| WG-02-player-core | #265 | - | 186 | 62660 | 0 | PR-03 owns playback lifecycle, queue and native-event ordering |
| WG-03-player-controls-ui | #271 | - | 96 | 36721 | 2 | the audit assigns 11 of its 12 checkpoints (gestures, layout, live settings, subtitles) to PR-09 |
| WG-07-network-servers | #269 | - | 78 | 22979 | 2 | PR-07 owns SMB, LAN discovery and Xtream streaming |
| WG-06-library-thumbnails | #267 | - | 143 | 36547 | 6 | PR-05 owns folder identity, metadata batching and file operations |
| WG-14-security-updates | #264 | security | 24 | 7251 | 7 | PR-02 is the reference design for Secure Folder and the update flow; crash and debug-log files go to #275 |
| WG-12-tv-remote | #272 + G2 (gated) | ipc-listener | 14 | 3406 | 0 | only the D-pad and settings focus part; pairing listener and documents provider stay gated |
| WG-10-theme-ui-kit | #274 | - | 72 | 15349 | 1 | the audit assigns 10 of its 13 checkpoints (navigation, themes, shared components) to PR-13; it is imported by other groups, so #274 merges before them |
| WG-09-settings-prefs | distributed | - | 97 | 32821 | - | preference keys travel with the feature that reads them |
| WG-15-ai-misc | R3 | - | 46 | 8991 | - | utility hub imported by eight groups; lives in R3. #276 keeps S57-S62 (distribution, profile, AI check, SkipDB, Compose performance) |
| WG-16-resources-i18n | R2 | - | 29 | 416 | - | - |

| Group | Audit checkpoint owners | Host |
|---|---|---|
| WG-01-native-mpvlib | #265 3 | R1 |
| WG-17-build-deps | #276 2 | R1 |
| WG-11-ytdlp-torrent-flavors | #263 6, #273 6, #276 1 | #273 + G1 (gated) |
| WG-08-database-snapshots-stats | #271 3, #276 1 | #271 |
| WG-05-visualizer | #266 3 | #266 |
| WG-04-music-lyrics | #270 10, #268 5 | #270 |
| WG-13-media-tools | #272 4, #271 3, #275 2, #267 1 | distributed |
| WG-02-player-core | #265 9, #266 7, #268 4, #275 2 | #265 |
| WG-03-player-controls-ui | #271 11, #268 1 | #271 |
| WG-07-network-servers | #269 14, #263 6, #264 3, #270 3, #276 2 | #269 |
| WG-06-library-thumbnails | #267 17 | #267 |
| WG-14-security-updates | #264 6, #275 2 | #264 |
| WG-12-tv-remote | #272 4, PR-11 3 | #272 + G2 (gated) |
| WG-10-theme-ui-kit | #274 10, #276 3 | #274 |
| WG-09-settings-prefs | #275 2, #274 1 | distributed |
| WG-15-ai-misc | #276 2 | R3 |
| WG-16-resources-i18n | #276 1 | R2 |

Host cross-check against the audit ledger: every host owns at least one checkpoint of its group.

`Host files touched` is how many pending files of the group the host draft already changes; 0 means the host is chosen by subject (its commits are QuantumMPV-original policy code), not by file overlap. Feature-level overrides: `F300-ambient-modes` to #265, `F300-debug-logs-share-save` to #275, `F300-snapshots` to #271, `F300-subtitle-gestures` to #271, `F300-watch-stats` to #271, `F302-crash-monitor` to #275, `F302-settings-restore-guard` to #275, `F330-ftp-listing` to #269, `F330-predictive-back-styles` to #274, `F330-smb-sftp-stability` to #269, `F340-jellyfin-downloads-watched` to #269, `F340-screenshot-sdr-editor-crashes` to #275, `F340-song-metadata-autofill` to #270, `F34x-skipdb` to #276.

### New PRs

- **R1** (WG-01, WG-17, 13 pending files): mpvlib 1.1.11.1 and catalog entries. The native pin touches every build, so it stays alone and goes first. #265 and #271-#276 carry a v1.1.9 repin; they drop it on rebase.
- **R2** (WG-16, 29 pending files): Strings for every locale from the keyed merge, plus upstream's stats, background and media-widget resources. Features reference R.string ids that only this PR adds (18+ pending files), so it lands before them. Launcher and splash art, icon-builder strings and donation strings stay out (D003). Lint needed two exceptions (ImpliedQuantity on one plural, UseAppTint for RemoteViews layouts); MissingTranslation is disabled in this repo. Left with their owners: player_layout.xml (#265, with its view ids), the roboto_flex font files (decision), ic_seerr_logo.xml and themes.xml (D011 and D010, proposed keep). It also carries S58.2's Ukrainian resources, which the audit assigns to #276; #276 keeps the profile work.
- **R3** (WG-15, 46 pending files): Shared helpers other groups import: Anime4KManager and SortUtils fixes, FileSystemItem.isHidden, DeviceFormFactor (PiP support), SystemBarsCompat, AppUiScale, BackgroundPriority, DevicePerformance (initialised in App.onCreate, lazy detection), BitmapMemoryCache (trimmed from App.onTrimMemory), PermissionRecovery, GoogleFontsRepository and its DI entry. ui/tv/TvLayout.kt holds only isTelevision() and TvSafeArea, which ends the WG-10/WG-12 import cycle; #272 adds the rest of upstream's file. Left with their owners: VulkanCapabilities (it relaxes the Vulkan requirement for FongMi builds, a behavior change that goes with #265), Log.kt and PermissionUtils (#275: Timber and AppLogging), ZipArchiveMedia and the MotionInterpolation move (#265), RecentlyPlayedOps and its repository (#267, #271: artworkUrl column, hidden-folder scanner), the Jellyfin, Seerr, Navidrome, Network and Audiobookshelf repositories and models (#269), MediaFileRepository (#267), the AI clients (#276), MainActivity and App.kt, and the DI modules (each registers its own feature's classes). SafeClipboard stays as on master, which is ahead of upstream.

### Drafts outside the group plan

- **#268**: PR-06 (S10.1 chapter seeks keyed to the playback generation, S10.2 bookmark identity and CRUD, S27.1 equalizer persistence). It hosts no work group, so the group plan never placed it. Order: the audit makes PR-06 require PR-03, so #268 lands after #265 and before #270, #274, #275 and #276 (and so before #271). #265 therefore cannot call #268's classes. #268 rebases onto #265's port of PlayerViewModel and PlayerControls and replaces upstream's inline pending-chapter state with ChapterSeekPolicy; #271 ports upstream's bookmark UI against PlaybackBookmarkRepository, not the DAO. It merges cleanly into R3 and pairwise with #266, #271 and #276. Equalizer decision (D014, proposed): #268 keeps its 5-band model but renames its keys from audio_equalizer_* to audio_eq5_* before it merges, because upstream stores 7 float bands under audio_equalizer_bands (plus mode, AutoEQ and tone keys) and the same key with a different shape would silently reset on read. Nothing is migrated at that point: master has never stored these keys. When upstream's equalizer block is ported after #268, it keeps upstream's keys and retires the 5-band codec, with a one-time read of audio_eq5_bands, interpolation to 7 bands, a write to audio_equalizer_bands and deletion of the old key. Its other five checkpoints (S11.x, S26.x, S27.2) have no code in the draft and stay with #270 and #265.

### Gated (no PR until decided)

- **G1** (WG-11): needs owner decision on Play/sideload flavors and a provenance record for libpython .so files and the Python zip. Features: `F311-flavors-sideload-play`, `F300-ytdlp-python`
- **G2** (WG-12): needs security review of the pairing listener (S44.1, the audit's PR-11 `parity/combined-11`, opened only after #272 merges) and of any exported documents provider (S43.2; the private picker comes first). Features: `F311-tv-file-picker`, `F300-remote-pairing`

### Merge order

1. R1
2. R2
3. R3
4. #264
5. #265
6. #266
7. #268
8. #269
9. **one integration train**: #267, #270, #271, #274 (they import each other, so no single-PR order compiles; land them on one integration branch or first move the shared symbols into the earliest PR)
10. #272
11. #273
12. #275
13. #276

Constraints: new PRs first, in id order (every draft carries a v1.1.9 repin that conflicts with R1; strings and shared utilities are imported by most features); the owner of the shared commits before the PRs that repeat them; plus the audit's own prerequisite table and 6 hard import edges (3+ files; 1-2 file edges are soft and are fixed by moving the symbol), for example: #271 needs #274 (WG-03 imports WG-10, 8 files); #271 needs #270 (WG-03 imports WG-04, 5 files); #267 needs #265 (WG-06 imports WG-02, 4 files); #267 needs #274 (WG-06 imports WG-10, 4 files); #270 needs #265 (WG-04 imports WG-02, 3 files); #270 needs #274 (WG-04 imports WG-10, 3 files).

Cycle breakers (move the imported symbols, then the train shrinks): WG-03 importing WG-04 (5 files) leaves a longest train of 3; WG-04 importing WG-10 (3 files) leaves a longest train of 3; WG-06 importing WG-10 (4 files) leaves a longest train of 3.

## Existing draft PRs

| PR | State | Commits | Unique | Shared | Files | Room v | Migrations | Subset of | Closer | Farther | Own-design files |
|---|---|---|---|---|---|---|---|---|---|---|---|
| #264 | unknown | 11 | 11 | 0 | 52 | 28 | - | - | 0 | 0 | 27 |
| #265 | blocked | 0 | 0 | 0 | 0 | 28 | - | #264, #266, #267, #268, #269, #270, #271, #272, #273, #274, #275, #276 | 0 | 0 | 0 |
| #266 | behind | 9 | 9 | 0 | 28 | 27 | - | - | 0 | 13 | 12 |
| #267 | behind | 8 | 8 | 0 | 21 | 27 | - | - | 1 | 8 | 11 |
| #268 | behind | 5 | 5 | 0 | 11 | 27 | - | - | 0 | 2 | 8 |
| #269 | behind | 11 | 11 | 0 | 19 | 27 | - | - | 0 | 3 | 14 |
| #270 | behind | 6 | 6 | 0 | 8 | 27 | - | - | 0 | 1 | 7 |
| #271 | dirty | 15 | 10 | 5 | 38 | 28 | 27->28 | - | 0 | 2 | 23 |
| #272 | dirty | 13 | 8 | 5 | 23 | 27 | - | - | 0 | 0 | 14 |
| #273 | dirty | 9 | 4 | 5 | 21 | 27 | - | - | 0 | 0 | 11 |
| #274 | dirty | 7 | 2 | 5 | 20 | 27 | - | - | 0 | 0 | 11 |
| #275 | dirty | 11 | 6 | 5 | 31 | 27 | - | - | 0 | 4 | 15 |
| #276 | dirty | 9 | 4 | 5 | 28 | 27 | - | - | 0 | 4 | 15 |

These drafts are QuantumMPV-original designs, not ports; `closes` is 0 for every PR. `Farther` is expected when a PR adds QuantumMPV-only logic to a file upstream also changed. Files master changed after a PR forked are `stale-base` and not compared.

### Redundancy and duplicates

- PRs with no commit of their own: #265. PRs whose files are all inside another PR's files: #265 in #264, #266, #267, #268, #269, #270, #271, #272, #273, #274, #275, #276.
- 5 commits are identical (same patch-id) in #271, #272, #273, #274, #275, #276: "PR-03: decouple autoplay queue and serialize native events"; "PR-03: extract player orientation policy"; "PR-03: extract player orientation policy with tests"; "PR-03: repin mpvlib v1.1.9 and enable player predictive ba"; "PR-03: wire predictive back and TV focus in player sheets". Merging the owner (#271) first lets the others drop them on rebase; never cherry-pick them twice. None of the PRs is redundant, but #272, #273, #274, #275, #276 each carry 5 commits that exist only to stack on #271.
- Open Dependabot Gradle PRs own routine bumps, so R1 must not duplicate them: #260 build(deps): bump gradle-wrapper from 9.8.2 to 9.9.4; #259 build(deps): bump the kotlin-toolchain group across 1 direct; #251 build(deps): bump io.netty:netty-codec from 4.2.19.Final to ; #249 build(deps): bump ch.qos.logback:logback-core from 1.6.6 to ; #246 build(deps): bump com.squareup.wire:wire-runtime from 6.4.5 .

### Migration ordering

Master is at Room schema 28 (`MIGRATION_27_28`, `28.json`, from #263). #271 declares 27->28 and schema 28, which collides with master: renumber to 29.
 All snapshot and watch-statistics tables go into #271's migration, so one PR owns every schema change until schema 29. Upstream's number (35) is not a target. Restore and backup PRs (#275) must read schema numbers from the Room version at runtime, not hard-code one.

### Cross-group dependencies

| Group needs | Group providing | Files |
|---|---|---|
| WG-04 | WG-15 | 14 |
| WG-02 | WG-15 | 11 |
| WG-09 | WG-10 | 11 |
| WG-03 | WG-02 | 8 |
| WG-03 | WG-10 | 8 |
| WG-06 | WG-15 | 7 |
| WG-13 | WG-15 | 5 |
| WG-03 | WG-04 | 5 |
| WG-03 | WG-15 | 5 |
| WG-11 | WG-15 | 5 |
| WG-06 | WG-02 | 4 |
| WG-06 | WG-10 | 4 |
| WG-04 | WG-02 | 3 |
| WG-14 | WG-15 | 3 |

## Decisions

104 files have no approved ledger decision and count as pending. `data/decision_proposals.csv` lists a proposal for each (`keep` when the file is still referenced in master or QuantumMPV edited it; `port` = accept the upstream deletion when nothing references it). Proposals are evidence, not approvals; record yours with `python3 tools/upstream_sync.py decide --match <regex> --decision keep|port|exclude|adapt --status approved --by NAME --reason ... --source ...`.

| Group | Unresolved decision files |
|---|---|
| WG-01-native-mpvlib | 4 |
| WG-02-player-core | 70 |
| WG-03-player-controls-ui | 8 |
| WG-06-library-thumbnails | 6 |
| WG-07-network-servers | 1 |
| WG-09-settings-prefs | 4 |
| WG-10-theme-ui-kit | 1 |
| WG-11-ytdlp-torrent-flavors | 8 |
| WG-16-resources-i18n | 2 |

Ledger:

| Id | Match | Decision | Status | Source |
|---|---|---|---|---|
| D001 | `^app/src/main/baseline-prof\.txt$` | keep | approved | docs/UPSTREAM_SYNC_INVENTORY.md#where-upstream-removed-something-quantummpv-keeps |
| D002 | `feature:F330-beta-update` | keep | approved | docs/UPSTREAM_SYNC_INVENTORY.md#where-upstream-removed-something-quantummpv-keeps |
| D003 | `feature:F300-icon-builder` | exclude | approved | docs/upstream-sync-audit-2026-11.md#owner-decisions-november-2026 |
| D004 | `feature:F300-liquid-glass` | adapt | approved | docs/upstream-sync-audit-2026-11.md#owner-decisions-november-2026 |
| D005 | `feature:F300-animated-backgrounds` | exclude | proposed | docs/upstream-sync-audit-2026-11.md (comparison matrix) |
| D006 | `feature:F300-securefolder-pin-length` | keep | proposed | PR #264 body; tools/upstream_sync.py features (alt probe) |
| D007 | `^app/src/main/cpp/third_party/quickjs/(quickjs\.c|cutils\.h|quickjs\.h|quickjs-opcode\.h)$` | keep | approved | docs/upstream-sync/REMAINING_PLAN.md#r1; git diff HEAD refs/upstream-tags/v3.4.0 -- app/src/main/cpp/third_party/quickjs |
| D008 | `^app/src/main/jniLibs/(arm64-v8a|armeabi-v7a|x86|x86_64)/libpython\.so$` | keep | proposed | docs/upstream-sync/REMAINING_PLAN.md#gated-no-pr-until-decided |
| D009 | `^gradle\.properties$` | keep | approved | gradle.properties; refs/upstream-tags/v3.4.0:gradle.properties |
| D010 | `^app/src/main/res/values/themes\.xml$` | keep | proposed | app/build.gradle.kts:331; refs/upstream-tags/v3.4.0:app/src/main/res/values/themes.xml |
| D011 | `^app/src/main/res/drawable/ic_seerr_logo\.xml$` | keep | proposed | app/src/main/java/com/quantummpv/app/ui/preferences/MediaServersPreferencesScreen.kt:478 |
| D012 | `^app/src/main/res/(layout/media_player_pill_widget|drawable/media_widget_[a-z_]+|values/media_widget)\.xml$` | keep | proposed | app/src/main/res/values/media_widget.xml |
| D013 | `^app/src/main/res/values[^/]*/stats\.xml$` | keep | proposed | app/src/main/res/values/stats.xml |
| D014 | `^app/src/main/java/com/quantummpv/app/preferences/AudioPreferences\.kt$` | adapt | proposed | docs/upstream-sync/REMAINING_PLAN.md#drafts-outside-the-group-plan |

## Dependencies, native libraries, migrations

- Version-catalog entries that changed upstream since the ancestor: 81 (15 absent from master, 29 different, 37 already equal). Details: `data/signals.json`.
- Absent from master (15): `androidx-media3-exoplayer-core`, `androidx-media3-exoplayer-hls`, `androidx-media3-ui`, `androidx-work-runtime`, `androidxMaterial3`, `haze`, `haze-blur`, `ktlintCli`, `lazyColumnScrollbar`, `mediainfo-lib`, `mpvlib`, `mpvlib-fongmi`, `mpvlib-no-vulkan`, `mpvlib-standard`, `workManager`. Take only what a ported feature imports.
- Native: master `v1.1.11.1`, upstream `1.1.11.1`. Update `native-artifacts.json` (sha256, source, mpv/ffmpeg revisions) and run `tools/verify_native_artifacts.py --download`; QuantumMPV does not resolve mpvlib through Gradle.
- Room tables upstream has and master lacks: frame_captures, snapshot_folders.
- Manifest items added upstream and absent in master: activity: .ClassicLauncher, .ClassicMainActivity, .IconAmberBlack, .IconAmberWhite, .IconAzureBlack, .IconAzureClassic; activity-alias: .ClassicLauncher, .IconAmberBlack, .IconAmberWhite, .IconAzureBlack, .IconAzureClassic, .IconAzureGradient; provider: .presentation.crash.CrashReportProvider, .ui.tv.TvDocumentsProvider, androidx.startup.InitializationProvider; receiver: .ui.player.MediaPlayerPillWidget, .ui.player.MediaPlayerWidget, .ui.preferences.LauncherIconRepairReceiver; uses-feature: android.hardware.wifi; uses-permission: android.permission.CHANGE_WIFI_MULTICAST_STATE, android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION, android.permission.VIBRATE. Each is security-reviewed before it is copied.

## Cross-cutting upstream changes with no match in master

Flags are heuristics from subjects and paths (`commits.csv`); they only prioritise review.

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

...and 13 more in `data/commits.csv`.

**Native library or cpp** (2 commits)

| Commit | Release | Subject |
|---|---|---|
| `50cf4a1c0` | v3.0.0 | Exclude yt-dlp and libtorrent payloads from the Play Store build |
| `a2e7757b0` | v3.0.0 | Wire the yt-dlp source set and Play payload exclusion into the build |

## Preserved on purpose

- Branding, application id, launcher icon and `QuantumMPV-` APK naming (exclusions `launcher-identity`, `upstream-ci-release`). `protected` paths (manifest, `app/build.gradle.kts`, updater, Jellyfin client, network security config, workflows, README, CHANGELOG, `native-artifacts.*`) are never put in a patch bundle.
- Security work: #263 (merged), #264 and the S01-S16 findings. A port touching `UpdateManager`, `JellyfinClient`, `MediaServerPreferences` or the network security config needs a human diff review.
- QuantumMPV-only features are `qmpv-only` and never overwritten; the merge keeps master's side wherever both changed the same lines.
