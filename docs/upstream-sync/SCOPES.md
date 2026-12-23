# Original audit scopes and checkpoints

Source: QuantumMPV-Full-Remaining-Plan (22 December 2026), scope index and PR cards. Ledger `docs/upstream-sync/scopes/CHECKPOINTS.csv` is extracted from it. Gate: **PASS**, 62/62 scopes, 163/163 checkpoints. The gate compares the ledger with the plan's own structure (each scope with its PR and checkpoint count, 62 scopes and 163 checkpoints in total) and rejects missing, duplicate and fabricated ids, wrong PR, wrong scope prefix, unknown trackers and empty fields. Every checkpoint maps to a feature, work group or ledger id in the tracker.

Statuses are evidence classes, not completion. The tool marks no checkpoint done; the acceptance gates in ACCEPTANCE.md and the device checks decide that.

| Status | Checkpoints | Meaning |
|---|---|---|
| draft-touches | 59 | the owning draft changes files of the tracker's work group; nothing names the checkpoint |
| draft-named | 32 | a commit or PR body of the owning draft names the scope; unverified |
| feature-on-master | 20 | the tracker feature exists on master (probes, or alternative plus tests); checkpoint-level behavior is not verified |
| open | 20 | no evidence on master or the owning draft |
| merged-recheck | 12 | owning PR (#263) merged and the scope is named on master; recheck against its acceptance gate and the two confirmed defects |
| feature-in-draft | 10 | the tracker feature is in a better state on the owning draft head than on master; checkpoint-level behavior is not verified |
| superseded-target | 3 | the v3.4.0 target replaces what the plan specifies |
| gated | 3 | needs an approved ledger decision or security review first |
| no-draft | 3 | the plan's owning PR does not exist yet (PR-11) |
| decided-conditional | 1 | approved decision with a condition (see evidence) |

## By owning PR

| Plan PR | Draft | Checkpoints | Statuses |
|---|---|---|---|
| PR-01 | #263 | 12 | merged-recheck 12 |
| PR-02 | #264 | 9 | draft-named 6, feature-in-draft 2, feature-on-master 1 |
| PR-03 | #265 | 12 | draft-named 6, draft-touches 3, superseded-target 3 |
| PR-04 | #266 | 10 | draft-named 2, draft-touches 4, feature-in-draft 3, feature-on-master 1 |
| PR-05 | #267 | 18 | draft-named 3, draft-touches 13, feature-on-master 1, open 1 |
| PR-06 | #268 | 10 | draft-named 2, draft-touches 3, open 5 |
| PR-07 | #269 | 14 | draft-named 6, draft-touches 3, feature-on-master 4, open 1 |
| PR-08 | #270 | 13 | draft-named 3, draft-touches 5, feature-on-master 2, open 3 |
| PR-09 | #271 | 17 | draft-touches 8, feature-in-draft 3, feature-on-master 3, open 3 |
| PR-10 | #272 | 8 | draft-named 2, feature-on-master 2, gated 2, open 2 |
| PR-11 | none | 3 | no-draft 3 |
| PR-12 | #273 | 6 | draft-touches 3, feature-on-master 3 |
| PR-13 | #274 | 11 | decided-conditional 1, draft-touches 8, open 2 |
| PR-14 | #275 | 8 | draft-named 2, draft-touches 2, feature-in-draft 2, open 2 |
| PR-15 | #276 | 12 | draft-touches 7, feature-on-master 3, gated 1, open 1 |

## By scope

| Scope | PR | Checkpoints | Trackers | Statuses |
|---|---|---|---|---|
| S01 | PR-01 | 3 | WG-11-ytdlp-torrent-flavors | merged-recheck 3 |
| S02 | PR-01 | 3 | WG-11-ytdlp-torrent-flavors | merged-recheck 3 |
| S03 | PR-01 | 3 | WG-07-network-servers | merged-recheck 3 |
| S04 | PR-02 | 3 | WG-07-network-servers | draft-named 3 |
| S05 | PR-02 | 3 | F300-securefolder-settings-screen, WG-14-security-updates | draft-named 2, feature-on-master 1 |
| S06 | PR-02 | 3 | F302-update-persistent-downloads, WG-14-security-updates | draft-named 1, feature-in-draft 2 |
| S07 | PR-05 | 3 | WG-06-library-thumbnails | draft-named 3 |
| S08 | PR-05 | 3 | WG-06-library-thumbnails, WG-13-media-tools | draft-touches 3 |
| S09 | PR-03 | 3 | WG-02-player-core | draft-named 3 |
| S10 | PR-06 | 2 | WG-02-player-core, WG-03-player-controls-ui | draft-named 2 |
| S11 | PR-06 | 3 | WG-02-player-core, WG-04-music-lyrics | draft-touches 1, open 2 |
| S12 | PR-03 | 3 | F340-mpvlib-1.1.11.1 | superseded-target 3 |
| S13 | PR-07 | 3 | F330-smb-sftp-stability, WG-07-network-servers | draft-named 3 |
| S14 | PR-04 | 3 | F330-visualizer-voice | feature-in-draft 3 |
| S15 | PR-01 | 3 | WG-07-network-servers | merged-recheck 3 |
| S16 | PR-04 | 3 | F300-ambient-modes, F311-motion-interpolation, WG-02-player-core | draft-named 2, feature-on-master 1 |
| S17 | PR-03 | 3 | WG-02-player-core | draft-touches 3 |
| S18 | PR-09 | 3 | WG-03-player-controls-ui | draft-touches 3 |
| S19 | PR-09 | 3 | WG-03-player-controls-ui | draft-touches 3 |
| S20 | PR-09 | 2 | F311-live-player-settings | feature-on-master 2 |
| S21 | PR-09 | 3 | F300-subtitle-gestures, WG-03-player-controls-ui | draft-touches 2, feature-on-master 1 |
| S22 | PR-09 | 3 | WG-13-media-tools | open 3 |
| S23 | PR-09 | 3 | F300-snapshots | feature-in-draft 3 |
| S24 | PR-04 | 2 | WG-02-player-core | draft-touches 2 |
| S25 | PR-04 | 2 | WG-02-player-core | draft-touches 2 |
| S26 | PR-06 | 3 | F320-sleep-timer-end-of-song, WG-04-music-lyrics | open 3 |
| S27 | PR-06 | 2 | WG-02-player-core | draft-touches 2 |
| S28 | PR-08 | 3 | F340-lyrics-ttml-gaps, WG-04-music-lyrics | draft-named 3 |
| S29 | PR-08 | 2 | F311-lyrics-editor-floating | feature-on-master 2 |
| S30 | PR-08 | 3 | WG-04-music-lyrics | draft-touches 3 |
| S31 | PR-05 | 3 | F320-watched-threshold, WG-06-library-thumbnails | draft-touches 2, feature-on-master 1 |
| S32 | PR-05 | 3 | WG-06-library-thumbnails | draft-touches 3 |
| S33 | PR-05 | 3 | WG-06-library-thumbnails | draft-touches 3 |
| S34 | PR-05 | 3 | F340-thumbnail-throttle, WG-06-library-thumbnails | draft-touches 2, open 1 |
| S35 | PR-10 | 2 | WG-13-media-tools | open 2 |
| S36 | PR-10 | 2 | F311-format-badges-mediainfo | feature-on-master 2 |
| S37 | PR-07 | 3 | WG-07-network-servers | draft-named 3 |
| S38 | PR-07 | 2 | F320-nearby-servers | feature-on-master 2 |
| S39 | PR-07 | 2 | F330-smb-sftp-stability, WG-07-network-servers | draft-touches 1, open 1 |
| S40 | PR-07 | 2 | F330-ftp-listing | feature-on-master 2 |
| S41 | PR-07 | 2 | WG-07-network-servers | draft-touches 2 |
| S42 | PR-10 | 2 | WG-12-tv-remote | draft-named 2 |
| S43 | PR-10 | 2 | F311-tv-file-picker | gated 2 |
| S44 | PR-11 | 3 | F300-remote-pairing | no-draft 3 |
| S45 | PR-08 | 3 | F340-jellyfin-downloads-watched, WG-07-network-servers | open 3 |
| S46 | PR-08 | 2 | WG-04-music-lyrics | draft-touches 2 |
| S47 | PR-12 | 3 | WG-11-ytdlp-torrent-flavors | draft-touches 3 |
| S48 | PR-12 | 3 | F311-torrent-downloads | feature-on-master 3 |
| S49 | PR-13 | 3 | F330-predictive-back-styles, WG-10-theme-ui-kit | draft-touches 2, open 1 |
| S50 | PR-13 | 3 | F300-animated-backgrounds, WG-10-theme-ui-kit | draft-touches 2, open 1 |
| S51 | PR-13 | 2 | F300-icon-builder, WG-10-theme-ui-kit | decided-conditional 1, draft-touches 1 |
| S52 | PR-13 | 3 | WG-10-theme-ui-kit | draft-touches 3 |
| S53 | PR-14 | 2 | WG-02-player-core | draft-touches 2 |
| S54 | PR-14 | 2 | F302-settings-restore-guard | feature-in-draft 2 |
| S55 | PR-14 | 2 | F340-screenshot-sdr-editor-crashes, WG-13-media-tools | draft-named 2 |
| S56 | PR-14 | 2 | F300-debug-logs-share-save, F302-crash-monitor | open 2 |
| S57 | PR-15 | 3 | F311-flavors-sideload-play, WG-17-build-deps | draft-touches 2, gated 1 |
| S58 | PR-15 | 2 | F300-profile-hub, WG-16-resources-i18n | feature-on-master 1, open 1 |
| S59 | PR-15 | 2 | F34x-skipdb | feature-on-master 2 |
| S60 | PR-15 | 3 | WG-10-theme-ui-kit | draft-touches 3 |
| S61 | PR-03 | 3 | WG-02-player-core | draft-named 3 |
| S62 | PR-15 | 2 | WG-15-ai-misc | draft-touches 2 |

Per-checkpoint evidence: `data/checkpoints.csv`. Scope ids named in commit subjects or PR bodies: S01, S02, S03, S04, S05, S06, S07, S09, S10, S12, S13, S15, S16, S23, S28, S37, S42, S48, S55, S61. Draft PRs carry 102 commits titled `PR-NN:`.
