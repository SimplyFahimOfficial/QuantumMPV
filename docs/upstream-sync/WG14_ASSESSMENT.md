# WG-14 assessment: Secure Folder, update flow and crash reporting

Compares master, draft #264 (PR-02, head `e0eeb4d4`) and mpvRx v3.4.0. Generated; verdict text comes from `wg14` in the config and states its basis. `read` means a source read or function-level comparison; `identifier probe` means a regex over both trees; `file list` means only file names were compared.

## Features

| Feature | Upstream | Master | #264 | Own design in #264 | Disposition |
|---|---|---|---|---|---|
| `F330-beta-update` | `v3.3.0` | superseded (ledger) | needs-review | - | D002 keep (approved) |
| `F300-securefolder-pin-length` | `v3.0.0` | partial | partial | - | D006 keep (proposed) |
| `F300-securefolder-settings-screen` | `v3.0.0` | needs-review | needs-review | - | none |
| `F302-update-persistent-downloads` | `v3.0.2` | partial | partial | - | none |
| `F302-crash-monitor` | `v3.0.2` | missing | missing | - | none |
| `F300-debug-logs-share-save` | `v3.0.0` | missing | missing | - | none |

## Files

| File | Class | Hunks | Lines | First release | #264 change | Verdict | Basis |
|---|---|---|---|---|---|---|---|
| `domain/update/UpdateInstaller.kt` | new-file-copy | 0 | 481 | v3.0.2 | - | equivalent-in-#264 | source read: function-level comparison |
| `domain/update/UpdateManager.kt` | architectural | 18 | 541 | v2.3.0 | stale-base | keep-264-review | source read: declaration delta (52 upstream-only, 6 added by #264) and #264 body |
| `domain/update/UpdateModels.kt` | adapt-large | 3 | 99 | v2.3.0 | - | adapt-after-264 | source read: declaration delta |
| `domain/update/UpdateNotifications.kt` | new-file-needs-other-group | 0 | 196 | v3.0.2 | - | equivalent-in-#264 | source read: function-level comparison |
| `domain/update/UpdateWork.kt` | new-file-needs-other-group | 0 | 476 | v3.0.2 | - | equivalent-in-#264 | source read: function-level comparison |
| `presentation/crash/CrashActivity.kt` | architectural | 1 | 654 | v2.6.0 | - | adapt | source read: declaration deltas and share path |
| `presentation/crash/CrashMonitor.kt` | new-file-needs-other-group | 0 | 376 | v3.0.2 | - | port | source read: limits and call sites |
| `presentation/crash/CrashReportProvider.kt` | new-file-copy | 0 | 5 | v2.6.0 | - | port-manifest-review | source read: provider and manifest |
| `presentation/crash/CrashReportStore.kt` | adapt-large | 0 | 194 | v2.6.0 | - | adapt | source read: declaration deltas and share path |
| `presentation/crash/DebugLogRepository.kt` | clean-patch | 0 | 778 | v2.7.0 | - | adapt-with-redaction | source read: declaration deltas, share path and a redaction grep |
| `presentation/crash/DebugLogsActivity.kt` | adapt-small | 0 | 9 | v2.6.0 | - | adapt-with-redaction | source read: declaration deltas, share path and a redaction grep |
| `presentation/crash/DebugLogsScreen.kt` | adapt-large | 4 | 341 | v2.7.0 | - | adapt-with-redaction | source read: declaration deltas, share path and a redaction grep |
| `presentation/crash/GlobalExceptionHandler.kt` | adapt-large | 2 | 62 | v2.6.0 | - | port | source read: both handlers |
| `ui/securefolder/DeviceCredentialPrompt.kt` | new-file-copy | 0 | 93 | v3.0.0 | - | superseded-by-#264 | source read: both implementations |
| `ui/securefolder/SecureConfirmDialog.kt` | clean-patch | 0 | 13 | v3.0.1 | - | port-clean | clean 3-way merge; declaration delta shows no new declarations |
| `ui/securefolder/SecureFolderAccountDialogs.kt` | adapt-large | 7 | 344 | v3.0.0 | stale-base | keep-264-review | source read: declaration deltas and call sites |
| `ui/securefolder/SecureFolderAddFilesScreen.kt` | adapt-large | 6 | 93 | v2.5.0 | - | adapt | source read: declaration delta (2 upstream-only names) |
| `ui/securefolder/SecureFolderGateScreen.kt` | architectural | 19 | 704 | v3.0.0 | stale-base | keep-264-review | source read: declaration deltas and call sites |
| `ui/securefolder/SecureFolderProgressDialog.kt` | clean-patch | 0 | 66 | v3.0.0 | - | port-clean | clean 3-way merge; declaration delta shows no new declarations |
| `ui/securefolder/SecureFolderScreen.kt` | architectural | 10 | 369 | v2.5.0 | stale-base | keep-264-review | source read: declaration deltas and call sites |
| `ui/securefolder/SecureFolderSettingsScreen.kt` | architectural | 0 | 331 | v3.0.0 | - | port | source read: identifier probe plus call-site read |
| `ui/securefolder/SecureFolderViewModel.kt` | adapt-large | 4 | 239 | v3.0.0 | stale-base | keep-264-review | source read: reset and destroy bodies |
| `ui/update/UpdateSheet.kt` | adapt-large | 8 | 308 | v2.3.0 | stale-base | adapt-after-264 | source read: declaration delta |
| `ui/update/UpdateViewModel.kt` | architectural | 11 | 479 | v2.3.0 | stale-base | adapt-after-264 | source read: declaration delta (36 upstream-only, 13 added by #264) |

## Verdict notes

- `domain/update/(UpdateWork|UpdateNotifications|UpdateInstaller)\.kt$`: #264 has UpdateScheduler, UpdateNotifications (progress, ready, failure, install-blocked), UpdateDownloadStore, UpdateInstallPolicy and UpdatePreflight (package, version, signer, ABI). Upstream's beta offers and CI channel are rejected (D002). Gap: upstream's UpdateInstaller.reconcile/completed and UpdateInstallReceiver reconcile the install result after the system installer returns; #264 starts the installer from a user-opened activity and has no such step.
- `domain/update/UpdateManager\.kt$`: Protected path. Upstream-only names are mostly CI channel constants (D002) and Content-Range resume handling (HTTP_PARTIAL_CONTENT, RetryWithoutRangeSignal, CONTENT_RANGE_REGEX). #264 adds offset, partialFile, resumed and validateApkForInstall. Compare #264's range validation with upstream's after it lands; never take upstream's file.
- `domain/update/UpdateModels\.kt$`: Upstream-only: APK variant and ABI constants (APK_VARIANT_*, APK_ABIS), CI_RELEASE_TAG, SHA256 helpers. #264's preflight covers ABI; take only the SHA-256 and variant helpers it lacks, never the CI constants.
- `ui/update/UpdateViewModel\.kt$`: #264 already adds cancelDownload, isAutoInstallEnabled, downloadError and downloadStore. Upstream-only UpdateUiState/applyTask/awaitingApproval is a state model worth porting on top; CI_CHECK_INTERVAL_MS is excluded (D002).
- `ui/update/UpdateSheet\.kt$`: UI only: release notes scroll, busy state and file-size formatting. Not touched by #264.
- `securefolder/DeviceCredentialPrompt\.kt$`: Upstream calls onSuccess after any accepted credential, including the legacy confirm-credential screen. #264 binds the reset to a per-use Keystore cipher (SecureFolderResetProof, setUserAuthenticationRequired). Do not port the weaker prompt; upstream's destroy uses it.
- `securefolder/SecureFolderSettingsScreen\.kt$`: Settings screen with change PIN, change question, hide entry, biometric enable and destroy. Upstream gates all but destroy with requirePin and destroy with the weak credential prompt. Rebuild the destroy step on #264's reset proof and keep #264's PIN-length policy (D006).
- `securefolder/(SecureConfirmDialog|SecureFolderProgressDialog)\.kt$`: Both files exist in master and upstream's change merges without conflict; take them with the settings screen.
- `securefolder/SecureFolderViewModel\.kt$`: #264's resetSecureFolder deletes files and only completes when no id failed, as upstream's destroySecureFolder does, plus recovery-proof and legacy-PIN-length state. Upstream-only: setEntryPointHidden (master already has the isEntryPointHidden preference) and destroySecureFolder.
- `securefolder/(SecureFolderGateScreen|SecureFolderAccountDialogs|SecureFolderScreen)\.kt$`: #264 adds VerifyPinDialog, biometricPinPromptOpen and entryPointPinPromptOpen (the PIN re-check upstream does through biometricPinOpen and requirePin). Upstream-only: PinLengthSelector and ForgotPinStep (D006 proposed keep #264's 6-digit policy), isSettingsEntryHidden and pinLength in the gate, and UI items (grayscale watched thumbnails, bottom clearance, scrollbar).
- `securefolder/SecureFolderAddFilesScreen\.kt$`: Only contentPadding and showSubtitleIndicator are new upstream: UI polish.
- `presentation/crash/GlobalExceptionHandler\.kt$`: Master puts the whole stack trace into an Intent extra (binder size limit), has no re-entrancy guard, and exits with code 0 after calling the previous handler. Upstream persists the report first through CrashReportStore, guards re-entry (exit 10), presents by report id and falls back to the platform handler only when recovery cannot start. Port the guard and persist-then-present flow.
- `presentation/crash/(CrashReportStore|CrashActivity)\.kt$`: Upstream stores pending reports with metadata under no_backup and presents by id (pendingReport, markPresented, captureExits). Master builds the report in-process and shares it from the cache directory through the app-wide FileProvider as mpvrx_logs.txt (a branding leftover). Port with GlobalExceptionHandler and CrashMonitor.
- `presentation/crash/CrashReportProvider\.kt$`: Upstream registers a dedicated non-exported FileProvider in the :crash process over no_backup/crash-reports. Master shares crash and debug logs from cache-path crash_logs and shared_logs through the shared provider. The manifest is a protected path: needs a human diff review.
- `presentation/crash/CrashMonitor\.kt$`: Reads the app's own exit history (getHistoricalProcessExitReasons, at most 16 exits, trace capped at 512 KiB, tombstone text at 96 KiB) and a session marker for the previous session. Needs an API 30 guard for exit history and the marker for API 26-29 (S56.1). Reports stay local until the user shares them.
- `presentation/crash/(DebugLogRepository|DebugLogsScreen|DebugLogsActivity)\.kt$`: Upstream adds a bounded in-app log buffer (capacity setting, rolled files, logcat tap), share-full-file and save-to-configuration-folder. Neither tree has a redaction step in the crash package (grep for redact, sanitize, token, password, authorization), so adding upstream's capture without one widens exposure of URLs and tokens in shared logs. Add a redaction pass before share or save (beyond upstream) and rename mpvrx- file prefixes to QuantumMPV.

Unassessed files: 0.

## Upstream commits touching this group

| Status | Commits |
|---|---|
| conflict | 1 |
| decided-excluded | 9 |
| in-master | 7 |
| modified-later | 23 |

Of the unmatched ones, the ones that matter are named in the verdict notes; the rest are UI churn (FAB placement, thumbnails, Liquid Glass) already decided or rewritten.
