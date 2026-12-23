# WG-14 assessment: Secure Folder, update flow and crash reporting

Compares master, draft #264 (PR-02, head `8d21633d`) and mpvRx v3.4.0. Generated; verdict text comes from `wg14` in the config and states its basis. `read` means a source read or function-level comparison; `identifier probe` means a regex over both trees; `file list` means only file names were compared.

## Features

| Feature | Upstream | Master | #264 | Own design in #264 | Disposition |
|---|---|---|---|---|---|
| `F330-beta-update` | `v3.3.0` | superseded (ledger) | needs-review | - | D002 keep (approved) |
| `F300-securefolder-pin-length` | `v3.0.0` | missing | partial | - | D006 keep (proposed) |
| `F300-securefolder-settings-screen` | `v3.0.0` | missing | needs-review | - | none |
| `F302-update-persistent-downloads` | `v3.0.2` | missing | partial | - | none |
| `F302-crash-monitor` | `v3.0.2` | missing | missing | - | none |
| `F300-debug-logs-share-save` | `v3.0.0` | missing | missing | - | none |

## Files

| File | Class | Hunks | Lines | First release | #264 change | Verdict | Basis |
|---|---|---|---|---|---|---|---|
| `domain/update/UpdateInstaller.kt` | new-file-copy | 0 | 481 | v3.0.2 | - | equivalent-in-#264 | function-level comparison (read) |
| `domain/update/UpdateManager.kt` | architectural | 18 | 509 | v2.3.0 | farther | review-after-264 | protected path; #264 modifies it |
| `domain/update/UpdateModels.kt` | adapt-large | 3 | 99 | v2.3.0 | - | adapt | identifier probe: UpdateStage, UpdateTaskState, isInstalledRelease exist only upstream (checked master, #264, v3.4.0) |
| `domain/update/UpdateNotifications.kt` | new-file-needs-other-group | 0 | 196 | v3.0.2 | - | equivalent-in-#264 | function-level comparison (read) |
| `domain/update/UpdateWork.kt` | new-file-needs-other-group | 0 | 476 | v3.0.2 | - | equivalent-in-#264 | function-level comparison (read) |
| `presentation/crash/CrashActivity.kt` | architectural | 1 | 654 | v2.6.0 | - | adapt | file class and delta only (not read) |
| `presentation/crash/CrashMonitor.kt` | new-file-needs-other-group | 0 | 376 | v3.0.2 | - | port | identifier probe: CrashMonitor absent in master and #264 |
| `presentation/crash/CrashReportProvider.kt` | new-file-copy | 0 | 5 | v2.6.0 | - | adapt | file class and delta only (not read) |
| `presentation/crash/CrashReportStore.kt` | adapt-large | 0 | 194 | v2.6.0 | - | adapt | file class and delta only (not read) |
| `presentation/crash/DebugLogRepository.kt` | clean-patch | 0 | 778 | v2.7.0 | - | adapt | file class and delta only (not read) |
| `presentation/crash/DebugLogsActivity.kt` | adapt-small | 0 | 9 | v2.6.0 | - | adapt | file class and delta only (not read) |
| `presentation/crash/DebugLogsScreen.kt` | adapt-large | 4 | 341 | v2.7.0 | - | adapt | file class and delta only (not read) |
| `presentation/crash/GlobalExceptionHandler.kt` | adapt-large | 2 | 62 | v2.6.0 | - | adapt | file class and delta only (not read) |
| `ui/securefolder/DeviceCredentialPrompt.kt` | new-file-copy | 0 | 93 | v3.0.0 | - | superseded-by-#264 | source read |
| `ui/securefolder/SecureConfirmDialog.kt` | clean-patch | 0 | 13 | v3.0.1 | - | port-clean | clean 3-way merge (13 and 66 lines); not read |
| `ui/securefolder/SecureFolderAccountDialogs.kt` | adapt-large | 1 | 269 | v3.0.0 | farther | keep-264-review | #264 edits four of five; PIN-length policy differs |
| `ui/securefolder/SecureFolderAddFilesScreen.kt` | adapt-large | 6 | 93 | v2.5.0 | - | keep-264-review | #264 edits four of five; PIN-length policy differs |
| `ui/securefolder/SecureFolderGateScreen.kt` | architectural | 8 | 702 | v3.0.0 | farther | keep-264-review | #264 edits four of five; PIN-length policy differs |
| `ui/securefolder/SecureFolderProgressDialog.kt` | clean-patch | 0 | 66 | v3.0.0 | - | port-clean | clean 3-way merge (13 and 66 lines); not read |
| `ui/securefolder/SecureFolderScreen.kt` | adapt-large | 6 | 217 | v2.5.0 | farther | keep-264-review | #264 edits four of five; PIN-length policy differs |
| `ui/securefolder/SecureFolderSettingsScreen.kt` | architectural | 0 | 331 | v3.0.0 | - | port | identifier probe: SecureFolderSettingsScreen, secure_folder_destroy_title, ForgotPinStep absent in master and #264 |
| `ui/securefolder/SecureFolderViewModel.kt` | adapt-large | 2 | 143 | v3.0.0 | farther | keep-264-review | #264 edits four of five; PIN-length policy differs |
| `ui/update/UpdateSheet.kt` | adapt-large | 7 | 302 | v2.3.0 | - | adapt-after-264 | #264 edits UpdateViewModel; UpdateSheet untouched |
| `ui/update/UpdateViewModel.kt` | architectural | 11 | 408 | v2.3.0 | farther | adapt-after-264 | #264 edits UpdateViewModel; UpdateSheet untouched |

## Verdict notes

- `domain/update/(UpdateWork|UpdateNotifications|UpdateInstaller)\.kt$`: #264 has UpdateScheduler, UpdateNotifications (progress, ready, failure, install-blocked), UpdateDownloadStore, UpdateInstallPolicy, UpdatePreflight (package, version, signer, ABI). Upstream's beta offers are rejected (D002). One gap: upstream's UpdateInstaller.reconcile/completed (post-install result reconciliation, UpdateInstallReceiver) has no counterpart in #264; #264 deliberately starts the installer from a user-opened activity.
- `domain/update/UpdateManager\.kt$`: 18 hunks against upstream. Re-run `files` after #264 lands and review the remaining hunks by hand. Never take upstream's file.
- `domain/update/UpdateModels\.kt$`: State model for update and install stages. Needed only if the sheet shows install states; decide after #264.
- `ui/update/(UpdateViewModel|UpdateSheet)\.kt$`: Upstream 8f33862 keeps the download sheet stable through update and install states. Port on top of #264's ViewModel.
- `securefolder/DeviceCredentialPrompt\.kt$`: Upstream calls onSuccess after any accepted credential. #264 binds the reset to a per-use Keystore cipher (SecureFolderResetProof, setUserAuthenticationRequired). Do not port the weaker prompt.
- `securefolder/SecureFolderSettingsScreen\.kt$`: Settings screen with destroy, hide/unhide and PIN-gated biometric enable. Rebuild its credential step on #264's reset proof, not on DeviceCredentialPrompt.
- `securefolder/(SecureConfirmDialog|SecureFolderProgressDialog)\.kt$`: Both files already exist in master; upstream's change merges without conflict. Take them together with the settings screen.
- `securefolder/(SecureFolderGateScreen|SecureFolderAccountDialogs|SecureFolderViewModel|SecureFolderScreen|SecureFolderAddFilesScreen)\.kt$`: PIN length: #264 requires 6 digits for new PINs and still unlocks 4-digit PINs; upstream lets the user pick 4 or 6 (D006, proposed keep). Review the other hunks after #264.
- `presentation/crash/CrashMonitor\.kt$`: Native crash and freeze reports from ApplicationExitInfo (3602c58, fe735ae). Fits #275 (crash journal and recovery).
- `presentation/crash/`: CrashX is already integrated (v2.6.0). Remaining delta is log sharing, save-to-configuration-folder and the global handler. Fits #275.

Unassessed files: 0.

## Upstream commits touching this group

| Status | Commits |
|---|---|
| conflict | 1 |
| decided-excluded | 9 |
| in-master | 7 |
| modified-later | 23 |

Of the unmatched ones, the ones that matter are named in the verdict notes; the rest are UI churn (FAB placement, thumbnails, Liquid Glass) already decided or rewritten.
