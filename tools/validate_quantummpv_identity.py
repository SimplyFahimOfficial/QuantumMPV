#!/usr/bin/env python3
"""Fail CI if upstream synchronization removes QuantumMPV-specific safeguards."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def read(relative: str) -> str:
    return (ROOT / relative).read_text(encoding="utf-8")


# mpvRx 3.4.0's animated cover art: a muted, looping decoration, not playback of the user's media.
ARTWORK_PLAYER = "RemoteMotionArtwork.kt"


def source_contains(term: str) -> bool:
    return any(
        term in path.read_text(encoding="utf-8")
        for path in (ROOT / "app/src").rglob("*.kt")
        if path.name != ARTWORK_PLAYER
    )


artwork_player = read("app/src/main/java/com/quantummpv/app/ui/player/controls/" + ARTWORK_PLAYER)


build = read("app/build.gradle.kts")
manifest = read("app/src/main/AndroidManifest.xml")
updater = read("app/src/main/java/com/quantummpv/app/domain/update/UpdateManager.kt")
release = read(".github/workflows/release.yml")
prepare_workflow = read(".github/workflows/prepare-release.yml")
preview = read(".github/workflows/pre-release.yml")
prepare = read("tools/prepare_release.py")
jellyfin_client = read("app/src/main/java/com/quantummpv/app/data/jellyfin/JellyfinClient.kt")
jellyfin_settings = read("app/src/main/java/com/quantummpv/app/ui/preferences/MediaServersPreferencesScreen.kt")
strings = read("app/src/main/res/values/strings.xml")

checks = {
    "QuantumMPV application id": 'applicationId = "com.quantummpv.app"' in build,
    "QuantumMPV app label": 'android:label="@string/app_name"' in manifest and '<string name="app_name"' in strings and '>QuantumMPV</string>' in strings,
    "QuantumMPV updater assets": 'asset.name.startsWith("QuantumMPV-"' in updater,
    "QuantumMPV stable endpoint": 'repos/SimplyFahimOfficial/QuantumMPV/releases/latest' in updater,
    "no upstream asset prefix in updater": 'startsWith("mpvRx-"' not in updater,
    # Stable release validation and version preparation must agree on v1/v2/v3.
    "v1, v2 and v3 release guards": (
        '^v[123]\\.[0-9]+\\.[0-9]+$' in release
        and "'v3.*.*'" in release
        and 'VERSION" =~ ^[123]\\.[0-9]+\\.[0-9]+$' in prepare_workflow
        and "SUPPORTED_MAJOR_VERSIONS = {1, 2, 3}" in prepare
        and "'v3.*.*-preview.*'" in preview
    ),
    "Jellyfin HTTP preference": 'allowJellyfinHttp' in jellyfin_settings and 'media_server_allow_jellyfin_http' in read("app/src/main/java/com/quantummpv/app/preferences/MediaServerPreferences.kt"),
    "Jellyfin HTTP warning": 'pref_jellyfin_http_warning_message' in jellyfin_settings and 'Plaintext Jellyfin connections are disabled' in jellyfin_client,
    "libmpv remains the only playback implementation": not any(
        source_contains(term)
        for term in ("androidx.media3.exoplayer.ExoPlayer", "ExoPlayer.Builder", "SimpleExoPlayer")
    ),
    "animated cover art stays silent": (
        "setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)" in artwork_player and "volume = 0f" in artwork_player
    ),
}

failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(f"{'PASS' if passed else 'FAIL'}: {name}")
if failed:
    raise SystemExit("QuantumMPV identity checks failed: " + ", ".join(failed))
