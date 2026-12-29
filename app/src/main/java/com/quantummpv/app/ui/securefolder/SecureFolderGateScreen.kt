/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.securefolder

import androidx.compose.runtime.DisposableEffect
import javax.crypto.SecretKey
import javax.crypto.KeyGenerator
import javax.crypto.Cipher
import java.security.KeyStore
import android.view.WindowManager
import android.security.keystore.KeyProperties
import android.security.keystore.KeyGenParameterSpec
import android.content.ContextWrapper
import android.content.Context
import android.app.Activity
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.quantummpv.app.R
import com.quantummpv.app.preferences.SecureFolderPreferences
import com.quantummpv.app.preferences.preference.collectAsState
import com.quantummpv.app.presentation.Screen
import com.quantummpv.app.presentation.components.ExposedTextDropDownMenu
import com.quantummpv.app.ui.browser.components.BrowserTopBar
import com.quantummpv.app.ui.icons.Icon
import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.theme.AppMotion
import com.quantummpv.app.ui.theme.AppShapeScale
import com.quantummpv.app.ui.utils.LocalBackStack
import com.quantummpv.app.ui.utils.navigateTo
import com.quantummpv.app.ui.utils.popSafely
import com.quantummpv.app.ui.utils.replaceTop
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import androidx.compose.ui.semantics.error as semanticsError
import com.quantummpv.app.presentation.components.AppSecureTextField
import com.quantummpv.app.presentation.components.AppTextField as OutlinedTextField
import com.quantummpv.app.presentation.components.PasswordOutputTransformation
import com.quantummpv.app.presentation.components.rememberTextFieldStateForValue
import com.quantummpv.app.ui.components.AppToast as Toast

private const val SECURE_FOLDER_BIOMETRIC_KEYSTORE = "AndroidKeyStore"
private const val SECURE_FOLDER_BIOMETRIC_KEY_ALIAS = "mpvrx.secure-folder-biometric.v1"
private const val SECURE_FOLDER_BIOMETRIC_TRANSFORMATION = "AES/GCM/NoPadding"
private val BIOMETRIC_CHALLENGE = byteArrayOf(0x6d, 0x70, 0x76, 0x72, 0x78)

@Synchronized
private fun getOrCreateSecretKey(alias: String = SECURE_FOLDER_BIOMETRIC_KEY_ALIAS): SecretKey {
  val keyStore = KeyStore.getInstance(SECURE_FOLDER_BIOMETRIC_KEYSTORE).apply { load(null) }
  (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }

  val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, SECURE_FOLDER_BIOMETRIC_KEYSTORE)
  val keySpecBuilder =
    KeyGenParameterSpec
      .Builder(
        alias,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
      ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setRandomizedEncryptionRequired(true)
      .setUserAuthenticationRequired(true)
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    keySpecBuilder.setUserAuthenticationParameters(
      0,
      KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
    )
  } else {
    @Suppress("DEPRECATION")
    keySpecBuilder.setUserAuthenticationValidityDurationSeconds(-1)
  }
  keyGenerator.init(keySpecBuilder.build())
  return keyGenerator.generateKey()
}

private fun buildBiometricCipherOrNull(): Cipher? =
  runCatching {
    Cipher.getInstance(SECURE_FOLDER_BIOMETRIC_TRANSFORMATION).apply {
      init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
    }
  }.getOrNull()

/** Preset security question resource IDs — no free-text question, only the answer is typed. */
val SECURITY_QUESTION_PRESET_RES_IDS =
  persistentListOf(
    R.string.secure_folder_sq_pet,
    R.string.secure_folder_sq_mother,
    R.string.secure_folder_sq_school,
    R.string.secure_folder_sq_city,
    R.string.secure_folder_sq_nickname,
    R.string.secure_folder_sq_movie,
  )

/**
 * PIN gate in front of the Secure Folder. Handles first-time setup (PIN + security question
 * chosen together, in one step), normal entry (PIN + eye toggle to reveal it), and the
 * forgot-PIN recovery flow (security question -> new PIN).
 *
 * On a successful unlock, pushes [SecureFolderScreen] onto the back stack.
 */
@Serializable
data object SecureFolderGateScreen : Screen {
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val context = LocalContext.current
    val backstack = LocalBackStack.current
    val viewModel: SecureFolderViewModel =
      viewModel(factory = SecureFolderViewModel.factory(context.applicationContext as android.app.Application))

