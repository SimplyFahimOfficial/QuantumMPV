/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.player

/** Hardware decoding choices offered by the TV decoder picker, in display order. */
enum class TvDecoderChoice(val label: String, val mpvValue: String) {
  HARDWARE_PLUS("HW+", "mediacodec"),
  HARDWARE("HW", "mediacodec-copy"),
  SOFTWARE("SW", "no"),
  AUTO("Auto", "auto-safe"),
}

/** Remote key scrubbing with independent step size (1–120 s) and hold-to-repeat acceleration. */
data class TvScrubPolicy(
  val stepSeconds: Int = 10,
  val initialRepeatDelayMs: Long = 400L,
  val minRepeatIntervalMs: Long = 80L,
  val repeatDecay: Float = 0.75f,
) {
  fun clampedStep(seconds: Int): Int = seconds.coerceIn(1, 120)

  /** Delay before the first repeat and the interval used for the next repeat after [repeatCount] repeats. */
  fun repeatDelayMs(repeatCount: Int): Long {
    var interval = initialRepeatDelayMs.toFloat()
    repeat( repeatCount.coerceAtLeast(0)) { interval *= repeatDecay }
    return interval.toLong().coerceAtLeast(minRepeatIntervalMs)
  }

  /** Direction is -1 for left/rewind and +1 for right/fast-forward; a repeat nudges the delta. */
  fun stepDelta(direction: Int, repeatCount: Int): Int {
    if (direction == 0) return 0
    val step = clampedStep(stepSeconds)
    val multiplier = 1 + repeatCount.coerceAtLeast(0) / 4
    return (if (direction < 0) -1 else 1) * step * multiplier
  }

  fun targetSeconds(positionSeconds: Int, direction: Int, repeatCount: Int, durationSeconds: Int): Int {
    val target = positionSeconds + stepDelta(direction, repeatCount)
    return if (durationSeconds > 0) target.coerceIn(0, durationSeconds) else target.coerceAtLeast(0)
  }
}

/** TV D-pad decoder picker backed by the existing hwdec preference and renderer capability. */
object TvDecoderPickerPolicy {
  fun availableChoices(canUseDirectMediaCodec: Boolean): List<TvDecoderChoice> =
    TvDecoderChoice.entries.filter { it != TvDecoderChoice.HARDWARE_PLUS || canUseDirectMediaCodec }

  fun currentChoice(
    hardwareDecodingEnabled: Boolean,
    canUseDirectMediaCodec: Boolean,
  ): TvDecoderChoice =
    when {
      !hardwareDecodingEnabled -> TvDecoderChoice.SOFTWARE
      canUseDirectMediaCodec -> TvDecoderChoice.HARDWARE_PLUS
      else -> TvDecoderChoice.HARDWARE
    }

  fun hwdecValue(
    choice: TvDecoderChoice,
    canUseDirectMediaCodec: Boolean,
  ): String =
    when (choice) {
      TvDecoderChoice.HARDWARE_PLUS ->
        if (canUseDirectMediaCodec) "mediacodec,mediacodec-copy,no" else "mediacodec-copy,no"
      TvDecoderChoice.HARDWARE -> "mediacodec-copy,no"
      TvDecoderChoice.SOFTWARE -> "no"
      TvDecoderChoice.AUTO -> "auto-safe"
    }

  /** D-pad left/right cycling over the available choices; unknown values start from the first. */
  fun step(
    current: TvDecoderChoice,
    direction: Int,
    canUseDirectMediaCodec: Boolean,
  ): TvDecoderChoice {
    val choices = availableChoices(canUseDirectMediaCodec)
    if (choices.isEmpty()) return current
    val index = choices.indexOf(current).takeIf { it >= 0 } ?: 0
    val delta = direction.coerceIn(-1, 1)
    return choices[((index + delta) % choices.size + choices.size) % choices.size]
  }

  /** Auto keeps the existing hardware decoding switches untouched; the explicit modes update both. */
  fun updatesHardwareDecoding(choice: TvDecoderChoice): Boolean = choice != TvDecoderChoice.AUTO

  /** The try_hw_dec / mediacodec_embed switch pair a choice maps to, or null for AUTO. */
  data class DecoderSwitches(
    val hardwareDecodingEnabled: Boolean,
    val embedsDecoder: Boolean,
  )

  fun switchesFor(choice: TvDecoderChoice): DecoderSwitches? =
    when (choice) {
      TvDecoderChoice.HARDWARE_PLUS -> DecoderSwitches(hardwareDecodingEnabled = true, embedsDecoder = true)
      TvDecoderChoice.HARDWARE -> DecoderSwitches(hardwareDecodingEnabled = true, embedsDecoder = false)
      TvDecoderChoice.SOFTWARE -> DecoderSwitches(hardwareDecodingEnabled = false, embedsDecoder = false)
      TvDecoderChoice.AUTO -> null
    }

  /** Display label for the current choice. */
  fun describe(choice: TvDecoderChoice): String = choice.label

  /** Restores the picker choice from the persisted switches; direct embed counts only when usable. */
  fun currentChoice(
    hardwareDecodingEnabled: Boolean,
    embedsDecoder: Boolean,
    canUseDirectMediaCodec: Boolean,
  ): TvDecoderChoice =
    when {
      !hardwareDecodingEnabled -> TvDecoderChoice.SOFTWARE
      embedsDecoder && canUseDirectMediaCodec -> TvDecoderChoice.HARDWARE_PLUS
      else -> TvDecoderChoice.HARDWARE
    }
}

/** TV settings eligibility: which entries are reachable without a touch screen and still focusable. */
object TvSettingsPolicy {
  data class Entry(
    val id: String,
    val requiresPlayback: Boolean = false,
    val requiresTouchOnlyGesture: Boolean = false,
    val visible: Boolean = true,
  )

  fun eligible(entries: List<Entry>, isPlaying: Boolean): List<Entry> =
    entries.filter { entry ->
      entry.visible &&
        (!entry.requiresPlayback || isPlaying) &&
        !entry.requiresTouchOnlyGesture
    }

  /** Returns the index to focus after a list refresh, keeping the previous item when it still exists. */
  fun restoreFocus(previousId: String?, entries: List<Entry>): Int {
    if (entries.isEmpty()) return -1
    val index = entries.indexOfFirst { it.id == previousId }
    return if (index >= 0) index else 0
  }

  /** Moves an entry by a D-pad reorder step, clamped to the list bounds. */
  fun moveEntry(
    entries: List<Entry>,
    fromIndex: Int,
    delta: Int,
  ): List<Entry> {
    if (fromIndex !in entries.indices || delta == 0) return entries
    val target = (fromIndex + delta).coerceIn(entries.indices)
    if (target == fromIndex) return entries
    val reordered = entries.toMutableList()
    val moved = reordered.removeAt(fromIndex)
    reordered.add(target, moved)
    return reordered
  }
}
