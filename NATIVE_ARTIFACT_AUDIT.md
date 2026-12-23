# QuantumMPV Native Artifact Audit

## Root cause

The app flavor configurations directly consumed three checked-in AARs:

- `app/libs/mpvlib.aar`
- `app/libs/mpvlib-no-vulkun.aar`
- `app/libs/mpvlib-fongmi.aar`

Those archives had no embedded revision/provenance metadata. The repository's own history shows a newer backend update (`mpvlib`/no-Vulkan `1.0.10`, FongMi frozen at `1.0.9`) while the checked-in AAR hashes differed from the authoritative release hashes. Therefore, source changes could be followed by a successful Gradle build that silently packaged an older native snapshot.

## Implemented architecture

- Added `native-artifacts.json` as the pinned manifest with exact download URLs, SHA-256 values, source commits, FFmpeg pins, ABI set, and explicit yt-dlp/QuickJS/media-server provenance.
- Added `tools/verify_native_artifacts.py`:
  - `--download` fetches only the exact manifest URLs into ignored `app/libs` paths.
  - Verifies AAR SHA-256 and all four supported ABIs.
  - Verifies required native libraries.
  - Verifies final APK metadata, flavor mapping, ABI set, required libraries, and that every packaged native library matches the pinned AAR (byte-for-byte, or by loaded image once the AAR ships unstripped libraries; see "mpvlib 1.1.8.9").
- Removed the three tracked AARs so a checked-in binary cannot bypass the fetch gate.
- Corrected `mpvlib-no-vulkun.aar` to `mpvlib-no-vulkan.aar` everywhere.
- Added embedded `assets/native-build-metadata.properties` and flavor-specific `BuildConfig` fields for artifact, mpv, FFmpeg, yt-dlp, and media-server provenance.
- Added native artifact fetch and final APK verification to every APK-producing workflow: build, CI, CodeQL build, instrumented-test build, preview, pre-release, and release.
- Added `tools/test_native_artifacts.py` regression coverage for manifest integrity, checksum shape, metadata synchronization, typo removal, workflow gates, and absence of tracked AARs.

## Security and workflow changes

- Replaced mutable action tags with immutable commit SHAs, retaining version comments.
- Pinned and SHA-256-verified the Detekt CLI JAR before execution.
- Release signing now uses environment-backed `apksigner` password handling (`env:KS_PASS`/`env:KEY_PASS`), a private temporary keystore, and an exit trap for deletion. Passwords are not command-line arguments or files.
- Existing release protections remain: production environment for stable release, read-only defaults, write permissions only on publishing/tagging jobs, and unsigned APKs are removed/refused before publication.
- No keystore, signing key, password, token, or API credential was added.

## Validation performed

Passed:

- Pinned AAR downloads and SHA-256 verification for Standard, No-Vulkan, and FongMi.
- AAR ABI/native-library presence checks for `armeabi-v7a`, `arm64-v8a`, `x86`, and `x86_64`.
- Synthetic APK verification including metadata and byte-for-byte native library comparison.
- Tampered-AAR negative test: verifier rejected the altered archive with a checksum mismatch.
- `tools/test_native_artifacts.py`.
- `tools/validate_ci_assets.py`.
- `tools/validate_p0_files.py`.
- `tools/validate_quantummpv_identity.py`.
- Python syntax compilation and `git diff --check`.
- Immutable action reference audit.
- Detekt JAR checksum calculation: `2ce2ff952e150baf28a29cda70a363b0340b3e81a55f43e51ec5edffc3d066c1`.

Attempted but blocked by environment:

- `./gradlew tasks --all --no-daemon --max-workers=1` reached project configuration but failed because no Android SDK/`ANDROID_HOME` is installed in this sandbox.
- Consequently, real Standard, FongMi, No-Vulkan, release/preview APK builds, ktlint, Detekt Gradle execution, unit tests, native CMake compilation, and final signed APK inspection could not be performed here.

## Remaining limitations

- The upstream mpvlib release publishes exact mpvlib source commits and FFmpeg pins, but does not publish a separately versioned yt-dlp binary in the AAR; yt-dlp remains runtime-managed and is explicitly marked as not bundled.
- QuickJS-NG is vendored in QuantumMPV rather than fetched as a separate release; its deterministic source-tree hash is recorded in the manifest.
- Actual APK verification must still be observed in GitHub Actions after these changes; the workflow gates are now arranged so a stale or mismatched native artifact fails before publication.