    val gateStep by viewModel.gateStep.collectAsState()
    val gateError by viewModel.gateError.collectAsState()
    val isSettingsEntryHidden by viewModel.preferences.isEntryPointHidden.collectAsState()
    val pinChangedMessage = stringResource(R.string.secure_folder_pin_changed)
    val keyboardController = LocalSoftwareKeyboardController.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isGateOnTop = backstack.lastOrNull() == SecureFolderGateScreen

    // Biometric authentication
    val biometricManager = BiometricManager.from(context)
    val canAuthenticateBiometric =
      !com.quantummpv.app.utils.device.DeviceFormFactor
        .isTelevision(context) &&
        biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
        BiometricManager.BIOMETRIC_SUCCESS
    val canAuthenticateDeviceCredential =
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        !com.quantummpv.app.utils.device.DeviceFormFactor
          .isTelevision(context) &&
        biometricManager.canAuthenticate(BiometricManager.Authenticators.DEVICE_CREDENTIAL) ==
        BiometricManager.BIOMETRIC_SUCCESS
    val fragmentActivity = LocalActivity.current as? FragmentActivity
    val isBiometricAvailable = fragmentActivity != null && (canAuthenticateBiometric || canAuthenticateDeviceCredential)
    val isBiometricEnabled by viewModel.preferences.isBiometricEnabled.collectAsState()
    var initialBiometricRequested by rememberSaveable { mutableStateOf(false) }
    var showPinEntry by rememberSaveable {
      mutableStateOf(!isBiometricEnabled || !isBiometricAvailable || !viewModel.preferences.isPinSet())
    }

    // Recovery replaces the PIN, so a matching answer is not enough on a device with a screen lock.
    val confirmScreenLock =
      rememberDeviceCredentialPrompt(
        title = stringResource(R.string.secure_folder_recover_with_screen_lock),
        subtitle = stringResource(R.string.secure_folder_recover_with_screen_lock_subtitle),
        onUnavailable = {
          Toast.makeText(context, R.string.secure_folder_screen_lock_failed, Toast.LENGTH_SHORT).show()
        },
        onSuccess = { viewModel.recoveredWithScreenLock() },
      )

    SecureWindowEffect()

