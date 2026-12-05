package com.quantummpv.app.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** org.json is an Android framework class, so this runs under Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class CustomFilterPresetTest {
  private val night = CustomFilterPreset("Night \"Mode\", 2", -20, 5, 10, -5, 0, 2)
  private val anime = CustomFilterPreset("アニメ", 4, 30, 12, 0, -3, -1)

  @Test
  fun `encode then decode round trips the list in order`() {
    val presets = listOf(night, anime)
    assertEquals(presets, CustomFilterPreset.decodeAll(CustomFilterPreset.encodeAll(presets)))
    assertEquals(emptyList<CustomFilterPreset>(), CustomFilterPreset.decodeAll(CustomFilterPreset.encodeAll(emptyList())))
  }

  @Test
  fun `unreadable stored values decode to an empty list`() {
    listOf("", "   ", "not json", "{\"name\":\"x\"}", "[{\"name\":", "null").forEach { stored ->
      assertTrue(stored, CustomFilterPreset.decodeAll(stored).isEmpty())
    }
  }

  @Test
  fun `malformed entries are skipped and the rest kept`() {
    val stored =
      """
      [
        42,
        null,
        "text",
        {"brightness": 5},
        {"name": "   ", "brightness": 5},
        {"name": "Good", "brightness": 7, "saturation": "oops"},
        {"name": "good", "brightness": 99},
        {"name": "Loud", "brightness": 9999, "sharpness": -500}
      ]
      """.trimIndent()

    val decoded = CustomFilterPreset.decodeAll(stored)

    // Non-numeric values fall back to 0, case-insensitive duplicates keep the first, values are clamped.
    assertEquals(
      listOf(
        CustomFilterPreset("Good", 7, 0, 0, 0, 0, 0),
        CustomFilterPreset("Loud", 100, 0, 0, 0, 0, -10),
      ),
      decoded,
    )
  }

  @Test
  fun `decoding caps the number of presets`() {
    val many = (1..CustomFilterPreset.MAX_PRESETS + 10).map { CustomFilterPreset("P$it", 0, 0, 0, 0, 0, 0) }
    val decoded = CustomFilterPreset.decodeAll(CustomFilterPreset.encodeAll(many))
    assertEquals(many.take(CustomFilterPreset.MAX_PRESETS), decoded)
  }

  @Test
  fun `names are trimmed and capped`() {
    assertEquals("Night", CustomFilterPreset.normalizeName("  Night \n"))
    assertEquals("", CustomFilterPreset.normalizeName("   "))
    val long = "a".repeat(CustomFilterPreset.MAX_NAME_LENGTH + 10)
    assertEquals(CustomFilterPreset.MAX_NAME_LENGTH, CustomFilterPreset.normalizeName(long).length)
    // Cutting at the limit must not leave a trailing space behind.
    assertEquals("a".repeat(23), CustomFilterPreset.normalizeName("a".repeat(23) + " bcd"))
    val stored = "[{\"name\":\"  ${"b".repeat(40)}  \"}]"
    assertEquals("b".repeat(CustomFilterPreset.MAX_NAME_LENGTH), CustomFilterPreset.decodeAll(stored).single().name)
  }

  @Test
  fun `name matching ignores case`() {
    assertTrue(night.hasName("NIGHT \"mode\", 2"))
    assertTrue(!night.hasName("Night"))
  }
}