## Follow-up dependency remediation

After the release hardening commit, GitHub reported 19 Dependabot findings. The Dependabot alert endpoint itself was unavailable to the configured GitHub token, so the repository SBOM and OSV advisory database were used to identify the package/version pairs without guessing.

The vulnerable build-tool copies were traced to Android Gradle Plugin 9.3.2, whose `builder` and `apkzlib` POMs require Bouncy Castle 1.79. AGP 9.4.1 changes those dependencies to 1.80.2. The application security constraints were upgraded to Bouncy Castle 1.85 for `bcprov-jdk18on`, `bcpkix-jdk18on`, and `bcutil-jdk18on`. OSV reports no matching advisories for the selected Bouncy Castle 1.85 artifacts or the already-constrained Commons Lang 3.18.0, jose4j 0.9.6, and JDOM 2.0.6.1 versions.

The dependency remediation is committed separately after the native pipeline fix. A full Android build remains dependent on an Android SDK-equipped runner; the sandbox still lacks `ANDROID_HOME`.

## Dependency graph refresh result

The explicit Gradle dependency-submission workflow was added and successfully run against commit `0a01383b`. The refreshed SBOM now reflects the current checkout. OSV reports no advisories for the patched application coordinates (`bcprov-jdk18on`, `bcpkix-jdk18on`, and `bcutil-jdk18on` 1.85; Commons Lang 3.18.0; jose4j 0.9.6; JDOM 2.0.6.1).

The refreshed graph still contains seven advisory matches in transitive Android build tooling: AGP 9.4.1's `builder`/`apkzlib` resolve Bouncy Castle 1.80.2, Android bundletool 1.18.3 resolves jose4j 0.9.5, Jetifier resolves JDOM 2.0.6, and Android tooling's commons-compress resolves Commons Lang 3.16.0. These are build-time dependencies from upstream Android tooling rather than APK runtime dependencies. AGP 9.5.0-alpha07 still publishes Bouncy Castle 1.80.2, so upgrading further within currently published AGP versions does not remove the advisories. They require an upstream Android tooling release with patched transitive versions; the repository now refreshes its graph automatically so those alerts will clear when upstream publishes them.

## Final remediation result

After adding the buildscript classpath resolution rules and rerunning dependency submission, the latest SBOM contains only patched versions: Bouncy Castle modules 1.85, Commons Lang 3.18.0, jose4j 0.9.6, and JDOM 2.0.6.1. A fresh OSV batch query over all 717 Maven components reports **zero advisory matches**.

## Website dependency remediation

The website lockfile was audited separately because it is an npm project and is not represented in the Gradle SBOM. The lockfile-only audit initially found nine npm advisories; safe upgrades reduced this to four path-to-regexp findings in Blume's Vercel adapter chain. A reproducible npm manifest and lockfile override now pin `path-to-regexp` to 6.3.0 while retaining Blume 1.6.3. `npm ci --ignore-scripts --dry-run` succeeds and `npm audit` reports **zero vulnerabilities**.

## Bundled Python runtime (yt-dlp)

`app/src/main/jniLibs/*/libpython.so` and `app/src/main/assets/ytdl/python313.zip` are committed binaries
(added in `fddb98da`, last updated in `b1a0fc6b`). Their upstream build provenance was never recorded, so the
current bytes are pinned here; any change to these files must update this table in the same pull request and
state where the new build came from.

| File | SHA-256 |
| --- | --- |
| `jniLibs/arm64-v8a/libpython.so` | `e41982d1d30ec6de8a2e71b4cb46d67849ee00e85a78685064a1573e2d610d90` |
| `jniLibs/armeabi-v7a/libpython.so` | `96baf206e847640175a76774103e765dd23b850a92f95ae3c114aef22bb9130f` |
| `jniLibs/x86/libpython.so` | `87d45c647e5a457be6300bbebca2acb97a8f00a8eb5a365b6b3a97912ae3da5e` |
| `jniLibs/x86_64/libpython.so` | `297ca623f33982d4fe4b1425e9981da51b73a15605f844c5db379480df978cd4` |
| `assets/ytdl/python313.zip` | `70a211bcd992c9e82d44bf538033cb96c90ac5164b06dcc4db459c47ab3ca0a4` |

The unused `mpvlibGitHubReleases` Ivy repository was removed from `settings.gradle.kts`: no dependency used
the `app.gyrolet.mpvlib` group, because the mpvlib AARs are fetched and SHA-256 verified by
`tools/verify_native_artifacts.py` and consumed as local files.

