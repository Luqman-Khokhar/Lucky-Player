package expo.modules.vault

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/**
 * Strong biometrics only, with no fallback to the phone's screen lock: the fallback is the vault PIN. Android does
 * not say which finger matched, so every fingerprint enrolled on the phone is accepted.
 */
object Biometrics {
  private const val TRANSFORMATION = "AES/GCM/NoPadding"

  fun availability(context: Context): String = when (BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG)) {
    BiometricManager.BIOMETRIC_SUCCESS -> "available"
    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "none_enrolled"
    BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "no_hardware"
    else -> "unavailable"
  }

  /** A fresh key and a cipher ready to be authorized for wrapping. */
  @RequiresApi(Build.VERSION_CODES.O)
  fun encryptCipher(): Cipher {
    val spec = KeyGenParameterSpec.Builder(
      KeystoreKeys.BIOMETRIC,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .setUserAuthenticationRequired(true)
      .setInvalidatedByBiometricEnrollment(true)
    // Both forms mean "a biometric for every use".
    if (Build.VERSION.SDK_INT >= 30) spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
    else @Suppress("DEPRECATION") spec.setUserAuthenticationValidityDurationSeconds(-1)
    KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KeystoreKeys.PROVIDER).run {
      init(spec.build())
      generateKey()
    }
    return Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, KeystoreKeys.get(KeystoreKeys.BIOMETRIC)) }
  }

  /** Null when the key is gone for good: a fingerprint was added, or the screen lock was removed. */
  fun decryptCipher(nonce: ByteArray): Cipher? =
    try {
      KeystoreKeys.get(KeystoreKeys.BIOMETRIC)?.let { key ->
        Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce)) }
      }
    } catch (_: KeyPermanentlyInvalidatedException) {
      null
    } catch (_: UnrecoverableKeyException) {
      null
    }

  /** Must be called on the main thread. Exactly one of the callbacks runs. */
  fun prompt(
    activity: FragmentActivity,
    title: String,
    cipher: Cipher,
    onSuccess: (Cipher) -> Unit,
    onError: (VaultException) -> Unit
  ) {
    val callback = object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
        val authorized = result.cryptoObject?.cipher
        if (authorized != null) onSuccess(authorized) else onError(failed())
      }

      override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
        onError(
          when (errorCode) {
            BiometricPrompt.ERROR_USER_CANCELED,
            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
            BiometricPrompt.ERROR_CANCELED -> VaultException("ERR_CANCELLED", "Cancelled")
            BiometricPrompt.ERROR_LOCKOUT ->
              VaultException("ERR_BIOMETRIC_LOCKOUT", "Too many tries. Wait a moment, or use your vault PIN.")
            BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
              VaultException("ERR_BIOMETRIC_LOCKOUT", "The fingerprint sensor is locked. Use your vault PIN.")
            else -> failed()
          }
        )
      }
    }
    val info = BiometricPrompt.PromptInfo.Builder()
      .setTitle(title)
      .setSubtitle("Any fingerprint enrolled on this phone works")
      .setNegativeButtonText("Use PIN")
      .setAllowedAuthenticators(BIOMETRIC_STRONG)
      .build()
    BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
      .authenticate(info, BiometricPrompt.CryptoObject(cipher))
  }

  fun failed() = VaultException("ERR_BIOMETRIC", "The fingerprint could not be used. Use your vault PIN.")
}
