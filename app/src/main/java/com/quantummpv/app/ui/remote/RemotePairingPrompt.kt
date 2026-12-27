// SPDX-License-Identifier: AGPL-3.0-or-later
package com.quantummpv.app.ui.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.presentation.components.AppAlertDialog
import com.quantummpv.app.presentation.components.AppDialogTextButton
import com.quantummpv.app.remote.TvRemoteServer
import com.quantummpv.app.ui.player.controls.components.rememberTvInitialFocusRequester
import com.quantummpv.app.ui.player.controls.components.tvInitialFocus

/** Shown on Android TV when a phone asks to pair; approve only when the phone shows the same code. */
@Composable
fun RemotePairingPrompt() {
  val request by TvRemoteServer.pairingRequest.collectAsState()
  val pending = request ?: return
  // Focus starts on Deny, so a stray OK press on the TV remote never approves a stranger.
  val denyFocus = rememberTvInitialFocusRequester(requestKey = pending.id)

  AppAlertDialog(
    onDismissRequest = { TvRemoteServer.respondToPairing(pending.id, allow = false) },
    title = { Text(stringResource(R.string.remote_pair_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.remote_pair_message, pending.deviceName))
        Text(
          pending.code.chunked(3).joinToString(" "),
          style = MaterialTheme.typography.displaySmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    },
    confirmButton = {
      AppDialogTextButton(
        onClick = { TvRemoteServer.respondToPairing(pending.id, allow = true) },
      ) {
        Text(stringResource(R.string.remote_pair_allow))
      }
    },
    dismissButton = {
      AppDialogTextButton(
        onClick = { TvRemoteServer.respondToPairing(pending.id, allow = false) },
        modifier = Modifier.tvInitialFocus(denyFocus),
      ) {
        Text(stringResource(R.string.remote_pair_deny))
      }
    },
  )
}
