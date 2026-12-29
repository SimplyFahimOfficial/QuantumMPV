/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.securefolder

import com.quantummpv.app.ui.components.AppToast as Toast
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.quantummpv.app.preferences.SecureFolderCheck
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.preferences.SecureFolderPreferences
import com.quantummpv.app.presentation.components.ExposedTextDropDownMenu
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import kotlinx.collections.immutable.toImmutableList
import com.quantummpv.app.presentation.components.AppAlertDialog as AlertDialog
import com.quantummpv.app.presentation.components.AppDialogTextButton as TextButton
import com.quantummpv.app.presentation.components.AppTextField as OutlinedTextField

/**
 * "Change PIN" and "Change Security Question" dialogs for the Secure Folder overflow menu /
 * Preferences row (Step 5 wires the Preferences entry). Both require re-entering the current
 * PIN before allowing a change — same trust boundary as [SecureFolderGateScreen]'s
 * forgot-PIN flow, just without leaving the current screen.
 */
private enum class AccountDialogStep { VERIFY_CURRENT_PIN, ENTER_NEW }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangePinDialog(
  isOpen: Boolean,
  preferences: SecureFolderPreferences,
  onDismiss: () -> Unit,
  onChanged: () -> Unit = {},
) {
  if (!isOpen) return

  val context = LocalContext.current
  var step by rememberSaveable(isOpen) { mutableStateOf(AccountDialogStep.VERIFY_CURRENT_PIN) }
  var currentPin by rememberSaveable(isOpen) { mutableStateOf("") }
  var newPin by rememberSaveable(isOpen) { mutableStateOf("") }
  var confirmPin by rememberSaveable(isOpen) { mutableStateOf("") }
  var showPin by rememberSaveable(isOpen) { mutableStateOf(false) }
  val newLength = SecureFolderPreferences.PIN_LENGTH
  var errorRes by rememberSaveable(isOpen) { mutableStateOf<Int?>(null) }

  fun submit() {
    when (step) {
      AccountDialogStep.VERIFY_CURRENT_PIN -> {
        if (preferences.checkPin(currentPin).passedOrReport(context)) {
          errorRes = null
          step = AccountDialogStep.ENTER_NEW
        } else {
          errorRes = R.string.secure_folder_error_incorrect_pin
        }
      }
      AccountDialogStep.ENTER_NEW -> {
        when {
          newPin.length != newLength -> errorRes = R.string.secure_folder_error_pin_incomplete
          newPin != confirmPin -> errorRes = R.string.secure_folder_error_pins_dont_match
          else -> {
            preferences.setPin(newPin)
            onChanged()
            onDismiss()
          }
        }
      }
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    icon = { Icon(Icons.RoundedFilled.Lock, contentDescription = null) },
    title = {
      Text(
        if (step == AccountDialogStep.VERIFY_CURRENT_PIN) {
          stringResource(R.string.secure_folder_confirm_current_pin)
        } else {
          stringResource(R.string.secure_folder_choose_new_pin)
        },
      )
    },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        when (step) {
          AccountDialogStep.VERIFY_CURRENT_PIN ->
            PinField(
              value = currentPin,
              onValueChange = {
                currentPin = it.filter(Char::isDigit).take(preferences.requiredPinLength())
                errorRes = null
              },
              showPin = showPin,
              onToggleShowPin = { showPin = !showPin },
              label = stringResource(R.string.secure_folder_current_pin),
              onDone = ::submit,
            )
          AccountDialogStep.ENTER_NEW -> {
            PinField(
              value = newPin,
              onValueChange = {
                newPin = it.filter(Char::isDigit).take(newLength)
                errorRes = null
              },
              showPin = showPin,
              onToggleShowPin = { showPin = !showPin },
              label = stringResource(R.string.secure_folder_new_pin),
            )
            PinField(
              value = confirmPin,
              onValueChange = {
                confirmPin = it.filter(Char::isDigit).take(newLength)
                errorRes = null
              },
              showPin = showPin,
              onToggleShowPin = { showPin = !showPin },
              label = stringResource(R.string.secure_folder_confirm_new_pin),
              onDone = ::submit,
              modifier = Modifier.padding(top = 8.dp),
            )
          }
        }
        if (errorRes != null) {
          Text(
            stringResource(errorRes!!),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
      }
    },
    confirmButton = {
      Button(onClick = ::submit) {
        Text(
          if (step == AccountDialogStep.VERIFY_CURRENT_PIN) {
            stringResource(R.string.secure_folder_next)
          } else {
            stringResource(R.string.secure_folder_save)
          },
        )
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.generic_cancel)) }
    },
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangeSecurityQuestionDialog(
  isOpen: Boolean,
  preferences: SecureFolderPreferences,
  onDismiss: () -> Unit,
  onChanged: () -> Unit = {},
) {
  if (!isOpen) return

  val context = LocalContext.current
  var step by rememberSaveable(isOpen) { mutableStateOf(AccountDialogStep.VERIFY_CURRENT_PIN) }
  var currentPin by rememberSaveable(isOpen) { mutableStateOf("") }
  var showPin by rememberSaveable(isOpen) { mutableStateOf(false) }
  val presets = SECURITY_QUESTION_PRESET_RES_IDS.map { stringResource(it) }.toImmutableList()
  var question by rememberSaveable(isOpen, presets) { mutableStateOf(presets.first()) }
  var answer by rememberSaveable(isOpen) { mutableStateOf("") }
  var errorRes by rememberSaveable(isOpen) { mutableStateOf<Int?>(null) }

  fun submit() {
    when (step) {
      AccountDialogStep.VERIFY_CURRENT_PIN -> {
        if (preferences.checkPin(currentPin).passedOrReport(context)) {
          errorRes = null
          step = AccountDialogStep.ENTER_NEW
        } else {
          errorRes = R.string.secure_folder_error_incorrect_pin
        }
      }
      AccountDialogStep.ENTER_NEW -> {
        if (question.isBlank() || answer.isBlank()) {
          errorRes = R.string.secure_folder_error_fill_both_fields
          return
        }
        preferences.setSecurityQuestion(question.trim(), answer)
        onChanged()
        onDismiss()
      }
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    icon = { Icon(Icons.RoundedFilled.HelpOutline, contentDescription = null) },
    title = {
      Text(
        if (step == AccountDialogStep.VERIFY_CURRENT_PIN) {
          stringResource(R.string.secure_folder_confirm_current_pin)
        } else {
          stringResource(R.string.secure_folder_new_security_question)
        },
      )
    },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        when (step) {
          AccountDialogStep.VERIFY_CURRENT_PIN ->
            PinField(
              value = currentPin,
              onValueChange = {
                currentPin = it.filter(Char::isDigit).take(preferences.requiredPinLength())
                errorRes = null
              },
              showPin = showPin,
              onToggleShowPin = { showPin = !showPin },
              label = stringResource(R.string.secure_folder_current_pin),
              onDone = ::submit,
            )
          AccountDialogStep.ENTER_NEW -> {
            ExposedTextDropDownMenu(
              selectedValue = question,
              options = presets,
              label = stringResource(R.string.secure_folder_security_question),
              onValueChangedEvent = { question = it },
            )
            OutlinedTextField(
              value = answer,
              onValueChange = { answer = it },
              label = { Text(stringResource(R.string.secure_folder_answer)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
          }
        }
        if (errorRes != null) {
          Text(
            stringResource(errorRes!!),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
      }
    },
    confirmButton = {
      Button(onClick = ::submit) {
        Text(
          if (step == AccountDialogStep.VERIFY_CURRENT_PIN) {
            stringResource(R.string.secure_folder_next)
          } else {
            stringResource(R.string.secure_folder_save)
          },
        )
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.generic_cancel)) }
    },
  )
}

private enum class ForgotPinStep { ANSWER_QUESTION, ENTER_NEW_PIN }

/**
 * "Forgot PIN" from the Secure Folder settings: answer the security question, then choose a new
 * PIN. Mirrors the recovery flow on [SecureFolderGateScreen], without leaving the current screen.
 */
@Composable
fun ForgotPinDialog(
  isOpen: Boolean,
  preferences: SecureFolderPreferences,
  onDismiss: () -> Unit,
  onChanged: () -> Unit = {},
) {
  if (!isOpen) return

  val context = LocalContext.current
  var step by rememberSaveable(isOpen) { mutableStateOf(ForgotPinStep.ANSWER_QUESTION) }
  var answer by rememberSaveable(isOpen) { mutableStateOf("") }
  var newPin by rememberSaveable(isOpen) { mutableStateOf("") }
  var confirmPin by rememberSaveable(isOpen) { mutableStateOf("") }
  var showPin by rememberSaveable(isOpen) { mutableStateOf(false) }
  val newLength = SecureFolderPreferences.PIN_LENGTH
  var errorRes by rememberSaveable(isOpen) { mutableStateOf<Int?>(null) }

  // A matching answer alone never replaces the PIN on a device that has a screen lock.
  val confirmScreenLock =
    rememberDeviceCredentialPrompt(
      title = stringResource(R.string.secure_folder_recover_with_screen_lock),
      subtitle = stringResource(R.string.secure_folder_recover_with_screen_lock_subtitle),
      onUnavailable = { errorRes = R.string.secure_folder_screen_lock_failed },
      onSuccess = { step = ForgotPinStep.ENTER_NEW_PIN },
    )

  fun submit() {
    when (step) {
      ForgotPinStep.ANSWER_QUESTION -> {
        if (preferences.checkSecurityAnswer(answer).passedOrReport(context)) {
          errorRes = null
          if (isDeviceSecure(context)) confirmScreenLock() else step = ForgotPinStep.ENTER_NEW_PIN
        } else {
          errorRes = R.string.secure_folder_error_recovery_no_match
        }
      }
      ForgotPinStep.ENTER_NEW_PIN -> {
        when {
          newPin.length != newLength -> errorRes = R.string.secure_folder_error_pin_incomplete
          newPin != confirmPin -> errorRes = R.string.secure_folder_error_pins_dont_match
          else -> {
            preferences.setPin(newPin)
            onChanged()
            onDismiss()
          }
        }
      }
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    icon = { Icon(Icons.RoundedFilled.Lock, contentDescription = null) },
    title = {
      Text(
        if (step == ForgotPinStep.ANSWER_QUESTION) {
          stringResource(R.string.secure_folder_answer_security_question)
        } else {
          stringResource(R.string.secure_folder_choose_new_pin)
        },
      )
    },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        when (step) {
          ForgotPinStep.ANSWER_QUESTION -> {
            Text(
              preferences.securityQuestion.get().ifBlank { stringResource(R.string.secure_folder_no_question_set) },
              style = MaterialTheme.typography.bodyLarge,
            )
            OutlinedTextField(
              value = answer,
              onValueChange = {
                answer = it
                errorRes = null
              },
              label = { Text(stringResource(R.string.secure_folder_answer)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
          }
          ForgotPinStep.ENTER_NEW_PIN -> {
            PinField(
              value = newPin,
              onValueChange = {
                newPin = it.filter(Char::isDigit).take(newLength)
                errorRes = null
              },
              showPin = showPin,
              onToggleShowPin = { showPin = !showPin },
              label = stringResource(R.string.secure_folder_new_pin),
            )
            PinField(
              value = confirmPin,
              onValueChange = {
                confirmPin = it.filter(Char::isDigit).take(newLength)
                errorRes = null
              },
              showPin = showPin,
              onToggleShowPin = { showPin = !showPin },
              label = stringResource(R.string.secure_folder_confirm_new_pin),
              onDone = ::submit,
              modifier = Modifier.padding(top = 8.dp),
            )
          }
        }
        if (errorRes != null) {
          Text(
            stringResource(errorRes!!),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = ::submit,
        enabled = step != ForgotPinStep.ANSWER_QUESTION || answer.isNotBlank(),
      ) {
        Text(
          if (step == ForgotPinStep.ANSWER_QUESTION) {
            stringResource(R.string.secure_folder_verify)
          } else {
            stringResource(R.string.secure_folder_save)
          },
        )
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.generic_cancel)) }
    },
  )
}

/** Asks for the current Secure Folder PIN and calls [onVerified] once it matches. */
@Composable
fun VerifyPinDialog(
  isOpen: Boolean,
  title: String,
  preferences: SecureFolderPreferences,
  onDismiss: () -> Unit,
  onVerified: () -> Unit,
) {
  if (!isOpen) return

  val context = LocalContext.current
  var pin by rememberSaveable(isOpen) { mutableStateOf("") }
  var showPin by rememberSaveable(isOpen) { mutableStateOf(false) }
  var errorRes by rememberSaveable(isOpen) { mutableStateOf<Int?>(null) }

  fun submit() {
    if (preferences.checkPin(pin).passedOrReport(context)) {
      onVerified()
      onDismiss()
    } else {
      errorRes = R.string.secure_folder_error_incorrect_pin
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    icon = { Icon(Icons.RoundedFilled.Lock, contentDescription = null) },
    title = { Text(title) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        PinField(
          value = pin,
          onValueChange = {
            pin = it.filter(Char::isDigit).take(preferences.requiredPinLength())
            errorRes = null
          },
          showPin = showPin,
          onToggleShowPin = { showPin = !showPin },
          label = stringResource(R.string.secure_folder_pin),
          onDone = ::submit,
        )
        if (errorRes != null) {
          Text(
            stringResource(errorRes!!),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
      }
    },
    confirmButton = {
      Button(onClick = ::submit, enabled = pin.isNotEmpty()) {
        Text(stringResource(R.string.secure_folder_verify))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.generic_cancel)) }
    },
  )
}

/** True when the check passed; a lockout is announced, since the dialog's own error only says the value was wrong. */
private fun SecureFolderCheck.passedOrReport(context: Context): Boolean {
  if (this is SecureFolderCheck.LockedOut) {
    Toast.makeText(context, context.secureFolderLockoutText(remainingMillis), Toast.LENGTH_LONG).show()
  }
  return this == SecureFolderCheck.Success
}

internal fun Context.secureFolderLockoutText(remainingMillis: Long): String {
  val seconds = ((remainingMillis + 999) / 1000).toInt().coerceAtLeast(1)
  if (seconds < 60) return resources.getQuantityString(R.plurals.secure_folder_locked_seconds, seconds, seconds)
  val minutes = (seconds + 59) / 60
  return resources.getQuantityString(R.plurals.secure_folder_locked_minutes, minutes, minutes)
}
