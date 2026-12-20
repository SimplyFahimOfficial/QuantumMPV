/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.data.lyrics

/** A syllable aligned within a lyric line (enhanced LRC / TTML word timing). */
data class WordTiming(
  val text: String,
  val startMs: Long,
  val endMs: Long,
  val isBacking: Boolean = false,
)

/** One rendered lyric line with optional translation, romanization and word timings kept separate. */
data class LyricLine(
  val startMs: Long,
  val endMs: Long?,
  val text: String,
  val words: List<WordTiming> = emptyList(),
  val backing: List<LyricLine> = emptyList(),
  val translation: String? = null,
  val romanization: String? = null,
  val isRtl: Boolean = false,
)

enum class TranslationMode { REPLACE, DUAL } // dual = original + translation line; replace = translated text only

enum class TimingSource { EDITED, SYNCHRONIZED, PLAIN }

/** Which timing source wins when a track has several: user edits > synced embedded > unsynced text. */
object LyricsTimingPolicy {
  fun precedence(sources: Set<TimingSource>): TimingSource =
    when {
      TimingSource.EDITED in sources -> TimingSource.EDITED
      TimingSource.SYNCHRONIZED in sources -> TimingSource.SYNCHRONIZED
      else -> TimingSource.PLAIN
    }

  private val enhancedTime = Regex("""<(\d+):(\d{2})(?:[.:](\d{1,3}))?>""")
  private val lineTime = Regex("""^\[(\d+):(\d{2})[.:](\d{1,3})\](.*)$""")