    // Recreate the callback with the Activity so an in-flight prompt survives rotation.
    val biometricPrompt =
      remember(fragmentActivity) {
        fragmentActivity?.let { activity ->
          BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
              override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                // A callback alone never unlocks after a biometric: the keystore must accept the prompt's cipher.
                if (canAuthenticateBiometric &&
                  runCatching { result.cryptoObject!!.cipher!!.doFinal(BIOMETRIC_CHALLENGE) }.isFailure
                ) {
                  showPinEntry = true
                  return
                }
                if (backstack.lastOrNull() == SecureFolderGateScreen) {
                  keyboardController?.hide()
                  backstack.replaceTop(SecureFolderScreen)
                }
              }

              override fun onAuthenticationError(
                errorCode: Int,
                errString: CharSequence,
              ) {
                if (backstack.lastOrNull() != SecureFolderGateScreen) return
                showPinEntry = true
                if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                  errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                  errorCode != BiometricPrompt.ERROR_CANCELED
                ) {
                  Toast.makeText(context, errString, Toast.LENGTH_SHORT).show()
                }
              }
            },
          )
        }
      }

    fun showBiometricPrompt() {
      if (!isBiometricAvailable || biometricPrompt == null) {
        showPinEntry = true
        return
      }
      showPinEntry = false
      keyboardController?.hide()
      val promptInfoBuilder =
        BiometricPrompt.PromptInfo
          .Builder()
          .setTitle(context.getString(R.string.secure_folder_title))
          .setSubtitle(context.getString(R.string.secure_folder_enter_pin))
      if (canAuthenticateBiometric && canAuthenticateDeviceCredential) {
        promptInfoBuilder.setAllowedAuthenticators(
          BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        )
      } else if (canAuthenticateBiometric) {
        promptInfoBuilder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        promptInfoBuilder.setNegativeButtonText(context.getString(R.string.secure_folder_enter_pin))
      } else {
        promptInfoBuilder.setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
      }
      if (!canAuthenticateBiometric) {
        biometricPrompt.authenticate(promptInfoBuilder.build())
        return
      }
      val cipher = buildBiometricCipherOrNull()
      if (cipher == null) {
        showPinEntry = true
        return
      }
      biometricPrompt.authenticate(promptInfoBuilder.build(), BiometricPrompt.CryptoObject(cipher))
    }

    LaunchedEffect(isGateOnTop, lifecycleState, isBiometricEnabled, isBiometricAvailable) {
      if (!isGateOnTop) {
        initialBiometricRequested = false
      } else if (lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && !initialBiometricRequested) {
        viewModel.refreshGateStep()
        initialBiometricRequested = true
        if (viewModel.preferences.isPinSet() && isBiometricEnabled && isBiometricAvailable) {
          showBiometricPrompt()
        } else {
          showPinEntry = true
        }
      }
    }

    // System Back is the navigation host's, so its gesture can preview the screen beneath. Hide
    // the keyboard once this screen is covered or popped; like onBackClick below, it must not
    // linger over the next screen.
    LaunchedEffect(isGateOnTop) {
      if (!isGateOnTop) keyboardController?.hide()
    }

    Scaffold(
      topBar = {
        BrowserTopBar(
          title = stringResource(R.string.secure_folder_title),
          isInSelectionMode = false,
          selectedCount = 0,
          totalCount = 0,
          onBackClick = {
            keyboardController?.hide()
            backstack.popSafely()
          },
          onCancelSelection = {},
          additionalActions = {
            // Once the settings row is hidden from Preferences, this icon is the way back to it.
            if (isSettingsEntryHidden) {
              IconButton(
                onClick = {
                  keyboardController?.hide()
                  backstack.navigateTo(SecureFolderSettingsScreen)
                },
              ) {
                Icon(
                  Icons.RoundedFilled.Settings,
                  contentDescription = stringResource(R.string.secure_folder_settings_title),
                  modifier = Modifier.size(24.dp),
                  tint = MaterialTheme.colorScheme.secondary,
                )
              }
            }
          },
        )
      },
    ) { padding ->
      val gateTransitionSpec =
        if (AppMotion.shouldReduceMotion()) AppMotion.ReducedAlpha else AppMotion.Effect.Alpha
      Surface(
        modifier = Modifier.fillMaxSize().padding(padding),
        color = MaterialTheme.colorScheme.background,
      ) {
        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            modifier =
              Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            AnimatedContent(
              targetState = gateStep,
              transitionSpec = { fadeIn(gateTransitionSpec) togetherWith fadeOut(gateTransitionSpec) },
              label = "secure_folder_gate_step",
            ) { step ->
              when (step) {
                SecureFolderViewModel.GateStep.ENTER_PIN -> {
                  if (showPinEntry) {
                    EnterPinContent(
                      error = gateError,
                      onSubmit = { pin ->
                        val ok = viewModel.verifyPin(pin)
                        if (ok) backstack.replaceTop(SecureFolderScreen)
                        ok
                      },
                      onForgotPin = { viewModel.startForgotPinFlow() },
                      pinLength = viewModel.requiredPinLength(),
                      isBiometricAvailable = isBiometricAvailable,
                      isBiometricEnabled = isBiometricEnabled,
                      canAuthenticateBiometric = canAuthenticateBiometric,
                      onBiometricClick = { showBiometricPrompt() },
                    )
                  }
                }

                SecureFolderViewModel.GateStep.SETUP ->
                  SetupContent(
                    error = gateError,
                    onSubmit = { pin, question, answer ->
                      if (viewModel.submitSetup(pin, question, answer)) {
                        backstack.replaceTop(SecureFolderScreen)
                      }
                    },
                  )

                SecureFolderViewModel.GateStep.FORGOT_PIN_QUESTION ->
                  SecurityQuestionAnswerContent(
                    question = viewModel.preferences.securityQuestion.get(),
                    error = gateError,
                    onSubmit = { answer ->
                      val ok = viewModel.verifySecurityAnswerForRecovery(answer)
                      if (ok) {
                        if (isDeviceSecure(context)) confirmScreenLock() else viewModel.recoverWithoutScreenLock()
                      }
                      ok
                    },
                    // Accounts set up without a recovery question can only be recovered with the screen lock.
                    onUseScreenLock =
                      confirmScreenLock.takeIf {
                        !viewModel.preferences.isSecurityQuestionSet() && isDeviceSecure(context)
                      },
                    onCancel = { viewModel.cancelForgotPinFlow() },
                  )

                SecureFolderViewModel.GateStep.FORGOT_PIN_NEW_PIN ->
                  ChoosePinContent(
                    title = stringResource(R.string.secure_folder_choose_new_pin),
                    subtitle = stringResource(R.string.secure_folder_old_pin_invalid),
                    error = gateError,
                    onSubmit = { pin ->
                      if (viewModel.finishForgotPinFlow(pin)) {
                        Toast.makeText(context, pinChangedMessage, Toast.LENGTH_SHORT).show()
                      }
                    },
                  )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun EnterPinContent(
  error: String?,
  onSubmit: (String) -> Boolean,
  onForgotPin: () -> Unit,
  pinLength: Int,
  isBiometricAvailable: Boolean,
  isBiometricEnabled: Boolean,
  canAuthenticateBiometric: Boolean,
  onBiometricClick: () -> Unit,
) {
  var pin by rememberSaveable { mutableStateOf("") }
  val shakeOffset = remember { Animatable(0f) }
  val reduceMotion = AppMotion.shouldReduceMotion()
  val scope = rememberCoroutineScope()
  val focusRequester = remember { FocusRequester() }
  val keyboardController = LocalSoftwareKeyboardController.current

  fun submit(): Boolean {
    if (pin.isEmpty()) return false
    val ok = onSubmit(pin)
    if (ok) {
      // Hide the keyboard right away on success — otherwise its pending close/show request can
      // bleed into the next screen and flash there for a moment (same issue as the biometric path).
      keyboardController?.hide()
    } else {
      pin = ""
      scope.launch {
        if (reduceMotion) {
          shakeOffset.snapTo(0f)
        } else {
          shakeOffset.animateTo(
            targetValue = 0f,
            animationSpec =
              keyframes {
                durationMillis = 400
                0f at 0
                -20f at 50
                20f at 100
                -16f at 150
                16f at 200
                -8f at 250
                8f at 300
                0f at 400
              },
          )
        }
      }
    }
    return ok
  }

  // The PIN length is known up front (6, or 4 on older accounts), so verify the instant it's complete.
  LaunchedEffect(pin) {
    if (pin.length == pinLength) {
      submit()
    }
  }

  LaunchedEffect(Unit) {
    focusRequester.requestFocus()
    keyboardController?.show()
  }

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .imePadding()
        .padding(vertical = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(modifier = Modifier.height(16.dp))

    // Header Icon
    Surface(
      modifier = Modifier.size(72.dp),
      shape = AppShapeScale.extraLarge,
      color = MaterialTheme.colorScheme.primaryContainer,
      tonalElevation = 2.dp,
    ) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxSize(),
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.Lock,
          contentDescription = null,
          modifier = Modifier.size(36.dp),
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
      }
    }

    Spacer(modifier = Modifier.height(16.dp))

    Text(
      text = stringResource(R.string.secure_folder_enter_pin),
      style = MaterialTheme.typography.headlineMedium,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurface,
    )

    Spacer(modifier = Modifier.height(36.dp))

    // Dots are the visible UI; the actual text field is invisible and only exists to drive the
    // system keyboard, so tapping anywhere here (re)focuses it.
    Box(
      contentAlignment = Alignment.Center,
      modifier =
        Modifier
          .fillMaxWidth()
          .height(48.dp)
          .offset { IntOffset(shakeOffset.value.toInt(), 0) },
    ) {
      PinDots(filledCount = pin.length, total = pinLength)

      val pinEntryLabel = stringResource(R.string.secure_folder_enter_pin)
      BasicTextField(
        state = rememberTextFieldStateForValue(pin) { pin = it.filter(Char::isDigit).take(pinLength) },
        modifier =
          Modifier
            .matchParentSize()
            .focusRequester(focusRequester)
            .semantics {
              contentDescription = pinEntryLabel
              error?.let { message -> semanticsError(message) }
            }.alpha(0f),
        textStyle = LocalTextStyle.current.copy(color = Color.Transparent),
        cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        onKeyboardAction = KeyboardActionHandler { submit() },
        lineLimits = TextFieldLineLimits.SingleLine,
        outputTransformation = PasswordOutputTransformation,
      )
    }

    if (error != null) {
      Text(
        text = error,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 12.dp),
      )
    }

    Spacer(modifier = Modifier.height(36.dp))

    if (isBiometricAvailable && isBiometricEnabled) {
      OutlinedButton(
        onClick = onBiometricClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
        shape = AppShapeScale.large,
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.Fingerprint,
          contentDescription = null,
          modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text =
            if (canAuthenticateBiometric) {
              stringResource(R.string.secure_folder_use_fingerprint)
            } else {
              stringResource(R.string.secure_folder_use_face_unlock)
            },
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
        )
      }

      Spacer(modifier = Modifier.height(8.dp))
    }

    TextButton(onClick = onForgotPin) {
      Text(
        text = stringResource(R.string.secure_folder_forgot_pin),
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
      )
    }
  }
}

