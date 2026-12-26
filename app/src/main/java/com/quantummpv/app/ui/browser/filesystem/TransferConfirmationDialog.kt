/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.browser.filesystem

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
fun TransferConfirmationDialog(
  summary: TransferSummary?,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  if (summary == null) return
  val action = if (summary.isMove) "Move" else "Copy"
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("$action ${summary.itemCount} item${if (summary.itemCount == 1) "" else "s"}?") },
    text = {
      Text(
        text =
          if (summary.isMove) {
            "${TransferConfirmationPolicy.describe(summary)}. The original selection will be removed after each item is copied."
          } else {
            TransferConfirmationPolicy.describe(summary)
          },
        style = MaterialTheme.typography.bodyMedium,
      )
    },
    confirmButton = { TextButton(onClick = onConfirm) { Text(action) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
