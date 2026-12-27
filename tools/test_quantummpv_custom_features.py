#!/usr/bin/env python3
"""Guard QuantumMPV-specific UI and player features during upstream integrations."""

from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]


def read(relative_path: str) -> str:
    path = ROOT / relative_path
    if not path.is_file():
        raise AssertionError(f"Required feature file is missing: {relative_path}")
    return path.read_text(encoding="utf-8")


def require(pattern: str, text: str, description: str) -> None:
    if not re.search(pattern, text, flags=re.MULTILINE | re.DOTALL):
        raise AssertionError(f"Missing protected feature behavior: {description}")


def main() -> int:
    """Check protected UI and player features, returning zero or raising AssertionError."""
    appearance_model = read("app/src/main/java/com/quantummpv/app/preferences/AppearancePreferences.kt")
    appearance_screen = read("app/src/main/java/com/quantummpv/app/ui/preferences/AppearancePreferencesScreen.kt")
    searchable_preferences = read("app/src/main/java/com/quantummpv/app/ui/preferences/SearchablePreference.kt")
    search_navigation = read("app/src/main/java/com/quantummpv/app/ui/preferences/SettingsSearchNavigation.kt")
    main_screen = read("app/src/main/java/com/quantummpv/app/ui/browser/MainScreen.kt")
    video_card = read("app/src/main/java/com/quantummpv/app/ui/browser/cards/VideoCard.kt")
    audio_properties_sheet = read("app/src/main/java/com/quantummpv/app/ui/player/controls/components/sheets/AudioPropertiesSheet.kt")
    equalizer_sheet = read("app/src/main/java/com/quantummpv/app/ui/player/controls/components/sheets/EqualizerSheet.kt")
    strings = read("app/src/main/res/values/strings.xml")

    # Surface styles, glass opacity/blur sliders, tint/edge modes and Cinema mode were removed on purpose.
    # Every surface is solid except the floating dock under the experimental Liquid Glass switch.
    for removed_key in (
        "surface_style", "glass_bottom_navigation", "glass_fallback_style", "glass_intensity", "glass_blur_level",
        "dynamic_tint_mode", "edge_highlight_mode", "refraction_mode", "cinema_mode",
    ):
        if f'"{removed_key}"' in appearance_model:
            raise AssertionError(f"removed surface preference is registered again: {removed_key}")
    kotlin_sources = "\n".join(p.read_text(encoding="utf-8") for p in (ROOT / "app/src").rglob("*.kt"))
    if re.search(r'\b(SurfaceStyle|GlassConfig|GlassComponents)\b', kotlin_sources):
        raise AssertionError("selectable surface styles must not come back")
    if re.search(
        r'pref_section_glass_surface|pref_glass_surface_style_title|pref_glass_intensity_title|pref_cinema_mode_title|'
        r'pref_dynamic_tint_mode_title|pref_edge_highlight_mode_title|surfaceStyle|cinemaMode|dynamicTintMode by|edgeHighlightMode by',
        appearance_screen,
    ):
        raise AssertionError("Surface Appearance, surface style, opacity, Cinema, tint and edge controls must stay out of Appearance settings")
    for removed_title in (
        "pref_glass_surface_style_title", "pref_glass_intensity_title", "pref_cinema_mode_title",
        "pref_dynamic_tint_mode_title", "pref_edge_highlight_mode_title",
    ):
        if removed_title in searchable_preferences or removed_title in search_navigation or f'name="{removed_title}"' in strings:
            raise AssertionError(f"removed Appearance control remains searchable, anchored or translated: {removed_title}")
    require(
        r'PreferenceCard \{\s*ExpressivePreferenceItem \{\s*Preference\(\s*'
        r'modifier = Modifier\.settingsSearchTarget\(R\.string\.pref_liquid_glass_title\),'
        r'[\s\S]*?onClick = \{ backstack\.navigateTo\(LiquidGlassPreferencesScreen\) \},\s*\)\s*\}\s*\}\s*'
        r'PreferenceDivider\(\)\s*Row\([\s\S]{0,300}isThemeSectionExpanded = !isThemeSectionExpanded',
        appearance_screen,
        "Liquid Glass is the first row of the Theme card, above the collapsible header",
    )
    if re.search(r'dev\.chrisbanes\.haze|\bhaze(State|Source|Blur)\b', kotlin_sources):
        raise AssertionError("no surface may depend on Haze again")
    if re.search(r'(?i)\bhaze\b', read("gradle/libs.versions.toml") + read("app/build.gradle.kts")):
        raise AssertionError("the Haze dependency must stay removed")
    require(
        r'val liquidGlassEnabled by appearancePreferences\.liquidGlassEnabled\.collectAsState\(\)',
        main_screen,
        "experimental Liquid Glass is the only thing that turns the dock into glass",
    )
    if len(re.findall(r'liquidGlassEnabled = liquidGlassEnabled,', main_screen)) != 2:
        raise AssertionError("Liquid Glass must reach every navigation dock renderer")
    require(r'val renderLiquidGlass = liquidGlassEnabled && kyantBackdrop != null', main_screen,
            "the dock is glass only while Liquid Glass is on")
    # Glass may sample the page content only from siblings of it: never provide the backdrop to the content.
    require(r'if \(liquidGlassEnabled\) Modifier\.layerBackdrop\(liquidLayerBackdrop\)', main_screen,
            "page content is recorded for the dock to refract")
    require(r'ProvideLiquidGlassBackdrop\(\s*backdrop = liquidLayerBackdrop,\s*enabled = liquidGlassEnabled,\s*\) \{\s*AnimatedVisibility',
            main_screen, "the dock is a sibling of the recorded content")
    print("PASS: surface styles are gone, Liquid Glass leads Theme, and the dock follows only Liquid Glass.")

    player_controls_screen = read("app/src/main/java/com/quantummpv/app/ui/preferences/PlayerControlsPreferencesScreen.kt")
    require(r'appearancePrefs\.resetPlayerLayoutToDefault\(\)[\s\S]{0,200}playerPrefs\.showControlsDrawer\.set\(true\)',
            player_controls_screen, "Restore classic layout brings back the full legacy button set and the controls drawer")
    require(r'pref_layout_restore_classic', searchable_preferences, "Restore classic layout is searchable")
    require(r'pref_layout_restore_classic', search_navigation, "Restore classic layout has a search anchor")
    print("PASS: the classic player layout can be restored from Player controls settings.")

    require(r'if \(appTheme == AppTheme\.Aurora && !isSelected\)', video_card,
            "every unselected Aurora card keeps its gradient")
    require(r'\.clip\(cardShape\)\s*\.background\(selectionContainerColor\)', video_card,
            "selected cards retain their selection color and shape")
    # Both sheets use the shared PlayerSheet, whose surface paints behind the navigation bar and pads inside it.
    for sheet in (audio_properties_sheet, equalizer_sheet):
        require(r'\bPlayerSheet\(', sheet, "modal sheet uses the shared inset-aware sheet")
    require(
        r'safeDrawing\.only\(WindowInsetsSides\.Top \+ WindowInsetsSides\.Horizontal\)[\s\S]*?'
        r'ResponsiveSheetContent\([\s\S]{0,200}windowInsetsPadding\(WindowInsets\.safeDrawing\.only\(WindowInsetsSides\.Bottom\)\)',
        read("app/src/main/java/com/quantummpv/app/presentation/components/PlayerSheet.kt"),
        "sheet background paints behind the navigation-bar inset",
    )
    print("PASS: VideoCard keeps selection, Aurora gradients, and card shape.")

    subtitle_installer = read("app/src/main/java/com/quantummpv/app/ui/player/SubtitleFontInstaller.kt")
    mpv_view = read("app/src/main/java/com/quantummpv/app/ui/player/MPVView.kt")
    native_checks = read("tools/test_native_artifacts.py")
    require(r'FONT_SHA256\s*=\s*"[0-9a-f]{64}"', subtitle_installer, "pinned Unicode fallback font checksum")
    require(r'SubtitleFontInstaller\.install\(context\)\s+MpvOsdFont\.ensureInstalled', mpv_view,
            "Unicode fallback installed before mpv font discovery")
    require(r'GoNotoCurrent-Regular\.ttf', native_checks, "subtitle-font artifact regression test")
    print("PASS: multilingual subtitle fallback remains pinned, installed, and checked by CI.")

    require(r'forceRtlSubtitles\s*=\s*preferenceStore\.getBoolean\("sub_force_rtl",\s*false\)',
            read("app/src/main/java/com/quantummpv/app/preferences/SubtitlesPreferences.kt"),
            "persisted RTL bidi-compatibility subtitle setting")
    require(r'sub-vsfilter-bidi-compat', mpv_view, "mpv bidi compatibility option remains wired")
    require(r'player_sheets_sub_force_rtl_title', strings, "RTL subtitle compatibility label remains available")
    print("PASS: RTL bidi compatibility remains available for right-to-left/script edge cases.")

    osd_font = read("app/src/main/java/com/quantummpv/app/ui/player/MpvOsdFont.kt")
    require(r'MpvOsdFont\.ensureInstalled\(context\)', mpv_view,
            "bundled OSD font is installed before player initialization")
    require(r'configuredDirectory\s*=\s*configured,[\s\S]{0,500}fileName\s*=\s*MpvOsdFont\.FONT_FILE_NAME',
            mpv_view, "OSD font is mirrored into mpv.conf-selected font directories")
    require(r'FONT_SHA256\s*=\s*"[0-9a-f]{64}"', osd_font, "bundled OSD font content verification")
    require(r'"osd-font"', read("app/src/main/java/com/quantummpv/app/preferences/MpvConfigOverride.kt"),
            "mpv.conf remains authoritative for OSD font configuration")
    print("PASS: OSD font choice is installed with integrity verification and respects mpv.conf ownership.")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except AssertionError as error:
        print(f"FAIL: {error}", file=sys.stderr)
        raise SystemExit(1)