/** Row of [total] dot placeholders — filled solid as each digit of the PIN is typed. */
@Composable
private fun PinDots(
  filledCount: Int,
  total: Int,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier,
    horizontalArrangement = Arrangement.spacedBy(20.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    repeat(total) { index ->
      val filled = index < filledCount
      Box(
        modifier =
          Modifier
            .size(16.dp)
            .background(
              color = if (filled) MaterialTheme.colorScheme.primary else Color.Transparent,
              shape = CircleShape,
            ).border(
              width = 1.5.dp,
              color = MaterialTheme.colorScheme.outline,
              shape = CircleShape,
            ),
      )
    }
  }
}

/**
 * First-time setup, all in one step: PIN + confirm PIN + security question (preset dropdown) +
 * answer. Everything is validated and persisted together in a single call.
 */
@Composable
private fun SetupContent(
  error: String?,
  onSubmit: (pin: String, question: String, answer: String) -> Unit,
) {
  val presets = SECURITY_QUESTION_PRESET_RES_IDS.map { stringResource(it) }.toImmutableList()
  var pin by rememberSaveable { mutableStateOf("") }
  var confirmPin by rememberSaveable { mutableStateOf("") }
  var showPin by rememberSaveable { mutableStateOf(false) }
  val pinLength = SecureFolderPreferences.PIN_LENGTH
  var question by rememberSaveable(presets) { mutableStateOf(presets.first()) }
  var answer by rememberSaveable { mutableStateOf("") }
  var validationErrorRes by remember { mutableStateOf<Int?>(null) }

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .imePadding()
        .padding(vertical = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(modifier = Modifier.height(16.dp))

    Surface(
      modifier = Modifier.size(72.dp),
      shape = AppShapeScale.extraLarge,
      color = MaterialTheme.colorScheme.primaryContainer,
      tonalElevation = 2.dp,
    ) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxSize(),
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.Security,
          contentDescription = null,
          modifier = Modifier.size(36.dp),
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
      }
    }

    Spacer(modifier = Modifier.height(16.dp))

    Text(
      text = stringResource(R.string.secure_folder_setup_title),
      style = MaterialTheme.typography.headlineMedium,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurface,
    )

    Spacer(modifier = Modifier.height(8.dp))

    Text(
      text = stringResource(R.string.secure_folder_setup_subtitle),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )

    Spacer(modifier = Modifier.height(28.dp))


    PinField(
      value = pin,
      onValueChange = {
        pin = it.filter(Char::isDigit).take(pinLength)
        validationErrorRes = null
      },
      showPin = showPin,
      onToggleShowPin = { showPin = !showPin },
      label = stringResource(R.string.secure_folder_new_pin),
    )

    PinField(
      value = confirmPin,
      onValueChange = {
        confirmPin = it.filter(Char::isDigit).take(pinLength)
        validationErrorRes = null
      },
      showPin = showPin,
      onToggleShowPin = { showPin = !showPin },
      label = stringResource(R.string.secure_folder_confirm_pin),
      modifier = Modifier.padding(top = 12.dp),
    )

    ExposedTextDropDownMenu(
      selectedValue = question,
      options = presets,
      label = stringResource(R.string.secure_folder_security_question),
      onValueChangedEvent = { question = it },
      modifier = Modifier.padding(top = 16.dp),
    )

    OutlinedTextField(
      value = answer,
      onValueChange = {
        answer = it
        validationErrorRes = null
      },
      label = { Text(stringResource(R.string.secure_folder_answer)) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    )

    val shownError = if (validationErrorRes != null) stringResource(validationErrorRes!!) else error
    if (shownError != null) {
      Text(
        text = shownError,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 8.dp),
      )
    }

    Spacer(modifier = Modifier.height(28.dp))

    Button(
      onClick = {
        when {
          pin.length != pinLength -> validationErrorRes = R.string.secure_folder_error_pin_incomplete
          pin != confirmPin -> validationErrorRes = R.string.secure_folder_error_pins_dont_match
          answer.isBlank() -> validationErrorRes = R.string.secure_folder_error_answer_question
          else -> onSubmit(pin, question, answer)
        }
      },
      modifier = Modifier.fillMaxWidth().height(54.dp),
      shape = AppShapeScale.large,
    ) {
      Text(
        text = stringResource(R.string.secure_folder_finish_setup),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
      )
    }
  }
}

