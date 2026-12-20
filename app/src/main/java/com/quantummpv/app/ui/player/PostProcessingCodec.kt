/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

/**
 * Stable text encoding for post-processing selection and every numeric effect parameter.
 * Unknown keys and non-finite values are ignored on decode so older or corrupt saves fall back
 * to defaults instead of breaking playback.
 */
object PostProcessingCodec {
  private const val PRESET_KEY = "preset"

  fun encode(preset: PostProcessingPreset, params: PostProcessingParams): String {
    val map = sortedMapOf<String, String>()
    map[PRESET_KEY] = preset.name
    for (field in params.javaClass.declaredFields) {
      if (field.type == java.lang.Float.TYPE) {
        field.isAccessible = true
        val value = field.getFloat(params)
        if (value.isFinite()) map[field.name] = value.toString()
      }
    }
    return map.entries.joinToString(";") { "${it.key}=${it.value}" }
  }

  fun decode(raw: String): Pair<PostProcessingPreset, PostProcessingParams> {
    val params = PostProcessingParams()
    if (raw.isBlank()) return PostProcessingPreset.None to params
    var preset = PostProcessingPreset.None
    val fields = params.javaClass.declaredFields.associateBy({ it.name }, { it })
    for (entry in raw.split(';')) {
      val separator = entry.indexOf('=')
      if (separator <= 0) continue
      val key = entry.substring(0, separator)
      val value = entry.substring(separator + 1)
      if (key == PRESET_KEY) {
        preset = PostProcessingPreset.entries.firstOrNull { it.name == value } ?: PostProcessingPreset.None
        continue
      }
      val field = fields[key] ?: continue
      if (field.type != java.lang.Float.TYPE) continue
      val parsed = value.toFloatOrNull()?.takeIf { it.isFinite() } ?: continue
      field.isAccessible = true
      field.setFloat(params, parsed)
    }
    return preset to params
  }
}
