/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.quantummpv.app.R
import com.quantummpv.app.ui.icons.AppIcon
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.theme.spacing
import java.text.DecimalFormatSymbols

@Composable
fun OutlinedNumericChooser(
  value: Int,
  onChange: (Int) -> Unit,
  max: Int,
  step: Int,
  modifier: Modifier = Modifier,
  min: Int = 0,
  suffix: (@Composable () -> Unit)? = null,
  label: (@Composable () -> Unit)? = null,
  decreaseIcon: AppIcon = Icons.RoundedFilled.Remove,
  increaseIcon: AppIcon = Icons.RoundedFilled.Add,
  valueFormatter: ((Int) -> String)? = null,
  enabled: Boolean = true,
) {
  assert(max > min) { "min can't be larger than max ($min > $max)" }
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller),
  ) {
    RepeatingIconButton(
      onClick = { onChange(value - step) },
      enabled = enabled,
      modifier = Modifier.size(48.dp),
    ) {
      Icon(decreaseIcon, null)
    }
    var valueString by remember { mutableStateOf("$value") }
    LaunchedEffect(value) {
      if (valueString.isBlank() && value == 0) return@LaunchedEffect
      valueString = valueFormatter?.invoke(value) ?: value.toString()
    }
    OutlinedTextField(
      label = label,
      enabled = enabled,
      value = valueString,
      onValueChange = { newValue ->
        if (newValue.isBlank()) {
          valueString = newValue
          onChange(0)
        }
        runCatching {
          val intValue = if (newValue.trimStart() == "-") -0 else newValue.toInt()
          onChange(intValue)
          valueString = newValue
        }
      },
      isError = value > max || value < min,
      supportingText = {
        if (value > max) Text(stringResource(R.string.numeric_chooser_value_too_big))
        if (value < min) Text(stringResource(R.string.numeric_chooser_value_too_small))
      },
      suffix = suffix,
      modifier = Modifier.weight(1f),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    RepeatingIconButton(
      onClick = { onChange(value + step) },
      enabled = enabled,
      modifier = Modifier.size(48.dp),
    ) {
      Icon(increaseIcon, null)
    }
  }
}

@Composable
fun OutlinedNumericChooser(
  value: Float,
  onChange: (Float) -> Unit,
  max: Float,
  step: Float,
  modifier: Modifier = Modifier,
  min: Float = 0f,
  suffix: (@Composable () -> Unit)? = null,
  label: (@Composable () -> Unit)? = null,
  decreaseIcon: AppIcon = Icons.RoundedFilled.Remove,
  increaseIcon: AppIcon = Icons.RoundedFilled.Add,
  valueFormatter: ((Float) -> String)? = null,
  enabled: Boolean = true,
) {
  assert(max > min) { "min can't be larger than max ($min > $max)" }
  fun format(number: Float): String =
    valueFormatter?.invoke(number) ?: number.toString().dropLastWhile { it == '0' }.dropLastWhile { it == '.' }

  var valueString by remember { mutableStateOf(format(value)) }
  var focused by remember { mutableStateOf(false) }
  val focusManager = LocalFocusManager.current
  val symbols = remember { DecimalFormatSymbols.getInstance() }
  val numericText = normalizeNumericInput(valueString, symbols)
  val enteredValue = numericText.toFloatOrNull()?.takeIf { it.isFinite() }
  // Text that can still become a number ("-", ".") is not an error yet (mpvRx 6e400969).
  val invalidInput = numericText !in setOf("", "-", "+", ".", "-.", "+.") && enteredValue == null
  val shownValue = enteredValue ?: value

  LaunchedEffect(value, focused) {
    // A property echo must not reformat what the user is still typing.
    if (!focused) valueString = format(value)
  }

  fun changeFromButton(number: Float) {
    valueString = format(number)
    onChange(number)
  }

  Row(
    modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller),
  ) {
    RepeatingIconButton(
      onClick = { changeFromButton(value - step) },
      enabled = enabled,
      modifier = Modifier.size(48.dp),
    ) {
      Icon(decreaseIcon, stringResource(R.string.generic_decrease))
    }
    OutlinedTextField(
      value = valueString,
      enabled = enabled,
      label = label,
      onValueChange = { newValue ->
        valueString = newValue
        val parsed = normalizeNumericInput(newValue, symbols).toFloatOrNull()?.takeIf { it.isFinite() }
        // A field left with only a bidi mark (Arabic minus formatting) counts as cleared.
        if (normalizeNumericInput(newValue, symbols).isBlank()) onChange(0f) else parsed?.let(onChange)
      },
      isError = invalidInput || shownValue > max || shownValue < min,
      supportingText = {
        when {
          invalidInput -> Text(stringResource(R.string.numeric_chooser_invalid_value))
          shownValue > max -> Text(stringResource(R.string.numeric_chooser_value_too_big))
          shownValue < min -> Text(stringResource(R.string.numeric_chooser_value_too_small))
        }
      },
      modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
      maxLines = 1,
      suffix = suffix,
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
    )
    RepeatingIconButton(
      onClick = { changeFromButton(value + step) },
      enabled = enabled,
      modifier = Modifier.size(48.dp),
    ) {
      Icon(increaseIcon, stringResource(R.string.generic_increase))
    }
  }
}

/**
 * Accepts the locale's decimal separator, a comma, Unicode minus and non-ASCII digits. A comma that is the locale's
 * grouping separator stays as typed, so "1,000" in English is flagged invalid instead of being read as 1.0.
 */
internal fun normalizeNumericInput(
  text: String,
  symbols: DecimalFormatSymbols,
): String =
  text
    .trim()
    // Arabic and Persian formatting puts bidi marks before the minus sign.
    .filterNot { it == '\u061C' || it == '\u200E' || it == '\u200F' }
    .map { character ->
      when (character) {
        symbols.decimalSeparator -> '.'
        ',' -> if (symbols.groupingSeparator == ',') ',' else '.'
        symbols.minusSign, '\u2212' -> '-'
        else -> character.digitToIntOrNull()?.digitToChar() ?: character
      }
    }.joinToString("")
