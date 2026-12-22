/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.securefolder

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Remembers the one authentication request that may still complete; a later request or a use retires it. */
internal class SingleUseToken<T : Any> {
  private val current = AtomicReference<T?>(null)

  fun issue(token: T) = current.set(token)

  /** True once for the token that was issued last; stale, repeated or unknown tokens are refused. */
  fun consume(token: T?): Boolean = token != null && current.compareAndSet(token, null)

  fun clear() = current.set(null)

  /** Retires [token] only; a callback from an older request cannot cancel a newer one. */
  fun clear(token: T) {
    current.compareAndSet(token, null)
  }
}

/**
 * Device-credential proof for the destructive Secure Folder reset. The proof is a Keystore operation
 * that only succeeds after the user confirmed the screen lock, so a callback alone never authorizes the reset.
 * It uses its own key, so an earlier unlock or recovery confirmation cannot authorize a reset.
 *
 * Android 11+: the key needs authentication for every use and the prompt carries the cipher, so each reset
 * needs its own confirmation. Before Android 11 credentials cannot be bound to a single use; the key is only
 * usable for [LEGACY_WINDOW_SECONDS] after a confirmation and is deleted after use.
 * shortcut: on API 26-29 a screen-lock confirmation from the last few seconds still counts, upgrade never (platform limit).
 */
internal object SecureFolderResetProof {
  private const val KEYSTORE = "AndroidKeyStore"
  private const val ALIAS = "quantummpv.secure-folder-reset.v1"
  private const val TRANSFORMATION = "AES/GCM/NoPadding"
  private const val LEGACY_WINDOW_SECONDS = 5
  private val CHALLENGE = "secure-folder-reset".toByteArray()

  private val pending = SingleUseToken<Cipher>()

  @Synchronized
  private fun key(): SecretKey {
    val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
    val builder =
      KeyGenParameterSpec
        .Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setUserAuthenticationRequired(true)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_DEVICE_CREDENTIAL)
    } else {
      @Suppress("DEPRECATION")
      builder.setUserAuthenticationValidityDurationSeconds(LEGACY_WINDOW_SECONDS)
    }
    return KeyGenerator
      .getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
      .apply { init(builder.build()) }
      .generateKey()
  }

  private fun deleteKey() {
    runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(ALIAS) }
  }

  /** Android 11+: a cipher to hand to the prompt, or null when no usable key exists. A newer cipher retires older ones. */
  fun newCipher(): Cipher? {
    fun init(): Cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
    val cipher =
      try {
        init()
      } catch (_: KeyPermanentlyInvalidatedException) {
        // A lock change invalidated the key; the retry is a fresh key that still needs the new confirmation.
        deleteKey()
        runCatching { init() }.getOrNull()
      } catch (_: Exception) {
        null
      }
    if (cipher != null) pending.issue(cipher) else pending.clear()
    return cipher
  }

  /** Android 11+: true only for the newest cipher once, and only if the keystore accepts it after authentication. */
  fun complete(authenticated: Cipher?): Boolean =
    pending.consume(authenticated) && runCatching { authenticated!!.doFinal(CHALLENGE) }.isSuccess

  /** Prompt for [cipher] closed without a result, or failed: that cipher can no longer complete. */
  fun cancel(cipher: Cipher) = pending.clear(cipher)

  /** Before Android 11: starts from a fresh key so a lock-confirmation window cannot be inherited from this key. */
  fun prepareLegacy(): Boolean {
    deleteKey()
    return runCatching { key() }.isSuccess
  }

  /** Before Android 11: true once if the lock was confirmed within the window; the key is deleted either way. */
  fun completeLegacy(): Boolean =
    try {
      runCatching {
        Cipher.getInstance(TRANSFORMATION).apply {
          init(Cipher.ENCRYPT_MODE, key())
          doFinal(CHALLENGE)
        }
      }.isSuccess
    } finally {
      deleteKey()
    }
}
