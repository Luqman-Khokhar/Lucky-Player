package expo.modules.vault

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import expo.modules.vault.crypto.VaultKeys
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * Failed attempts and the wait they caused, MAC'd with a Keystore key so the file cannot be edited. The wait is
 * measured with the time since boot, so changing the clock does nothing; after a restart it starts over.
 */
class LockoutStore(private val context: Context, private val file: File) {
  private class State(val failures: Int, val boot: Int, val startedAt: Long)

  private val boot: Int
    get() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

  private fun write(failures: Int): State {
    val state = State(failures, boot, SystemClock.elapsedRealtime())
    val body = ByteArrayOutputStream()
    DataOutputStream(body).run {
      writeInt(state.failures)
      writeInt(state.boot)
      writeLong(state.startedAt)
    }
    val bytes = body.toByteArray()
    file.writeAtomically(bytes + KeystoreKeys.hmac(KeystoreKeys.STATE, bytes))
    return state
  }

  private fun read(): State {
    val bytes = if (file.exists()) file.readBytes() else null
    if (bytes != null && bytes.size == BODY_SIZE + MAC_SIZE) {
      val body = bytes.copyOfRange(0, BODY_SIZE)
      if (MessageDigest.isEqual(KeystoreKeys.hmac(KeystoreKeys.STATE, body), bytes.copyOfRange(BODY_SIZE, bytes.size))) {
        val input = DataInputStream(body.inputStream())
        val state = State(input.readInt(), input.readInt(), input.readLong())
        return if (state.boot == boot) state else write(state.failures)
      }
    }
    // Missing or edited: assume the worst.
    return write(TAMPERED_FAILURES)
  }

  private fun remaining(state: State): Long {
    val wait = VaultKeys.lockoutSeconds(state.failures) * 1000
    return (wait - (SystemClock.elapsedRealtime() - state.startedAt)).coerceIn(0, wait)
  }

  fun remainingMs(): Long = remaining(read())

  /** Counts the attempt before it is checked, so killing the app mid-check does not give a free guess. */
  fun beginAttempt() {
    val state = read()
    if (remaining(state) > 0) throw VaultException("ERR_LOCKED_OUT", "Too many wrong attempts. Wait and try again.")
    write(state.failures + 1)
  }

  fun clear() {
    write(0)
  }

  private companion object {
    const val BODY_SIZE = 16
    const val MAC_SIZE = 32
    const val TAMPERED_FAILURES = 100
  }
}
