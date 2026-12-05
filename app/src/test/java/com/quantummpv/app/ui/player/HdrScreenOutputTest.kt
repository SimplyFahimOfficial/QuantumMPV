package com.quantummpv.app.ui.player

import com.quantummpv.app.domain.hdr.HdrToysProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** HDR screen modes, including Linear Passthrough (mpvRx d9bbe4fe). */
class HdrScreenOutputTest {
  private fun settings(
    mode: HdrScreenMode,
    pipelineReady: Boolean = true,
    boost: Boolean = false,
    peak: Int = 1000,
  ) = hdrScreenOutputSettings(mode, pipelineReady, boost, peak).toMap()

  @Test
  fun everyModeWritesTheSameCompleteSetOfOptions() {
    val keys = settings(HdrScreenMode.OFF).keys
    HdrScreenMode.entries.forEach { mode -> assertEquals(mode.name, keys, settings(mode).keys) }
  }

  @Test
  fun linearPassthroughSendsPqAtTheDisplayPeakAndHintsTheDisplay() {
    val passthrough = settings(HdrScreenMode.LINEAR_PASSTHROUGH, peak = 800)
    assertEquals("yes", passthrough["target-colorspace-hint"])
    assertEquals("bt.2020", passthrough["target-prim"])
    assertEquals("pq", passthrough["target-trc"])
    assertEquals("no", passthrough["inverse-tone-mapping"])
    assertEquals(
      "auto_exposure_limit_positive=1.02,contrast_ratio=1000000,reference_white=800",
      passthrough["glsl-shader-opts"],
    )
  }

  @Test
  fun theExistingModesAreUnchanged() {
    // The SDR hdr-toys modes must not get a second HDR transform or a display peak.
    val pq = settings(HdrScreenMode.BT_2100_PQ, peak = 800)
    assertEquals("no", pq["target-colorspace-hint"])
    assertEquals("auto_exposure_limit_positive=1.02", pq["glsl-shader-opts"])
    assertEquals("", settings(HdrScreenMode.BT_2020, peak = 800)["glsl-shader-opts"])
    // Linear HDR keeps the user's "boost SDR" switch instead of upstream's fixed inverse tone mapping.
    assertEquals("no", settings(HdrScreenMode.LINEAR)["inverse-tone-mapping"])
    assertEquals("yes", settings(HdrScreenMode.LINEAR, boost = true)["inverse-tone-mapping"])
  }

  @Test
  fun aModeWhoseRendererIsMissingFallsBackToOff() {
    assertEquals(settings(HdrScreenMode.OFF), settings(HdrScreenMode.LINEAR_PASSTHROUGH, pipelineReady = false))
  }

  @Test
  fun eachRendererOnlyRunsTheModesItCan() {
    fun supported(
      vo: String,
      api: String,
    ) = HdrScreenMode.selectableModes.filter { it.isSupportedBy(vo, api) }.toSet()

    assertEquals(HdrScreenMode.selectableModes.toSet(), supported("gpu-next", "vulkan"))
    // Sending HDR to the display itself needs Vulkan.
    assertEquals(
      setOf(HdrScreenMode.BT_2100_PQ, HdrScreenMode.BT_2100_HLG, HdrScreenMode.BT_2020),
      supported("gpu-next", "opengl"),
    )
    // Astra has more parameters than the legacy renderer's limit of 16, so its modes cannot load there.
    assertEquals(setOf(HdrScreenMode.BT_2020), supported("gpu", "opengl"))
    val astraParameters =
      File("src/main/assets/shaders/hdr-toys/tone-mapping/astra.glsl").readLines().count { it.startsWith("//!PARAM ") }
    assertTrue("Astra now fits the legacy renderer; its modes can be offered there", astraParameters > 16)
  }

  @Test
  fun aModeTheRendererCannotRunIsReplacedByOneItCan() {
    HdrScreenMode.entries.forEach { mode ->
      listOf("gpu-next" to "vulkan", "gpu-next" to "opengl", "gpu" to "opengl").forEach { (vo, api) ->
        assertTrue("$mode on $vo/$api", mode.resolveForRenderer(vo, api).isSupportedBy(vo, api))
      }
    }
    assertEquals(HdrScreenMode.LINEAR_PASSTHROUGH, HdrScreenMode.LINEAR_PASSTHROUGH.resolveForRenderer("gpu-next", "vulkan"))
    assertEquals(HdrScreenMode.BT_2020, HdrScreenMode.LINEAR_PASSTHROUGH.resolveForRenderer("gpu-next", "opengl"))
    assertEquals(HdrScreenMode.BT_2020, HdrScreenMode.BT_2100_PQ.resolveForRenderer("gpu", "opengl"))
    assertEquals(HdrScreenMode.OFF, HdrScreenMode.OFF.resolveForRenderer("gpu", "opengl"))
  }

  @Test
  fun displayPeakIsLimitedToWhatReferenceWhiteAllows() {
    assertEquals(600, hdrToysDisplayPeakNits(600f))
    assertEquals(1000, hdrToysDisplayPeakNits(1600f))
    // No HDR peak reported, or one at or below SDR reference white: hdr-toys' own default.
    assertEquals(1000, hdrToysDisplayPeakNits(null))
    assertEquals(1000, hdrToysDisplayPeakNits(Float.NaN))
    assertEquals(1000, hdrToysDisplayPeakNits(100f))
  }

  @Test
  fun everyProfileShaderIsBundledAndDeclaresTheOptionsItIsGiven() {
    val shaders = File("src/main/assets/shaders")
    HdrToysProfile.entries.forEach { profile ->
      val sources = profile.shaderPaths.map { File(shaders, it).also { file -> assertTrue("$it missing", file.isFile) }.readText() }
      profile.shaderOptionsValue(1000).split(',').filter { it.isNotEmpty() }.forEach { option ->
        val name = option.substringBefore('=')
        assertTrue("${profile.name}: no shader declares $name", sources.any { "//!PARAM $name\n" in it })
      }
    }
  }
}
