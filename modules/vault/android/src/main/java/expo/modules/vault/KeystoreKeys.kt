package expo.modules.vault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/** Non-exportable keys held by Android Keystore. */
object KeystoreKeys {
  /** Mixed into the PIN key, so guessing has to happen on this device. */
  const val PEPPER = "lucky.vault.pepper"

  /** Authenticates the failed-attempt counter. */
  const val STATE = "lucky.vault.state"

  /** Wraps the master key; usable only right after a fingerprint. */
  const val BIOMETRIC = "lucky.vault.biometric"

  const val PROVIDER = "AndroidKeyStore"

  private fun store() = KeyStore.getInstance(PROVIDER).apply { load(null) }

  fun createHmac(alias: String) {
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, PROVIDER)
    generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN).build())
    generator.generateKey()
  }

  fun get(alias: String): SecretKey? = store().getKey(alias, null) as? SecretKey

  fun hmac(alias: String, data: ByteArray): ByteArray {
    val key = get(alias)
      ?: throw VaultException("ERR_KEY_LOST", "This phone no longer holds the vault key. Use your recovery code.")
    return Mac.getInstance("HmacSHA256").run {
      init(key)
      doFinal(data)
    }
  }

  fun delete(alias: String) {
    store().run { if (containsAlias(alias)) deleteEntry(alias) }
  }
}
