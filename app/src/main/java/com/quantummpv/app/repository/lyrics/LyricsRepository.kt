/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.repository.lyrics

import android.content.Context
import android.util.Log
import android.util.LruCache
import com.quantummpv.app.data.lyrics.ExtraLyricsProviders
import com.quantummpv.app.data.lyrics.LrcLibApiService
import com.quantummpv.app.data.lyrics.LrcLibResponse
import com.quantummpv.app.data.lyrics.LyricsTrackMatcher
import com.quantummpv.app.data.lyrics.TrackRef
import com.quantummpv.app.domain.lyrics.Lyrics
import com.quantummpv.app.domain.lyrics.LyricsSourceType
import com.quantummpv.app.utils.media.EmbeddedLyricsExtractor
import com.quantummpv.app.utils.media.LyricsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class LyricsResult(
  val embeddedLyrics: Lyrics? = null,
  val onlineLyrics: Lyrics? = null,
  val activeLyrics: Lyrics? = null,
  val selectedSource: LyricsSourceType = LyricsSourceType.EMBEDDED,
  val availableSources: List<LyricsSourceType> = emptyList(),
  /** Whether the user has saved their own edit of this track's lyrics. */
  val hasSavedEdits: Boolean = false,
)

class LyricsRepository(
  private val context: Context,
  private val lrcLibApiService: LrcLibApiService,
  private val extraProviders: ExtraLyricsProviders,
  private val audioPreferences: com.quantummpv.app.preferences.AudioPreferences,
) {
  companion object {
    private const val TAG = "LyricsRepository"
    private val BRACKETED_REGEX = Regex("""[\(\[\{\uFF08\uFF3B\uFF5B\u3010\u300E\u300C\u3014\u3008\u300A]([^)\]\}\uFF09\uFF3D\uFF5D\u3011\u300F\u300D\u3015\u3009\u300B]*)[\)\]\}\uFF09\uFF3D\uFF5D\u3011\u300F\u300D\u3015\u3009\u300B]""")
    private val TRACK_NO_REGEX = Regex("""^\s*\d{1,3}\s*[\._-]\s+""")
    private val YOUTUBE_ID_REGEX = Regex("""\s*\[[a-zA-Z0-9_-]{6,16}\]\s*$""")
    private val MEDIA_EXT_REGEX = Regex("""\.(mp3|flac|m4a|aac|wav|ogg|opus|wma|alac|ape|mp4|mkv|webm|avi|mov|flv|wmv|m4v|3gp|ts)$""", RegexOption.IGNORE_CASE)
    private val YOUTUBE_NOISE_REGEX = Regex("""(?i)\b(official\s+(music\s+)?video|official\s+audio|official\s+lyric\s+video|lyric\s+video|lyrics\s+video|lyrical\s+video|full\s+song\s+lyrics|full\s+song|full\s+video|video\s+song|music\s+video|lyrical|lyrics|audio|visualizer|remastered|remaster|4k|hd|8k|mv)\b""")
    private val SEGMENT_DELIMITER_REGEX = Regex("""\s*[|｜¦/／]\s*""")
    private val HYPHEN_DELIMITER_REGEX = Regex("""\s*[-–—－]\s*""")
    private val UNKNOWN_ARTISTS = setOf("", "unknown", "unknown artist", "<unknown>", "various artists", "various")
    private const val MAX_ONLINE_LOOKUP_ATTEMPTS = 8
  }

  private val editedLyricsStore = EditedLyricsStore(File(context.filesDir, "lyrics/edited-v1"))

  // Per track: bumped after every edit or restore of that track. A load that started before the bump
  // must not cache its now-stale result. Guarded by editLock, which also covers the cache write.
  private val editRevisions = HashMap<String, Long>()
  private val editLock = Any()

  // Cache by media path -> LyricsResult
  private val cache = LruCache<String, LyricsResult>(64)

  private fun cleanTitle(title: String): String {
    return title
      .replace(MEDIA_EXT_REGEX, "")
      .replace(YOUTUBE_ID_REGEX, "")
      .replace(TRACK_NO_REGEX, "")
      .trim()
  }

  private fun superCleanTitle(title: String): String {
    val step1 = cleanTitle(title)
    val firstSeg = step1.split(SEGMENT_DELIMITER_REGEX).firstOrNull()?.trim().orEmpty().ifBlank { step1 }
    val step2 = BRACKETED_REGEX.replace(firstSeg, "").trim()
    val step3 = step2.split(" feat.", " ft.", " featuring", " Feat.", " Ft.", " feat ", " ft ").first().trim()
    val step4 = YOUTUBE_NOISE_REGEX.replace(step3, "").trim()
    return step4.ifBlank { step3.ifBlank { step1 } }
  }

  private fun cleanArtist(artist: String?): String {
    val raw = artist?.trim().orEmpty()
    if (raw.lowercase() in UNKNOWN_ARTISTS) return ""
    return raw.split(" feat.", " ft.", " featuring", " Feat.", " Ft.", " feat ", " ft ").first().trim()
  }

  private fun isLikelyChannelOrLabel(artist: String?): Boolean {
    val lower = artist?.trim().orEmpty().lowercase()
    if (lower.isBlank() || lower in UNKNOWN_ARTISTS) return true
    return lower.endsWith(" music") || lower.endsWith(" records") ||
      lower.endsWith(" official") || lower.endsWith(" entertainment") ||
      lower.endsWith(" channel") || lower.endsWith(" series") ||
      lower.endsWith(" films") || lower.endsWith(" company") ||
      lower.endsWith(" vevo") || lower.contains("t-series") ||
      lower.contains("tseries") || lower.contains("saregama") ||
      lower.contains("zee music") || lower.contains("sony music") ||
      lower.contains("tips official") || lower.contains("yrf") ||
      lower.contains("speed records") || lower.contains("geet mp3") ||
      lower.contains("desire music") || lower.contains("lofi girl") ||
      lower.contains("aditya music") || lower.contains("lahari music")
  }

  suspend fun loadLyricsForTrack(
    mediaPath: String,
    title: String?,
    artist: String?,
    durationSeconds: Int = 0,
    forceRefresh: Boolean = false,
    // Edits are keyed by a stable source identity; mpv's path can change between opens.
    editKey: String = mediaPath,
  ): LyricsResult = withContext(Dispatchers.IO) {
    if (!forceRefresh) {
      cache.get(editKey)?.let { return@withContext it }
    }
    val revision = synchronized(editLock) { editRevisions[editKey] ?: 0L }

    Log.d(TAG, "Loading lyrics for: $title by $artist ($mediaPath)")

    // 1. The user's own edit wins; an unreadable edit is kept on disk and the original is shown,
    // so the editor can still replace or restore it.
    val edited =
      runCatching { editedLyricsStore.read(editKey) }
        .onFailure { Log.w(TAG, "Saved lyric edits could not be read", it) }
        .getOrNull()
    val embedded = edited ?: EmbeddedLyricsExtractor.extractEmbeddedLyrics(context, mediaPath)

    // 2. Fetch online lyrics from LRCLIB
    val online = fetchOnlineLyrics(title, artist, durationSeconds)

    // 3. Determine available sources and default preference (Embedded first if available)
    val sources = mutableListOf<LyricsSourceType>()
    if (embedded != null && embedded.isValid()) {
      sources.add(if (embedded.sourceType == LyricsSourceType.LOCAL) LyricsSourceType.LOCAL else LyricsSourceType.EMBEDDED)
    }
    if (online != null && online.isValid()) {
      sources.add(LyricsSourceType.ONLINE)
    }

    val defaultSelected = when {
      embedded != null && embedded.isValid() -> embedded.sourceType
      online != null && online.isValid() -> LyricsSourceType.ONLINE
      else -> LyricsSourceType.EMBEDDED
    }

    val active = when (defaultSelected) {
      LyricsSourceType.EMBEDDED, LyricsSourceType.LOCAL -> embedded ?: online
      LyricsSourceType.ONLINE -> online ?: embedded
    }

    val result = LyricsResult(
      embeddedLyrics = embedded,
      onlineLyrics = online,
      activeLyrics = active,
      selectedSource = defaultSelected,
      availableSources = sources.distinct(),
      hasSavedEdits = editedLyricsStore.contains(editKey),
    )

    synchronized(editLock) {
      if ((editRevisions[editKey] ?: 0L) == revision) cache.put(editKey, result)
    }
    result
  }

  suspend fun fetchOnlineLyrics(
    rawTitle: String?,
    rawArtist: String?,
    durationSeconds: Int = 0,
  ): Lyrics? = withContext(Dispatchers.IO) {
    if (rawTitle.isNullOrBlank()) return@withContext null

    val baseTitle = cleanTitle(rawTitle)
    val segments = baseTitle.split(SEGMENT_DELIMITER_REGEX).map { it.trim() }.filter { it.isNotBlank() }
    val firstSeg = segments.firstOrNull() ?: baseTitle
    val primaryTitle = superCleanTitle(firstSeg)

    val cleanRawArtist = cleanArtist(rawArtist)
    val isChannel = isLikelyChannelOrLabel(cleanRawArtist)
    val validMetadataArtist = if (!isChannel) cleanRawArtist else ""

    val attempted = mutableSetOf<String>()

    fun matchesRequestedTrack(resp: LrcLibResponse, ref: TrackRef): Boolean {
      if (resp.name.isBlank() && resp.artistName.isBlank()) return true
      return LyricsTrackMatcher.matches(
        ref = ref,
        title = resp.name,
        artist = resp.artistName,
        durationSeconds = durationSeconds,
        resultDurationSeconds = resp.duration,
      )
    }

    suspend fun tryGet(track: String, artistName: String): Lyrics? {
      val cleanT = track.trim()
      val cleanA = artistName.trim()
      if (cleanT.isBlank() || cleanA.isBlank()) return null
      val key = "get:$cleanT:$cleanA".lowercase(Locale.ROOT)
      if (attempted.size >= MAX_ONLINE_LOOKUP_ATTEMPTS || !attempted.add(key)) return null
      val resp = lrcLibApiService.getLyrics(
        trackName = cleanT,
        artistName = cleanA,
        duration = if (durationSeconds > 0) durationSeconds else null,
      )
      if (resp != null && matchesRequestedTrack(resp, TrackRef(cleanT, cleanA))) {
        val raw = resp.syncedLyrics ?: resp.plainLyrics
        if (!raw.isNullOrBlank()) {
          val parsed = LyricsUtils.parseLyrics(raw, sourceType = LyricsSourceType.ONLINE)
          if (parsed.isValid()) return parsed
        }
      }
      return null
    }

    suspend fun trySearch(q: String? = null, track: String? = null, artistName: String? = null): Lyrics? {
      val cleanQ = q?.trim()?.takeIf { it.isNotBlank() }
      val cleanT = track?.trim()?.takeIf { it.isNotBlank() }
      val cleanA = artistName?.trim()?.takeIf { it.isNotBlank() }
      if (cleanQ == null && cleanT == null && cleanA == null) return null
      val key = "search:$cleanQ:$cleanT:$cleanA".lowercase(Locale.ROOT)
      if (attempted.size >= MAX_ONLINE_LOOKUP_ATTEMPTS || !attempted.add(key)) return null
      val res = lrcLibApiService.searchLyrics(
        query = cleanQ,
        trackName = cleanT,
        artistName = cleanA,
      )
      val ref = TrackRef(cleanT ?: primaryTitle, cleanA ?: validMetadataArtist)
      return extractBestMatch(res, durationSeconds, ref)
    }

    try {
      // 1. If metadata artist is a real artist (not a YouTube channel/label)
      if (validMetadataArtist.isNotBlank()) {
        tryGet(primaryTitle, validMetadataArtist)?.let { return@withContext it }
        trySearch(track = primaryTitle, artistName = validMetadataArtist)?.let { return@withContext it }
        trySearch(q = "$validMetadataArtist $primaryTitle")?.let { return@withContext it }
      }

      // 2. If first segment contains "Artist - Title" or "Title - Soundtrack"
      if (firstSeg.contains(HYPHEN_DELIMITER_REGEX)) {
        val parts = firstSeg.split(HYPHEN_DELIMITER_REGEX, limit = 2)
        if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
          val p0 = superCleanTitle(parts[0])
          val p1 = superCleanTitle(parts[1])

          // Try p0 as artist, p1 as track (e.g. A.R. Rahman - Raanjhanaa)
          tryGet(p1, p0)?.let { return@withContext it }
          trySearch(track = p1, artistName = p0)?.let { return@withContext it }
          trySearch(q = "$p0 $p1")?.let { return@withContext it }

          // Try p0 as track, p1 as artist/album (e.g. Vaaroon - Mirzapur)
          tryGet(p0, p1)?.let { return@withContext it }
          trySearch(track = p0, artistName = p1)?.let { return@withContext it }
          trySearch(q = "$p0 $p1")?.let { return@withContext it }
          trySearch(track = p0)?.let { return@withContext it }
          trySearch(q = p0)?.let { return@withContext it }
        }
      }

      // 3. Multi-segment artist/album search (e.g. Title ｜ Album ｜ Artists)
      for (otherSeg in segments.drop(1)) {
        val cleanSeg = YOUTUBE_NOISE_REGEX.replace(BRACKETED_REGEX.replace(otherSeg, "").trim(), "").trim()
        if (cleanSeg.isNotBlank() && !isLikelyChannelOrLabel(cleanSeg)) {
          val firstArtist = cleanArtist(cleanSeg)
          if (firstArtist.isNotBlank()) {
            tryGet(primaryTitle, firstArtist)?.let { return@withContext it }
            trySearch(track = primaryTitle, artistName = firstArtist)?.let { return@withContext it }
            trySearch(q = "$primaryTitle $firstArtist")?.let { return@withContext it }
          }
          trySearch(q = "$primaryTitle $cleanSeg")?.let { return@withContext it }
        }
      }

      // 4. Title-only searches (pure song title search without artist constraints)
      trySearch(q = primaryTitle)?.let { return@withContext it }
      trySearch(track = primaryTitle)?.let { return@withContext it }

      // 5. Fallback with raw first segment
      val rawFirstClean = cleanTitle(firstSeg)
      if (rawFirstClean != primaryTitle && rawFirstClean.isNotBlank()) {
        trySearch(q = rawFirstClean)?.let { return@withContext it }
        trySearch(track = rawFirstClean)?.let { return@withContext it }
      }
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (e: Exception) {
      Log.w(TAG, "Failed to fetch online lyrics: ${e.message}")
    }

    // Only with "More lyrics sources" on: each lookup sends the title and artist to those services.
    if (audioPreferences.lyricsMoreSources.get()) {
      val refs = mutableListOf(TrackRef(primaryTitle, validMetadataArtist))
      firstSeg.split(HYPHEN_DELIMITER_REGEX, limit = 2).takeIf { it.size == 2 }?.let { (a, b) ->
        refs += TrackRef(superCleanTitle(b), superCleanTitle(a))
      }
      extraProviders.fetch(refs, durationSeconds)?.let { return@withContext it }
    }

    null
  }

  private fun extractBestMatch(
    responses: List<LrcLibResponse>,
    targetDurationSec: Int = 0,
    ref: TrackRef? = null,
  ): Lyrics? {
    if (responses.isEmpty()) return null
    val withLyrics = responses.filter { !it.syncedLyrics.isNullOrBlank() || !it.plainLyrics.isNullOrBlank() }
    if (withLyrics.isEmpty()) return null
    val candidates =
      if (ref != null && ref.title.isNotBlank()) {
        withLyrics.filter { item ->
          LyricsTrackMatcher.matches(
            ref = ref,
            title = item.name,
            artist = item.artistName,
            durationSeconds = targetDurationSec,
            resultDurationSeconds = item.duration,
          )
        }
      } else {
        withLyrics
      }
    if (candidates.isEmpty()) return null

    val bestMatch = if (targetDurationSec > 0) {
      candidates.minByOrNull { item ->
        val durationDiff = if (item.duration > 0) Math.abs(item.duration - targetDurationSec) else 1000.0
        val syncedPenalty = if (!item.syncedLyrics.isNullOrBlank()) 0.0 else 500.0
        durationDiff + syncedPenalty
      } ?: candidates.first()
    } else {
      candidates.firstOrNull { !it.syncedLyrics.isNullOrBlank() } ?: candidates.first()
    }

    val raw = bestMatch.syncedLyrics ?: bestMatch.plainLyrics ?: return null
    val parsed = LyricsUtils.parseLyrics(raw, sourceType = LyricsSourceType.ONLINE)
    return if (parsed.isValid()) parsed else null
  }

  fun switchSource(editKey: String, sourceType: LyricsSourceType): LyricsResult? {
    val existing = cache.get(editKey) ?: return null
    val newActive = when (sourceType) {
      LyricsSourceType.EMBEDDED, LyricsSourceType.LOCAL -> existing.embeddedLyrics ?: existing.onlineLyrics
      LyricsSourceType.ONLINE -> existing.onlineLyrics ?: existing.embeddedLyrics
    }
    val updated = existing.copy(
      selectedSource = sourceType,
      activeLyrics = newActive,
    )
    cache.put(editKey, updated)
    return updated
  }

  suspend fun saveEditedLyrics(
    editKey: String,
    lyrics: Lyrics,
  ) = withContext(Dispatchers.IO) {
    editedLyricsStore.write(editKey, lyrics)
    // The next load reads the saved file; a stale cached result would hide the edit.
    synchronized(editLock) {
      editRevisions[editKey] = (editRevisions[editKey] ?: 0L) + 1
      cache.remove(editKey)
    }
  }

  suspend fun removeEditedLyrics(editKey: String) =
    withContext(Dispatchers.IO) {
      editedLyricsStore.remove(editKey)
      synchronized(editLock) {
        editRevisions[editKey] = (editRevisions[editKey] ?: 0L) + 1
        cache.remove(editKey)
      }
    }
}
