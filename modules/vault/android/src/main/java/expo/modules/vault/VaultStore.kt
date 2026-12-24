package expo.modules.vault

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import expo.modules.vault.crypto.VaultKeys
import org.json.JSONObject
import java.io.File
import javax.crypto.Cipher

/**
 * The vault on disk, in the no-backup directory so Android never copies it off the phone. The header holds the
 * wrapped master key, one entry per unlock method under "slots".
 */
class VaultStore(private val context: Context) {
  val dir = File(context.noBackupFilesDir, "vault")
  private val headerFile = File(dir, "header.json")
  private val lockout = LockoutStore(context, File(dir, "lockout.bin"))

  val exists: Boolean get() = headerFile.exists()

  private fun header(): JSONObject {
    if (!exists) throw VaultException("ERR_NO_VAULT", "There is no vault yet")
    return JSONObject(headerFile.readText())
  }

  private fun save(header: JSONObject) = headerFile.writeAtomically(header.toString().toByteArray())

  fun lockoutMs(): Long =
    try {
      if (exists) lockout.remainingMs() else 0L
    } catch (_: VaultException) {
      // The counter key is gone: the unlock screen must still open so the recovery code can be used.
      0L
    }

  fun status(): Map<String, Any?> {
    // Looking is enough to notice new fingerprints and turn the biometric slot off.
    if (exists) biometricSlot()?.let { if (Biometrics.decryptCipher(it.bytes("nonce")) == null) invalidateBiometric() }
    val header = if (exists) header() else null
    val slots = header?.getJSONObject("slots")
    return mapOf(
      "exists" to (header != null),
      "secretKind" to slots?.getJSONObject(VaultKeys.SLOT_PIN)?.getString("kind"),
      "hasRecovery" to (slots?.has(VaultKeys.SLOT_RECOVERY) == true),
      "timeoutSec" to (header?.getInt("timeoutSec") ?: DEFAULT_TIMEOUT_SEC),
      "lockoutMs" to lockoutMs(),
      "biometric" to mapOf(
        "availability" to Biometrics.availability(context),
        "enabled" to (slots?.has(VaultKeys.SLOT_BIOMETRIC) == true),
        "invalidated" to (header?.optBoolean("biometricInvalidated") == true)
      )
    )
  }

  fun create(secret: String, recoveryCode: String?) {
    if (exists) throw VaultException("ERR_EXISTS", "The vault already exists")
    val kind = requireKind(secret)
    val code = recoveryCode?.let { requireCode(it) }
    dir.deleteRecursively()
    if (!dir.mkdirs()) throw VaultException("ERR_STORAGE", "Could not create the vault")
    KeystoreKeys.createHmac(KeystoreKeys.PEPPER)
    KeystoreKeys.createHmac(KeystoreKeys.STATE)
    KeystoreKeys.delete(KeystoreKeys.BIOMETRIC)
    val master = VaultKeys.randomBytes(VaultKeys.KEY_SIZE)
    val slots = JSONObject().put(VaultKeys.SLOT_PIN, pinSlot(secret, kind, master, calibrate()))
    if (code != null) {
      val salt = VaultKeys.randomBytes(VaultKeys.SALT_SIZE)
      val wrapped = VaultKeys.wrap(VaultKeys.recoveryKek(code, salt), master, VaultKeys.SLOT_RECOVERY)
      slots.put(VaultKeys.SLOT_RECOVERY, slot(wrapped).put("salt", salt.base64()))
    }
    lockout.clear()
    save(JSONObject().put("version", 1).put("timeoutSec", DEFAULT_TIMEOUT_SEC).put("slots", slots))
    VaultSession.open(master, DEFAULT_TIMEOUT_SEC)
  }

  fun unlock(secret: String): Boolean {
    val header = header()
    val master = openWithSecret(header, secret) ?: return false
    VaultSession.open(master, header.getInt("timeoutSec"))
    return true
  }

  fun changeSecret(current: String, next: String): Boolean {
    val kind = requireKind(next)
    val header = header()
    val master = openWithSecret(header, current) ?: return false
    replacePin(header, next, kind, master)
    master.fill(0)
    VaultSession.touch()
    return true
  }

