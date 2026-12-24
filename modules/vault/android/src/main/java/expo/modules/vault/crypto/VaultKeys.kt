package expo.modules.vault.crypto

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Key wrapping and unlock rules. Pure JVM, no Android imports.
 *
 * One random master key encrypts everything. It is stored only wrapped, once per "slot": "pin", "recovery" and
 * "biometric", each with its own key-encryption key over the same master key.
 */
object VaultKeys {
  const val KEY_SIZE = 32
  const val SALT_SIZE = 16
  const val SLOT_PIN = "pin"
  const val SLOT_RECOVERY = "recovery"
  const val SLOT_BIOMETRIC = "biometric"

  private const val NONCE_SIZE = 12
  private const val RECOVERY_LENGTH = 26
  private const val RECOVERY_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
  private const val FREE_ATTEMPTS = 4
  private const val FIRST_LOCKOUT_SECONDS = 30L
  private const val MAX_LOCKOUT_SECONDS = 3600L

  private val random = SecureRandom()

  class Wrapped(val nonce: ByteArray, val data: ByteArray)

  fun randomBytes(size: Int): ByteArray = ByteArray(size).also { random.nextBytes(it) }

  /** 6-12 digits, or 8-64 letters and digits with at least one letter. */
  fun secretKind(secret: String): String? = when {
    secret.all { it in '0'..'9' } -> if (secret.length in 6..12) "pin" else null
    secret.length in 8..64 && secret.all { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' } -> "password"
    else -> null
  }

  fun pbkdf2(secret: CharArray, salt: ByteArray, iterations: Int): ByteArray {
    val spec = PBEKeySpec(secret, salt, iterations, KEY_SIZE * 8)
    try {
      return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    } finally {
      spec.clearPassword()
    }
  }

  /** [pepper] is a keyed function that only this device can compute, so a copied header cannot be brute forced. */
  fun pinKek(secret: String, salt: ByteArray, iterations: Int, pepper: (ByteArray) -> ByteArray): ByteArray {
    val chars = secret.toCharArray()
    val stretched = pbkdf2(chars, salt, iterations)
    chars.fill(0.toChar())
    val peppered = pepper(stretched)
    stretched.fill(0)
    return Hkdf.derive(peppered, salt, "vault/pin".toByteArray(), KEY_SIZE).also { peppered.fill(0) }
  }

  /** The code carries 130 random bits, so it needs no stretching and survives a lost Keystore key. */
  fun recoveryKek(code: String, salt: ByteArray): ByteArray =
    Hkdf.derive(code.toByteArray(Charsets.US_ASCII), salt, "vault/recovery".toByteArray(), KEY_SIZE)

  /** Binds a wrapped key to its slot, so one slot cannot stand in for another. */
  fun slotAad(slot: String): ByteArray = "lvault-slot/1/$slot".toByteArray()

  private fun cipher(mode: Int, kek: ByteArray, nonce: ByteArray, slot: String): Cipher =
    Cipher.getInstance("AES/GCM/NoPadding").apply {
      init(mode, SecretKeySpec(kek, "AES"), GCMParameterSpec(128, nonce))
      updateAAD(slotAad(slot))
    }

  fun wrap(kek: ByteArray, masterKey: ByteArray, slot: String): Wrapped {
    val nonce = randomBytes(NONCE_SIZE)
    return Wrapped(nonce, cipher(Cipher.ENCRYPT_MODE, kek, nonce, slot).doFinal(masterKey))
  }

  /** Null when the key-encryption key is wrong or the slot was changed. */
  fun unwrap(kek: ByteArray, wrapped: Wrapped, slot: String): ByteArray? =
    try {
      cipher(Cipher.DECRYPT_MODE, kek, wrapped.nonce, slot).doFinal(wrapped.data)
    } catch (_: AEADBadTagException) {
      null
    }

  fun newRecoveryCode(): String =
    String(CharArray(RECOVERY_LENGTH) { RECOVERY_ALPHABET[random.nextInt(RECOVERY_ALPHABET.length)] })

  /** Accepts what a person types back: any case, spaces or dashes, and the look-alikes O, I and L. */
  fun normalizeRecoveryCode(input: String): String? {
    val code = input.uppercase(java.util.Locale.ROOT)
      .filterNot { it == '-' || it.isWhitespace() }
      .replace('O', '0')
      .replace('I', '1')
      .replace('L', '1')
    return code.takeIf { it.length == RECOVERY_LENGTH && it.all { c -> c in RECOVERY_ALPHABET } }
  }

  /** Wait after the given number of failures in a row: none for the first four, then 30 s doubling up to 1 h. */
  fun lockoutSeconds(failures: Int): Long {
    if (failures <= FREE_ATTEMPTS) return 0
    val doublings = minOf(failures - FREE_ATTEMPTS - 1, 20)
    return minOf(FIRST_LOCKOUT_SECONDS shl doublings, MAX_LOCKOUT_SECONDS)
  }
}