@Composable
private fun ChoosePinContent(
  title: String,
  subtitle: String,
  error: String?,
  onSubmit: (String) -> Unit,
) {
  var pin by rememberSaveable { mutableStateOf("") }
  var confirmPin by rememberSaveable { mutableStateOf("") }
  var showPin by rememberSaveable { mutableStateOf(false) }
  val pinLength = SecureFolderPreferences.PIN_LENGTH
  var mismatchErrorRes by remember { mutableStateOf<Int?>(null) }

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .imePadding()
        .padding(vertical = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(modifier = Modifier.height(16.dp))

    Surface(
      modifier = Modifier.size(72.dp),
      shape = AppShapeScale.extraLarge,
      color = MaterialTheme.colorScheme.primaryContainer,
      tonalElevation = 2.dp,
    ) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxSize(),
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.Security,
          contentDescription = null,
          modifier = Modifier.size(36.dp),
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
      }
    }

    Spacer(modifier = Modifier.height(16.dp))

    Text(
      text = title,
      style = MaterialTheme.typography.headlineMedium,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurface,
    )

    Spacer(modifier = Modifier.height(8.dp))

    Text(
      text = subtitle,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )

    Spacer(modifier = Modifier.height(28.dp))


    PinField(
      value = pin,
      onValueChange = {
        pin = it.filter(Char::isDigit).take(pinLength)
        mismatchErrorRes = null
      },
      showPin = showPin,
      onToggleShowPin = { showPin = !showPin },
      label = stringResource(R.string.secure_folder_new_pin),
    )

    PinField(
      value = confirmPin,
      onValueChange = {
        confirmPin = it.filter(Char::isDigit).take(pinLength)
        mismatchErrorRes = null
      },
      showPin = showPin,
      onToggleShowPin = { showPin = !showPin },
      label = stringResource(R.string.secure_folder_confirm_pin),
      modifier = Modifier.padding(top = 12.dp),
    )

    val shownError = if (mismatchErrorRes != null) stringResource(mismatchErrorRes!!) else error
    if (shownError != null) {
      Text(
        text = shownError,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 8.dp),
      )
    }

    Spacer(modifier = Modifier.height(28.dp))

    Button(
      onClick = {
        when {
          pin.length != pinLength -> mismatchErrorRes = R.string.secure_folder_error_pin_incomplete
          pin != confirmPin -> mismatchErrorRes = R.string.secure_folder_error_pins_dont_match
          else -> onSubmit(pin)
        }
      },
      modifier = Modifier.fillMaxWidth().height(54.dp),
      shape = AppShapeScale.large,
    ) {
      Text(
        text = stringResource(R.string.secure_folder_next),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
      )
    }
  }
}