  /** The recovery code is too long to guess, so it works during a PIN lockout. */
  fun recover(recoveryCode: String, next: String): Boolean {
    val kind = requireKind(next)
    val header = header()
    val slot = header.getJSONObject("slots").optJSONObject(VaultKeys.SLOT_RECOVERY) ?: return false
    val code = VaultKeys.normalizeRecoveryCode(recoveryCode) ?: return false
    val kek = VaultKeys.recoveryKek(code, slot.bytes("salt"))
    val master = VaultKeys.unwrap(kek, slot.wrapped(), VaultKeys.SLOT_RECOVERY) ?: return false
    // The old Keystore keys may be what was lost. A key that is still there is kept: replacing it before the new
    // PIN slot is saved would break the old PIN if the save failed.
    if (KeystoreKeys.get(KeystoreKeys.PEPPER) == null) KeystoreKeys.createHmac(KeystoreKeys.PEPPER)
    if (KeystoreKeys.get(KeystoreKeys.STATE) == null) KeystoreKeys.createHmac(KeystoreKeys.STATE)
    // A new lock: fingerprint unlock has to be asked for again.
    KeystoreKeys.delete(KeystoreKeys.BIOMETRIC)
    header.getJSONObject("slots").remove(VaultKeys.SLOT_BIOMETRIC)
    replacePin(header, next, kind, master)
    lockout.clear()
    VaultSession.open(master, header.getInt("timeoutSec"))
    return true
  }

  /** Fingerprint unlock is only turned on by someone who knows the PIN. */
  fun verifySecret(secret: String): Boolean {
    VaultSession.requireUnlocked()
    val master = openWithSecret(header(), secret) ?: return false
    master.fill(0)
    return true
  }

