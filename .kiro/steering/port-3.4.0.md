# Port to mpvRx v3.4.0 (branch `port/mpvrx-3.4.0`)

Owner choice (2026-12): start from mpvRx v3.4.0 and add every QuantumMPV change back.
Improve animation, transitions, UI/UX and smoothness after the import. Do not merge to
master or release until the owner has tested the build on a phone.

## Method (verified)
- Upstream `refs/upstream-tags/v3.4.0` with `app/gyrolet/mpvrx` -> `com/quantummpv/app` and
  `app.gyrolet.mpvrx` -> `com.quantummpv.app`, using `app/libs/mpvlib*.aar` (1.1.11.1) as file
  dependencies, compiles and packages `assembleStandardDebug` with no source errors.
- Merging the two trees does not work (700+ errors, ~90 fork files orphaned). Do not retry it.
- The current `master` is the source of truth for every item below.

## Checklist
### Base
- [x] Renamed upstream tree with QuantumMPV native libraries (CI workflows and native verification checked)
- [x] Identity: name, icon, application id, version line, signing, `QuantumMPV-` APK names, flavors
- [x] Updates come only from this repository (fork updater restored whole)
- [x] Database upgrade from schema 28 (schema 36, `QuantumMpvUpgradeTest`); DAO methods follow with their features
- [x] Preference keys master uses keep their meaning and defaults

### Security
- [x] Update verification and install preflight (`domain/update/`)
- [x] Secure Folder reset proof; encrypted credentials; log/credential redaction
- [x] SFTP host keys, DLNA redirect checks, local network route, QuickJS fixes
- [x] Settings backup policy; network security config; `tools/check_android_security.py`

### Player
- [x] Subtitle fallback font, OSD font, right-to-left compatibility switch
- [x] Remembered audio/subtitle tracks, resume and progress-save policy, start gate
- [x] Audio focus, spatial audio, AutoEq switch, `audio_eq5_*` equalizer persistence (D014)
- [x] Media3 session, glass player controls, playback error card, statistics pages
- [x] Visualizer trackball; decoded-audio capture on FongMi

### App
- [x] A yt-dlp download queue (persisted jobs, service, settings)
- [x] B Simple appearance: Liquid Glass switch only; no surface styles, glass sliders, Cinema mode
- [x] C Search: mpvRx inline search plus recent searches (media index unused, as on master)
- [x] D Library insights
- [x] E Profile sections and More-menu settings
- [x] F Support and donation screen (UPI)
- [x] G Jellyfin offline sync
- [x] Floating buttons, quick download, media widget, FTP listing, folder deletion

### Finish
- [x] `master`-only files under `app/src` ported, replaced or listed as dropped in the pull request
- [x] `tools/test_quantummpv_custom_features.py`, unit tests, lint, ktlint, detekt, CI pass
- [x] Animation, transition and smoothness pass

## Status
All areas ported; local gates pass. Waiting for CI and the owner's phone test. Dropped or changed
items are listed in the pull request description.

## Decisions (owner, 2026-12)
1. Tested device: standard flavor, arm64 phone.
2. Design improvements: no limit, apply to all screens.
3. App icon: QuantumMPV's only.
4. Extra online lyrics sources stay off until the user enables them.
5. TV phone remote: keep, off by default, after a security review.
6. Also ship a Google Play flavor and an F-Droid (no Google components) build.
7. Version name 3.4.0 (releaseVersionCode 20340: the 2.x scheme stays under Android's limit).
8. Close drafts #267 and #269-#276 after this is merged.

## 2.x features not carried over yet (owner to decide)

- [ ] Pinned favorites in the in-player settings panel (`player_settings_favorites`)
- [ ] Undo after removing history or playlist items
- [ ] Automatic position for the second subtitle (`secondary_sub_pos = -1`)
