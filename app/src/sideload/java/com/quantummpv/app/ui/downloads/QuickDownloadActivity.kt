/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.quantummpv.app.ui.downloads

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.domain.download.DownloadLocations
import com.quantummpv.app.domain.download.LinkDownloadCoordinator
import com.quantummpv.app.domain.download.YtdlpDownloadEngine
import com.quantummpv.app.ui.components.AppToast
import com.quantummpv.app.ui.theme.MpvrxTheme
import com.quantummpv.app.utils.media.HttpUtils
import org.koin.compose.koinInject

/** Share or "open with" target that queues a download without opening the player. */
class QuickDownloadActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val url = extractUrl(intent)
    if (url == null) {
      finish()
      return
    }
    setContent {
      MpvrxTheme {
        val coordinator = koinInject<LinkDownloadCoordinator>()
        val engine = koinInject<YtdlpDownloadEngine>()
        val locations = koinInject<DownloadLocations>()
        val route = remember { coordinator.routeFor(url) }
        var selected by remember { mutableStateOf(Quality.BEST) }

        // Always asks first: this activity is exported, so another app must not be able to start a download alone.
        Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.quick_download_title)) }) }) { padding ->
          Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(url, style = MaterialTheme.typography.bodySmall, maxLines = 3)
            if (route == LinkDownloadCoordinator.Route.YTDLP) {
              Quality.entries.forEach { quality ->
                Row(
                  modifier =
                    Modifier
                      .fillMaxWidth()
                      .selectable(selected = selected == quality, onClick = { selected = quality })
                      .padding(vertical = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  RadioButton(selected = selected == quality, onClick = null)
                  Text(stringResource(quality.label), Modifier.padding(start = 12.dp))
                }
              }
            }
            Button(
              modifier = Modifier.fillMaxWidth(),
              enabled = route != LinkDownloadCoordinator.Route.UNSUPPORTED,
              onClick = {
                if (route == LinkDownloadCoordinator.Route.YTDLP) {
                  val youTube = HttpUtils.isYouTubeUrl(Uri.parse(url))
                  engine.enqueue(
                    url = url,
                    title = url.substringBefore('?').trimEnd('/').substringAfterLast('/').ifBlank { "download" },
                    directory = locations.linksDir(),
                    formatSelector = selected.selector(youTube),
                    mergeSeparateStreams = youTube && selected != Quality.AUDIO,
                  )
                } else {
                  coordinator.enqueue(url, null)
                }
                AppToast.makeText(this@QuickDownloadActivity, R.string.downloads_started, AppToast.LENGTH_SHORT).show()
                finish()
              },
            ) { Text(stringResource(R.string.downloads_download)) }
          }
        }
      }
    }
  }

  private fun extractUrl(intent: Intent): String? =
    sequenceOf(intent.data?.toString())
      .plus(
        intent
          .getStringExtra(Intent.EXTRA_TEXT)
          .orEmpty()
          .split(Regex("\\s+"))
          .asSequence(),
      ).filterNotNull()
      .firstOrNull { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }

  internal enum class Quality(
    @StringRes val label: Int,
    private val height: Int?,
  ) {
    BEST(R.string.quick_download_best, null),
    P1080(R.string.quick_download_1080, 1080),
    P720(R.string.quick_download_720, 720),
    P480(R.string.quick_download_480, 480),
    AUDIO(R.string.quick_download_audio, null),
    ;

    // No ffmpeg is bundled: YouTube streams are fetched separately and muxed by the app, other sites as one file.
    fun selector(separateStreams: Boolean): String {
      val limit = height?.let { "[height<=$it]" }.orEmpty()
      return when {
        this == AUDIO -> "bestaudio[ext=m4a]/bestaudio/best"
        separateStreams -> "bestvideo[vcodec^=avc1]$limit/bestvideo$limit,bestaudio[ext=m4a]/bestaudio"
        else -> "best$limit/best"
      }
    }
  }
}