  fun biometricEncryptCipher(): Cipher {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || Biometrics.availability(context) != "available") {
      throw VaultException("ERR_NO_BIOMETRIC", "Add a fingerprint in the phone's settings first")
    }
    // Making the new key replaces the old one, so the old slot stops working now.
    removeBiometricSlot()
    return Biometrics.encryptCipher()
  }

  fun saveBiometric(cipher: Cipher) {
    val master = VaultSession.copyKey()
    cipher.updateAAD(VaultKeys.slotAad(VaultKeys.SLOT_BIOMETRIC))
    val wrapped = VaultKeys.Wrapped(cipher.iv, cipher.doFinal(master))
    master.fill(0)
    val header = header()
    header.getJSONObject("slots").put(VaultKeys.SLOT_BIOMETRIC, slot(wrapped))
    header.remove("biometricInvalidated")
    save(header)
    VaultSession.touch()
  }

  fun biometricDecryptCipher(): Cipher {
    val slot = biometricSlot() ?: throw VaultException("ERR_NO_BIOMETRIC", "Fingerprint unlock is off. Use your vault PIN.")
    return Biometrics.decryptCipher(slot.bytes("nonce")) ?: run {
      invalidateBiometric()
      throw VaultException("ERR_BIOMETRIC_CHANGED", "The fingerprints on this phone changed. Use your vault PIN.")
    }
  }

  fun unlockWithBiometric(cipher: Cipher) {
    val slot = biometricSlot() ?: throw Biometrics.failed()
    cipher.updateAAD(VaultKeys.slotAad(VaultKeys.SLOT_BIOMETRIC))
    VaultSession.open(cipher.doFinal(slot.bytes("key")), header().getInt("timeoutSec"))
  }

  fun disableBiometric() {
    VaultSession.requireUnlocked()
    removeBiometricSlot()
    KeystoreKeys.delete(KeystoreKeys.BIOMETRIC)
  }

  private fun biometricSlot(): JSONObject? = header().getJSONObject("slots").optJSONObject(VaultKeys.SLOT_BIOMETRIC)

  private fun removeBiometricSlot() {
    val header = header()
    header.getJSONObject("slots").remove(VaultKeys.SLOT_BIOMETRIC)
    header.remove("biometricInvalidated")
    save(header)
  }

  private fun invalidateBiometric() {
    KeystoreKeys.delete(KeystoreKeys.BIOMETRIC)
    val header = header()
    header.getJSONObject("slots").remove(VaultKeys.SLOT_BIOMETRIC)
    save(header.put("biometricInvalidated", true))
  }

  fun setTimeout(seconds: Int) {
    VaultSession.requireUnlocked()
    val value = seconds.coerceIn(MIN_TIMEOUT_SEC, MAX_TIMEOUT_SEC)
    save(header().put("timeoutSec", value))
    VaultSession.setTimeout(value)
  }

  /** Crypto-erase: with the wrapped keys and the Keystore keys gone, whatever is left on flash cannot be read. */
  fun reset() {
    VaultSession.lock()
    headerFile.delete()
    KeystoreKeys.delete(KeystoreKeys.PEPPER)
    KeystoreKeys.delete(KeystoreKeys.STATE)
    KeystoreKeys.delete(KeystoreKeys.BIOMETRIC)
    if (dir.exists() && !dir.deleteRecursively()) throw VaultException("ERR_STORAGE", "Some vault files could not be removed")
  }

  private fun openWithSecret(header: JSONObject, secret: String): ByteArray? {
    lockout.beginAttempt()
    val slot = header.getJSONObject("slots").getJSONObject(VaultKeys.SLOT_PIN)
    val kek = VaultKeys.pinKek(secret, slot.bytes("salt"), slot.getInt("iterations"), ::pepper)
    val master = VaultKeys.unwrap(kek, slot.wrapped(), VaultKeys.SLOT_PIN)
    kek.fill(0)
    if (master != null) lockout.clear()
    return master
  }

  private fun replacePin(header: JSONObject, secret: String, kind: String, master: ByteArray) {
    val slots = header.getJSONObject("slots")
    val iterations = slots.getJSONObject(VaultKeys.SLOT_PIN).getInt("iterations")
    slots.put(VaultKeys.SLOT_PIN, pinSlot(secret, kind, master, iterations))
    save(header)
  }

  private fun pepper(data: ByteArray) = KeystoreKeys.hmac(KeystoreKeys.PEPPER, data)

  private fun pinSlot(secret: String, kind: String, master: ByteArray, iterations: Int): JSONObject {
    val salt = VaultKeys.randomBytes(VaultKeys.SALT_SIZE)
    val kek = VaultKeys.pinKek(secret, salt, iterations, ::pepper)
    val wrapped = VaultKeys.wrap(kek, master, VaultKeys.SLOT_PIN)
    kek.fill(0)
    return slot(wrapped).put("salt", salt.base64()).put("kind", kind).put("iterations", iterations)
  }

  /** PBKDF2 rounds that take about [TARGET_MS] on this phone. */
  private fun calibrate(): Int {
    val salt = ByteArray(VaultKeys.SALT_SIZE)
    val probe = "000000".toCharArray()
    VaultKeys.pbkdf2(probe, salt, PROBE_ITERATIONS)
    val start = SystemClock.elapsedRealtimeNanos()
    VaultKeys.pbkdf2(probe, salt, PROBE_ITERATIONS)
    val elapsed = (SystemClock.elapsedRealtimeNanos() - start).coerceAtLeast(1)
    return (PROBE_ITERATIONS * TARGET_MS * 1_000_000 / elapsed).coerceIn(MIN_ITERATIONS, MAX_ITERATIONS).toInt()
  }

  private fun requireKind(secret: String) = VaultKeys.secretKind(secret)
    ?: throw VaultException("ERR_WEAK_SECRET", "Use 6 to 12 digits, or a password of 8 or more letters and digits")

  private fun requireCode(code: String) = VaultKeys.normalizeRecoveryCode(code)
    ?: throw VaultException("ERR_CODE", "That is not a recovery code")

  private fun slot(wrapped: VaultKeys.Wrapped) = JSONObject()
    .put("nonce", wrapped.nonce.base64())
    .put("key", wrapped.data.base64())

  private fun ByteArray.base64() = Base64.encodeToString(this, Base64.NO_WRAP)

  private fun JSONObject.bytes(name: String) = Base64.decode(getString(name), Base64.NO_WRAP)

  private fun JSONObject.wrapped() = VaultKeys.Wrapped(bytes("nonce"), bytes("key"))

  private companion object {
    const val DEFAULT_TIMEOUT_SEC = 30
    const val MIN_TIMEOUT_SEC = 15
    const val MAX_TIMEOUT_SEC = 600
    const val TARGET_MS = 400L
    const val PROBE_ITERATIONS = 20_000
    const val MIN_ITERATIONS = 100_000L
    const val MAX_ITERATIONS = 3_000_000L
  }
}