  /** Parses enhanced LRC `<mm:ss.xx>` word timing tags into per-word timings. */
  fun parseEnhancedLrcLine(lineStartMs: Long, body: String, lineEndMs: Long? = null): List<WordTiming> {
    val matches = enhancedTime.findAll(body).toList()
    if (matches.isEmpty()) return emptyList()
    val words = ArrayList<WordTiming>()
    val firstTagStart = matches.first().range.first
    val prefix = body.substring(0, firstTagStart).trim()
    if (prefix.isNotEmpty()) {
      val firstAt = toMs(matches.first().groupValues[1], matches.first().groupValues[2], matches.first().groupValues[3])
      words += WordTiming(prefix, lineStartMs, maxOf(firstAt, lineStartMs))
    }
    for ((index, match) in matches.withIndex()) {
      val start = toMs(match.groupValues[1], match.groupValues[2], match.groupValues[3])
      val textStart = match.range.last + 1
      val textEnd = matches.getOrNull(index + 1)?.range?.first ?: body.length
      val text = body.substring(textStart, textEnd).trim()
      if (text.isEmpty()) continue
      val next = matches.getOrNull(index + 1)
      val end = next?.let { toMs(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
        ?: lineEndMs
        ?: (start + 500L)
      words += WordTiming(text, start, maxOf(end, start), isBacking = text.startsWith("(") && text.endsWith(")"))
    }
    return words
  }

  private fun toMs(minutes: String, seconds: String, fraction: String?): Long {
    val fracMs = when (fraction?.length ?: 0) {
      0 -> 0L
      1 -> fraction!!.toLong() * 100L
      2 -> fraction!!.toLong() * 10L
      else -> fraction!!.take(3).toLong()
    }
    return (minutes.toLong() * 60 + seconds.toLong()) * 1000 + fracMs
  }

  /** Parses plain LRC lines, preserving offsets and returning lines sorted by time. */
  fun parseLrc(content: String): List<LyricLine> {
    var offsetMs = 0L
    val result = ArrayList<LyricLine>()
    for (raw in content.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
      val line = raw.trim()
      val offset = Regex("""^\[offset:([+-]?\d+)]$""").find(line)
      if (offset != null) {
        offsetMs = offset.groupValues[1].toLong()
        continue
      }
      val match = lineTime.find(line) ?: continue
      val ms = toMs(match.groupValues[1], match.groupValues[2], match.groupValues[3]) - offsetMs
      val body = match.groupValues[4].trim()
      result += LyricLine(startMs = ms.coerceAtLeast(0), endMs = null, text = body, isRtl = isRtlText(body))
    }
    val sorted = result.sortedBy { it.startMs }
    return sorted.mapIndexed { index, line ->
      if (line.endMs == null) line.copy(endMs = sorted.getOrNull(index + 1)?.startMs) else line
    }
  }

  /** Lightweight RTL script detection for Arabic, Hebrew, Farsi and Urdu blocks. */
  fun isRtlText(text: String): Boolean {
    var rtl = 0
    var ltr = 0
    for (ch in text) {
      when (Character.UnicodeScript.of(ch.code)) {
        Character.UnicodeScript.ARABIC, Character.UnicodeScript.HEBREW -> rtl++
        Character.UnicodeScript.LATIN, Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.DEVANAGARI -> ltr++
        else -> Unit
      }
    }
    return rtl > 0 && rtl >= ltr
  }

  /** Merges translation and romanization into lines by start time without overwriting the original text. */
  fun attachAuxiliary(
    lines: List<LyricLine>,
    translations: Map<Long, String>,
    romanizations: Map<Long, String> = emptyMap(),
    mode: TranslationMode = TranslationMode.DUAL,
  ): List<LyricLine> =
    lines.map { line ->
      val translation = translations[line.startMs]?.takeIf { it.isNotBlank() }
      val romanization = romanizations[line.startMs]?.takeIf { it.isNotBlank() }
      when {
        translation != null && mode == TranslationMode.REPLACE ->
          line.copy(text = translation, translation = null, romanization = romanization)
        else -> line.copy(translation = translation, romanization = romanization)
      }
    }
}

/** TTML lyric parser that keeps backing vocals separate from main lines. */
object TtmlLyricsParser {
  private val pRegex = Regex("""<p\b([^>]*)>(.*?)</p>""", setOf(RegexOption.DOT_MATCHES_ALL))
  private val spanRegex = Regex("""<span\b([^>]*)>(.*?)</span>""", setOf(RegexOption.DOT_MATCHES_ALL))
  private val attrRegex = Regex("([\\w:-]+)\\s*=\\s*\"([^\"]*)\"") 
  private val tagRegex = Regex("""<[^>]+>""")

  fun parse(xml: String): List<LyricLine> {
    if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains("<!ENTITY", ignoreCase = true)) return emptyList()
    val lines = ArrayList<LyricLine>()
    for (match in pRegex.findAll(xml)) {
      val attrs = attrs(match.groupValues[1])
      val begin = parseTime(attrs["begin"]) ?: continue
      val end = parseTime(attrs["end"])
      val inner = match.groupValues[2]
      val backingText = StringBuilder()
      var mainText = inner
      for (span in spanRegex.findAll(inner)) {
        val spanAttrs = attrs(span.groupValues[1])
        val role = spanAttrs["ttm:role"] ?: spanAttrs["role"]
        if (role == "x-bg") {
          backingText.append(stripTags(span.groupValues[2])).append(' ')
          mainText = mainText.replace(span.value, "")
        } else {
          mainText = mainText.replace(span.value, stripTags(span.groupValues[2]))
        }
      }
      val text = stripTags(mainText).trim()
      val backing = backingText.toString().trim()
      if (text.isEmpty() && backing.isEmpty()) continue
      val backingLines = if (backing.isEmpty()) emptyList() else {
        listOf(LyricLine(begin, end, backing, isRtl = LyricsTimingPolicy.isRtlText(backing)))
      }
      lines += LyricLine(begin, end, text, backing = backingLines, isRtl = LyricsTimingPolicy.isRtlText(text.ifEmpty { backing }))
    }
    return lines.sortedBy { it.startMs }
  }

  private fun attrs(source: String): Map<String, String> =
    attrRegex.findAll(source).associate { it.groupValues[1] to it.groupValues[2] }

  private fun stripTags(text: String): String = tagRegex.replace(text, "")

  private fun parseTime(value: String?): Long? {
    if (value == null) return null
    val trimmed = value.trim()
    val clock = Regex("""^(\d+):(\d{2}):(\d{2})[.](\d+)$""").find(trimmed)
    if (clock != null) {
      val g = clock.groupValues
      val ms = (g[4] + "000").take(3).toLong()
      return ((g[1].toLong() * 60 + g[2].toLong()) * 60 + g[3].toLong()) * 1000 + ms
    }
    val unit = Regex("""^(\d+(?:\.\d+)?)(ms|s)$""").find(trimmed) ?: return null
    return if (unit.groupValues[2] == "s") (unit.groupValues[1].toDouble() * 1000).toLong() else unit.groupValues[1].toDouble().toLong()
  }
}