@Composable
private fun SecurityQuestionAnswerContent(
  question: String,
  error: String?,
  onSubmit: (String) -> Boolean,
  onUseScreenLock: (() -> Unit)?,
  onCancel: () -> Unit,
) {
  var answer by rememberSaveable { mutableStateOf("") }

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .imePadding()
        .padding(vertical = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(modifier = Modifier.height(16.dp))

    Surface(
      modifier = Modifier.size(72.dp),
      shape = AppShapeScale.extraLarge,
      color = MaterialTheme.colorScheme.primaryContainer,
      tonalElevation = 2.dp,
    ) {
      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxSize(),
      ) {
        Icon(
          imageVector = Icons.RoundedFilled.HelpOutline,
          contentDescription = null,
          modifier = Modifier.size(36.dp),
          tint = MaterialTheme.colorScheme.onPrimaryContainer,
        )
      }
    }

    Spacer(modifier = Modifier.height(16.dp))

    Text(
      text = stringResource(R.string.secure_folder_answer_security_question),
      style = MaterialTheme.typography.headlineMedium,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurface,
    )

    Spacer(modifier = Modifier.height(8.dp))

    Text(
      text = question.ifBlank { stringResource(R.string.secure_folder_no_question_set) },
      style = MaterialTheme.typography.bodyLarge,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Spacer(modifier = Modifier.height(28.dp))

    OutlinedTextField(
      value = answer,
      onValueChange = { answer = it },
      label = { Text(stringResource(R.string.secure_folder_answer)) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth(),
    )

    if (error != null) {
      Text(
        text = error,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 8.dp),
      )
    }

    Spacer(modifier = Modifier.height(28.dp))

    Button(
      onClick = { val _ = onSubmit(answer) },
      enabled = answer.isNotBlank(),
      modifier = Modifier.fillMaxWidth().height(54.dp),
      shape = AppShapeScale.large,
    ) {
      Text(
        text = stringResource(R.string.secure_folder_verify),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
      )
    }

    if (onUseScreenLock != null) {
      Spacer(modifier = Modifier.height(8.dp))
      OutlinedButton(
        onClick = onUseScreenLock,
        modifier = Modifier.fillMaxWidth().height(54.dp),
        shape = AppShapeScale.large,
      ) {
        Text(stringResource(R.string.secure_folder_recover_with_screen_lock))
      }
    }

    Spacer(modifier = Modifier.height(8.dp))

    OutlinedButton(
      onClick = onCancel,
      modifier = Modifier.fillMaxWidth().height(54.dp),
      shape = AppShapeScale.large,
    ) {
      Text(
        text = stringResource(R.string.generic_cancel),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
      )
    }
  }
}

