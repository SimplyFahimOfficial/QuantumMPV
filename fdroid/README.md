# F-Droid readiness: QuantumMPV

Application ID of the `fdroid` flavor: `com.quantummpv.app`

## Distribution boundary

The `fdroid` flavor compiles Cast stubs (`app/src/fdroid`) instead of the Cast code (`app/src/cast`) and reuses the Play Store stubs for yt-dlp and torrents. Never remove a dependency from another flavor to make the F-Droid build compile.

## Current blockers

Prebuilt mpv/FFmpeg AARs in `app/libs` and other prebuilt native artifacts. Official acceptance needs a source-built, licensed native dependency pipeline. See `docs/STORE_DISTRIBUTION.md`.

## What the workflow does

`.github/workflows/fdroid-readiness.yml` runs an informational, non-blocking static prerequisite audit. It reports known Google Play Services/Firebase/Cast dependencies, app-local prebuilt AAR/JAR/SO files and missing root licensing as warnings and in the job summary; these findings do not fail the check. The workflow does not check whether metadata has been submitted to the separate `fdroiddata` repository. That recipe must use the FOSS variant's application ID (which may differ from the current standard variant), and the workflow does **not** build or publish an APK.

## Required path to official F-Droid

1. Keep the project source public with a valid FOSS licence covering the app and redistributable assets.
2. Build every native dependency from licensed source; no opaque prebuilt binaries or executable downloads during the build.
3. Add a pinned, tested `fdroiddata` metadata recipe with exact version name/code, source commit, Gradle task (`assembleFdroidRelease`) and output APK path. Validate with `fdroid lint` and a real `fdroid build`.
4. Submit a merge request to `https://gitlab.com/fdroid/fdroiddata`.

## Important

The F-Droid signing key is separate from the Play upload key and the GitHub release key. Do not reuse or expose Play production signing secrets in F-Droid jobs. F-Droid's own build infrastructure signs official-repository APKs.
