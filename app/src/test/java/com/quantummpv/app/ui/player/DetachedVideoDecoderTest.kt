package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetachedVideoDecoderTest {
  private val options = mutableMapOf("hwdec" to "mediacodec-copy", "vd-lavc-skipframe" to "default")

  private fun write(failing: Set<String> = emptySet()): (String, String) -> Unit =
    { option, value ->
      if (option in failing) error("native failure")
      options[option] = value
    }

  @Test
  fun switchesAndRestoresBothOptions() {
    val saved = DetachedVideoDecoder.switch({ false }, options::get, write())!!
    assertEquals(mapOf("hwdec" to "no", "vd-lavc-skipframe" to "nonkey"), options)
    assertTrue(DetachedVideoDecoder.restore(saved, write()))
    assertEquals(mapOf("hwdec" to "mediacodec-copy", "vd-lavc-skipframe" to "default"), options)
  }

  @Test
  fun anOptionOwnedByMpvConfIsNeverTouched() {
    val saved = DetachedVideoDecoder.switch({ it == "hwdec" }, options::get, write())!!
    assertNull(saved.hwdec)
    assertEquals("mediacodec-copy", options["hwdec"])
    assertEquals("nonkey", options["vd-lavc-skipframe"])
    assertNull(DetachedVideoDecoder.switch({ true }, options::get, write()))
  }

  @Test
  fun aFailedSwitchIsNotRestoredOverTheUsersValue() {
    val saved = DetachedVideoDecoder.switch({ false }, options::get, write(failing = setOf("vd-lavc-skipframe")))!!
    assertNull(saved.skipFrame)
    assertEquals("mediacodec-copy", saved.hwdec)
  }

  @Test
  fun aFailedRestoreStillRestoresTheOtherOption() {
    val saved = DetachedVideoDecoder.switch({ false }, options::get, write())!!
    assertFalse(DetachedVideoDecoder.restore(saved, write(failing = setOf("vd-lavc-skipframe"))))
    // Hardware decoding comes back even though the skip-frame write failed.
    assertEquals("mediacodec-copy", options["hwdec"])
  }
}