/**
 * Single PIN entry field shared by the entry/setup screens, with a trailing eye toggle to
 * reveal/hide the digits (masked by default: the secure field's hidden obfuscation mode).
 */
@Composable
internal fun PinField(
  value: String,
  onValueChange: (String) -> Unit,
  showPin: Boolean,
  onToggleShowPin: () -> Unit,
  modifier: Modifier = Modifier,
  label: String = stringResource(R.string.secure_folder_pin),
  onDone: () -> Unit = {},
) {
  AppSecureTextField(
    value = value,
    onValueChange = { onValueChange(it) },
    label = { Text(label) },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
    keyboardActions = KeyboardActions(onDone = { onDone() }),
    textObfuscationMode = if (showPin) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
    trailingIcon = {
      IconButton(onClick = onToggleShowPin) {
        Icon(
          if (showPin) Icons.RoundedFilled.VisibilityOff else Icons.RoundedFilled.Visibility,
          contentDescription =
            if (showPin) {
              stringResource(R.string.secure_folder_hide_pin)
            } else {
              stringResource(R.string.secure_folder_show_pin)
            },
        )
      }
    },
    modifier = modifier.fillMaxWidth(),
  )
}

/**
 * Keeps Secure Folder content out of screenshots, screen recordings and the Recents thumbnail
 * while this composable is shown.
 */
@Composable
internal fun SecureWindowEffect() {
  val activity = LocalContext.current.findActivity() ?: return
  DisposableEffect(activity) {
    SecureWindowFlag.acquire(activity)
    onDispose { SecureWindowFlag.release(activity) }
  }
}

/**
 * Reference-counted FLAG_SECURE: during a navigation transition the gate and the unlocked grid are
 * both composed, so the leaving screen must not clear the flag the arriving one still needs.
 */
private object SecureWindowFlag {
  private val holders = java.util.WeakHashMap<Activity, Int>()

  @Synchronized
  fun acquire(activity: Activity) {
    val count = holders[activity] ?: 0
    if (count == 0) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    holders[activity] = count + 1
  }

  @Synchronized
  fun release(activity: Activity) {
    val count = (holders[activity] ?: 1) - 1
    if (count <= 0) {
      holders.remove(activity)
      activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    } else {
      holders[activity] = count
    }
  }
}

private tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }
