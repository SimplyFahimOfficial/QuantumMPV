package com.quantummpv.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FxAmbientShaderBuilderTest {
  private val fxStyles = AmbientStyle.entries - setOf(AmbientStyle.Glow, AmbientStyle.YouTube)

  private fun spec(
    style: AmbientStyle,
    samples: Int,
    sx: Double = 1.78,
    sy: Double = 1.0,
  ): FxAmbientShaderSpec {
    val (_, balanced, _) = ambientPresetsFor(style)
    return FxAmbientShaderSpec(
      style = style,
      scaleX = sx,
      scaleY = sy,
      blurSamples = samples,
      spread = balanced.maxRadius,
      intensity = balanced.glowIntensity,
      satBoost = balanced.satBoost,
      vignetteStrength = 0.5f,
      warmth = 0.3f,
      fadeCurve = balanced.fadeCurve,
      opacity = balanced.opacity,
    )
  }

  @Test
  fun everyFxStyleBuildsAWellFormedHookShader() {
    val dump = System.getenv("AMBIENT_SHADER_DUMP")?.let(::File)?.also { it.mkdirs() }
    for (style in fxStyles) {
      for (samples in listOf(1, 5, 14, 64)) {
        for ((sx, sy) in listOf(1.78 to 1.0, 1.0 to 2.1)) {
          val code = FxAmbientShaderBuilder.build(spec(style, samples, sx, sy))
          val label = "$style samples=$samples scale=$sx,$sy"
          assertTrue(label, code.startsWith("//!HOOK OUTPUT"))
          assertTrue(label, "vec4 hook()" in code)
          assertEquals(label, code.count { it == '{' }, code.count { it == '}' })
          assertEquals(label, code.count { it == '(' }, code.count { it == ')' })
          assertFalse(label, "NaN" in code || "Infinity" in code)
          assertFalse(label, Regex("\\$\\{|\\$[a-zA-Z]").containsMatchIn(code))
          dump?.let { File(it, "${style}_${samples}_${sx}x$sy.glsl".replace(' ', '_')).writeText(code) }
        }
      }
    }
  }

  @Test
  fun styleCannotReuseAnotherStylesShader() {
    val shaders = fxStyles.map { FxAmbientShaderBuilder.build(spec(it, 9)) }
    assertEquals(fxStyles.size, shaders.toSet().size)
  }

  @Test
  fun presetsExistForEveryStyleAndBalancedMatchesItself() {
    for (style in AmbientStyle.entries) {
      val (fast, balanced, hq) = ambientPresetsFor(style)
      assertTrue(matchesGlowPreset(balanced, balanced.blurSamples, balanced.maxRadius, balanced.glowIntensity, balanced.satBoost, balanced.vignetteStrength, balanced.warmth, balanced.fadeCurve, balanced.opacity))
      assertTrue("$style presets must differ", fast != hq)
    }
  }

  @Test
  fun sampleCountsStayInsideEachStyleBudget() {
    // An even request is rounded down, never up: a higher tap count would exceed the thermal cap.
    assertTrue(FxAmbientShaderBuilder.build(spec(AmbientStyle.Echo, 4)).contains("ECHO_WEIGHTS[3]"))
    assertTrue(FxAmbientShaderBuilder.build(spec(AmbientStyle.Mirror, 8)).contains("MIRROR_WEIGHTS[7]"))
    assertTrue(FxAmbientShaderBuilder.build(spec(AmbientStyle.Echo, 99)).contains("ECHO_WEIGHTS[15]"))
    assertEquals(9, ambientSampleRange(AmbientStyle.Mirror).endInclusive)
    assertEquals(3, ambientSampleRange(AmbientStyle.Mirror).start)
  }
}

class PostProcessingCodecTest {
  @Test
  fun roundTripsPresetAndEveryNumericParameter() {
    val original = PostProcessingParams().let { p ->
      p.javaClass.declaredFields.filter { it.type == java.lang.Float.TYPE }.fold(p) { acc, f ->
        f.isAccessible = true
        f.setFloat(acc, 0.25f + (f.name.hashCode() and 0x3F) / 64f)
        acc
      }
    }
    val encoded = PostProcessingCodec.encode(PostProcessingPreset.Cinematic, original)
    val (preset, decoded) = PostProcessingCodec.decode(encoded)
    assertEquals(PostProcessingPreset.Cinematic, preset)
    for (field in original.javaClass.declaredFields) {
      if (field.type != java.lang.Float.TYPE) continue
      field.isAccessible = true
      assertEquals("field ${field.name}", field.getFloat(original), field.getFloat(decoded), 1e-5f)
    }
  }

  @Test
  fun unknownEntriesAndNonFiniteValuesFallBackToDefaults() {
    val (preset, params) = PostProcessingCodec.decode("preset=NoSuch;unknown=5;naturalLuma=NaN;sharpenAmount=0.7")
    assertEquals(PostProcessingPreset.None, preset)
    assertEquals(PostProcessingParams().naturalLuma, params.naturalLuma, 0f)
    assertEquals(0.7f, params.sharpenAmount, 0f)
    val (defaultPreset, defaultParams) = PostProcessingCodec.decode("")
    assertEquals(PostProcessingPreset.None, defaultPreset)
    assertEquals(PostProcessingParams(), defaultParams)
  }
}