## mpvlib 1.1.11.1 (mpvRx 3.4.0)

All three flavors moved from [`v1.1.8.9`](https://github.com/Riteshp2001/mpvlibAndroid/releases/tag/v1.1.8.9) to
[`v1.1.11.1`](https://github.com/Riteshp2001/mpvlibAndroid/releases/tag/v1.1.11.1), the version mpvRx 3.4.0 pins.
The AARs stay local files verified by `tools/verify_native_artifacts.py`. mpvRx resolves them through a GitHub
Releases Ivy repository, which QuantumMPV does not add: the SHA-256 pin and the final-package comparison stay.

| Check | Result |
| --- | --- |
| SHA-256 of each AAR against the GitHub release asset digest, the `.sha256` file and the checksum block of `release-notes-v1.1.11.1.md` | Match for all three |
| `source_revision` | The three "Source commits" of the release notes: `library` (standard), `no-vulkan`, `mpv-fongmi` |
| ABI set and library names | Same four ABIs and the same library files as 1.1.8.9 in every AAR |
| 16 KB page alignment (`readelf -lW`) | `0x4000` for every `LOAD` segment of every `arm64-v8a` and `x86_64` library |
| AAR `minSdkVersion` | 24 |
| Java API (`javap -p` of `classes.jar`, old against new) | Standard and no-Vulkan: identical. FongMi: only additions (`MPVLib.BitmapSubtitleFrame`, `getBitmapSubtitleFrame`, `supportsAudioPcm`, `setAudioPcmCapture`, `readAudioPcm`) |
| String literals in the app that name a libmpv option or property and exist in the 1.1.8.9 `libmpv.so` | All still present in the 1.1.11.1 `libmpv.so` of every flavor |
| Versions reported by the binaries | Standard and no-Vulkan: `mpv v0.42.0`, `FFmpeg n9.1` (unchanged). FongMi: `mpv v0.42.0-dev-gc39c8316e` (was `g78fcc8320`) and `FFmpeg fb1a6aa` (was `git-2026-11-21-1a6411b`) |

Native changes since 1.1.8.9 that this pin carries and that could not be exercised here (no device): the GPU timer
fallback and the fast-but-exact `hr-seek` frame-drop margin (the 1.1.11.1 commits), plus FongMi's new PCM capture and
bitmap subtitle entry points, which no app code calls yet. `quickjs_revision` is unchanged because the vendored
QuickJS tree under `app/src/main/cpp/third_party/quickjs` is not touched.

## mpvlib 1.1.8.9 (December 2026)

All three flavors moved from `mpvlib-v1.0.10` (FongMi `v1.0.9`) to the upstream release
[`v1.1.8.9`](https://github.com/Riteshp2001/mpvlibAndroid/releases/tag/v1.1.8.9), the version mpvRx 3.2.0 and
upstream `master` (`3b97256f`) use and the newest non-prerelease mpvlib. The `kodi-*` tags are prereleases of a
different engine and were not considered.

### What was verified before pinning

| Check | Result |
| --- | --- |
| SHA-256 of each downloaded AAR against three publisher sources: the release asset digest reported by the GitHub API, the `.sha256` file next to each AAR, and the checksum block in `release-notes-v1.1.8.9.md` | Match for all three AARs |
| ABI set | `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64` in every AAR, same library names in each ABI |
| 16 KB page alignment (`readelf -l`, `LOAD` alignment) | `0x4000` for every `arm64-v8a` and `x86_64` library, as in 1.0.10 |
| AAR `minSdkVersion` | 24 (the app is 26) |
| Java API (`javap` on `classes.jar`, old against new) | Standard and no-Vulkan: only `Utils.Versions.libMySofa` and a private `writeFontsConf` are added. FongMi: property setters and `observeProperty` return `int` instead of `void`, `EventObserver` gains three methods with default bodies, and `replaceSurface`, `replaceOsdSurface`, `commandResult`, `enqueueCommand`, `getPropertyByteArray` and `registerStream` are added. Nothing the app calls was removed. |
| mpv options and properties the app names (185 string literals passed to `PlaybackSession`/`MPVLib` calls) | None that exists in the old `libmpv.so` is missing from the new one, for both the standard and the FongMi library |
| Versions reported by the binaries | Standard and no-Vulkan: `mpv v0.42.0`, `FFmpeg n9.1`. FongMi: `mpv v0.42.0-dev-g78fcc8320` and `FFmpeg git-2026-11-21-1a6411b`, both FongMi forks. These are the `mpv_revision` and `ffmpeg_revision` values in the manifest; before this update `mpv_revision` repeated the mpvlibAndroid commit. |

### Why the package check changed

Since mpvlib 1.1.7 ("preserve native symbols in library AARs") the libraries inside the AAR carry DWARF debug
sections: 527 MB unpacked for the standard AAR against 164 MB for 1.0.10. The Android Gradle Plugin strips them
while packaging (`llvm-strip --strip-unneeded` from the pinned NDK 27.3.13750724), so a packaged library is no
longer byte-identical to the pinned one and the old comparison would reject every build.

`verify_native_artifacts.py` now accepts a packaged library when it is byte-identical **or** when everything
Android's linker uses from it is: the ELF header, the program headers and the bytes of every `PT_LOAD` segment,
with the three section-table fields of the header (`e_shoff`, `e_shnum`, `e_shstrndx`) zeroed because stripping
rewrites them, plus every allocated or `SHT_DYNAMIC` section header with its index (all fields except the name
offset). The section headers matter because bionic reads the `DT_NEEDED` library names through the dynamic
section header's link, not through a segment: without them a library could be given a second string table that
names a different dependency and still pass. Changed code, data or dependencies fail. Two more changes:

- Every library an AAR ships is compared, not a fixed list of five. FongMi 1.1.8.9 ships one `libffmpeg.so`
  instead of `libavcodec.so`, `libavformat.so` and the rest, which the fixed list could not express.
  `libc++_shared.so` stays excluded, as before: other dependencies ship it and Gradle packages the first copy.
- A packaged library that still has a `.debug_info` section is rejected. A build without the pinned NDK does not
  strip, and would publish APKs about three times their normal size.

Checked on the real artifacts with the pinned NDK's `llvm-strip`: all 96 libraries of the three AARs keep an
identical loaded image after stripping, and the stripped standard libraries are about 5% larger than 1.0.10
(44.2 MB against 42.0 MB for `arm64-v8a`). A synthetic APK built from the stripped libraries passes; one flipped
byte in `libavcodec.so` or `libffmpeg.so`, the 1.0.10 libraries, unstripped libraries, and a `libplayer.so` whose
dynamic string table was repointed to an appended copy naming another library are each rejected.
`tools/test_native_artifacts.py` repeats those cases with generated 64-bit and 32-bit ELF files.

Unchanged limits: `libc++_shared.so` is not compared, and the verifier does not reject libraries that are in the
package but not in the AAR (the app adds its own, such as `libytdl.so`, `libqjs.so` and `libpython.so`).

### Behaviour that changes with the native update

These come from the native side and could not be exercised here (no device or emulator):

- mpv 0.41-dev to 0.42.0 and FFmpeg 9.0 to 9.1.
- Lua scripts run on LuaJIT instead of Lua 5.2 (mpvlib 1.1.6). A user script that needs a 5.2-only library such
  as `bit32` has to use LuaJIT's `bit` instead. QuantumMPV bundles no Lua scripts.
- `--flatten-editions` is set by the native player (1.1.6).
- libmpv finds system fonts through fontconfig and no longer bundles `subfont.ttf` (1.1.8.1, 1.1.8.2).
  QuantumMPV's own checksum-verified Go Noto fallback and `sub-fonts-dir` are unchanged.
- AudioTrack is paused without flushing and passthrough is fixed (1.1.8.5); decomposed Hangul in subtitles is
  composed (1.1.8.9); libmysofa and LittleCMS2 are linked (1.1.1, 1.1.3).
- FFmpeg n9.1 rejects the `ICY 200 OK` status line of SHOUTcast v1 servers. Those stations play through the
  app's loopback relay (`IcyCompatibilityProxy`, see the synchronization inventory); nothing native changed.

Options checked in the `arm64-v8a` `libmpv.so` of all three AARs before the app started using them:
`sub-back-radius` (rounded subtitle background boxes) and `sub-scale-with-window` are present in standard,
no-Vulkan and FongMi. `motion-interpolation`, `android-vulkan-aimagereader-backend` and `demuxer-dovi-profile7`
exist only in the FongMi library, and the app sets them only behind `BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS`.
`vo=mediacodec_embed` exists in all three, but the app offers it only on FongMi, whose OSD overlay Surface
carries the subtitles.
