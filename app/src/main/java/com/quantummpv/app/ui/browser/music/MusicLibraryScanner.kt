/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.browser.music

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object MusicLibraryScanner {
  private const val TAG = "MusicLibraryScanner"
  private val ALBUM_ART_BASE_URI = Uri.parse("content://media/external/audio/albumart")

  suspend fun scanSongs(context: Context): List<MusicSong> = withContext(Dispatchers.IO) {
    val songs = mutableListOf<MusicSong>()
    val projection = arrayOf(
      MediaStore.Audio.Media._ID,
      MediaStore.Audio.Media.TITLE,
      MediaStore.Audio.Media.ARTIST,
      MediaStore.Audio.Media.ALBUM,
      MediaStore.Audio.Media.ALBUM_ID,
      MediaStore.Audio.Media.DURATION,
      MediaStore.Audio.Media.DATA,
      MediaStore.Audio.Media.DATE_ADDED,
      MediaStore.Audio.Media.TRACK,
      MediaStore.Audio.Media.YEAR,
      MediaStore.Audio.Media.SIZE
    )

    val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} > 1000"
    val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

    try {
      context.contentResolver.query(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        projection,
        selection,
        null,
        sortOrder
      )?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
        val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
        val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
        val trackCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
        val yearCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
        val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)

        while (cursor.moveToNext()) {
          val id = cursor.getLong(idCol)
          val path = cursor.getString(dataCol) ?: continue
          val size = cursor.getLong(sizeCol)
          val duration = cursor.getLong(durationCol)
          val file = File(path)
          val fileExists = try { file.exists() } catch (_: Exception) { false }
          if (!fileExists && size <= 0L && duration <= 0L) continue

          val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
          val indexedArtist = cursor.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" }
          val indexedAlbum = cursor.getString(albumCol)?.takeIf { it.isNotBlank() && it != "<unknown>" }
          // MediaStore does not parse Matroska tags: a .mka file arrives without an artist and with
          // its folder name as the album (mpvRx 64e2333f). Read the file's own tags for those.
          val tags =
            if (MatroskaAudioTagReader.isMatroska(path) &&
              (indexedArtist == null || indexedAlbum == null || indexedAlbum.equals(file.parentFile?.name, ignoreCase = true))
            ) {
              matroskaTags(context, contentUri, file, size)
            } else {
              null
            }
          val title = tags?.title ?: cursor.getString(titleCol)?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
          val artist = indexedArtist ?: tags?.artist ?: "Unknown Artist"
          val album = tags?.album ?: indexedAlbum ?: "Unknown Album"
          val mediaStoreAlbumId = cursor.getLong(albumIdCol)
          // An album named by the file's tags is grouped by that name, not by MediaStore's folder album.
          val albumId = if (tags?.album == null) mediaStoreAlbumId else 0L
          val dateAdded = cursor.getLong(dateAddedCol)
          val track = cursor.getInt(trackCol).takeIf { it > 0 } ?: tags?.trackNumber ?: 0
          val year = cursor.getInt(yearCol).takeIf { it > 0 } ?: tags?.year ?: 0

          val albumArtUri =
            if (mediaStoreAlbumId > 0) ContentUris.withAppendedId(ALBUM_ART_BASE_URI, mediaStoreAlbumId) else null

          songs.add(
            MusicSong(
              id = id,
              title = title,
              artist = artist,
              album = album,
              albumId = albumId,
              durationMs = duration,
              path = path,
              uri = contentUri,
              dateAdded = dateAdded,
              trackNumber = track,
              year = year,
              albumArtUri = albumArtUri,
              size = size
            )
          )
        }
      }
    } catch (e: Exception) {
      Log.e(TAG, "Error scanning songs from MediaStore", e)
    }

    songs
  }

  // Tags read from .mka files, per path with the size and mtime they were read at, so an edited
  // file replaces its entry; the 512 most recently used paths are kept.
  private val matroskaTagCache =
    object : LinkedHashMap<String, Pair<String, MatroskaAudioTags>>(64, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, MatroskaAudioTags>>): Boolean =
        size > MATROSKA_TAG_CACHE_SIZE
    }
  private val noMatroskaTags = MatroskaAudioTags()
  private const val MATROSKA_TAG_CACHE_SIZE = 512

  private fun matroskaTags(
    context: Context,
    uri: Uri,
    file: File,
    size: Long,
  ): MatroskaAudioTags? {
    val stamp = "$size|${file.lastModified()}"
    synchronized(matroskaTagCache) { matroskaTagCache[file.path] }?.takeIf { it.first == stamp }?.let { (_, tags) ->
      return tags.takeIf { it !== noMatroskaTags }
    }
    val tags = MatroskaAudioTagReader.read(context, uri, file.path) ?: noMatroskaTags
    synchronized(matroskaTagCache) { matroskaTagCache[file.path] = stamp to tags }
    return tags.takeIf { it !== noMatroskaTags }
  }

  suspend fun scanAlbums(context: Context, songs: List<MusicSong>): List<MusicAlbum> = withContext(Dispatchers.IO) {
    if (songs.isNotEmpty()) {
      // Group songs by albumId/album title for exact matching
      songs.groupBy { if (it.albumId > 0) it.albumId else it.album.hashCode().toLong() }
        .map { (albumId, albumSongs) ->
          val firstSong = albumSongs.first()
          MusicAlbum(
            id = albumId,
            title = firstSong.album,
            artist = firstSong.artist,
            songCount = albumSongs.size,
            year = albumSongs.maxOfOrNull { it.year } ?: 0,
            albumArtUri = firstSong.albumArtUri
          )
        }
        .sortedBy { it.title.lowercase() }
    } else {
      emptyList()
    }
  }

  suspend fun scanArtists(context: Context, songs: List<MusicSong>): List<MusicArtist> = withContext(Dispatchers.IO) {
    if (songs.isNotEmpty()) {
      songs.groupBy { it.artist.lowercase().trim() }
        .map { (_, artistSongs) ->
          val firstSong = artistSongs.first()
          val albumCount = artistSongs.map { it.albumId }.distinct().size
          MusicArtist(
            id = firstSong.artist.hashCode().toLong(),
            name = firstSong.artist,
            songCount = artistSongs.size,
            albumCount = albumCount
          )
        }
        .sortedBy { it.name.lowercase() }
    } else {
      emptyList()
    }
  }
}
