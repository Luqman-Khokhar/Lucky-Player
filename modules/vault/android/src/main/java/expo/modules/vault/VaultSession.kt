package expo.modules.vault

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArraySet

/** The only place the master key lives. It never crosses to JavaScript. */
object VaultSession {
  private var masterKey: ByteArray? = null
  private var timeoutMs = 30_000L
  private var lastActivity = 0L

  /** A transfer is running: the inactivity timer waits for it. Leaving the app still locks. */
  private var working = false

  /** Media is playing in the foreground: watching is using the vault, so the inactivity timer waits. */
  private var playing = false

  private val lockListeners = CopyOnWriteArraySet<() -> Unit>()

  /** While the app has a system picker or prompt open, leaving the foreground does not lock, up to this time. */
  private var dialogUntil = 0L

  /** The app is behind something else. */
  private var away = false

  @Volatile var onLock: (() -> Unit)? = null

  private val handler = Handler(Looper.getMainLooper())
  private val tick = object : Runnable {
    override fun run() {
      if (checkExpiry()) handler.postDelayed(this, TICK_MS)
    }
  }

  @Synchronized
  fun open(key: ByteArray, timeoutSec: Int) {
    // Left while the key was still being derived: stay locked.
    if (away && dialogUntil == 0L) {
      key.fill(0)
      return
    }
    masterKey?.fill(0)
    masterKey = key
    timeoutMs = timeoutSec * 1000L
    lastActivity = now()
    dialogUntil = 0
    handler.removeCallbacks(tick)
    handler.postDelayed(tick, TICK_MS)
  }

  /** A copy for one operation; the caller zeroes it. */
  fun copyKey(): ByteArray {
    requireUnlocked()
    return synchronized(this) { masterKey?.copyOf() } ?: throw VaultException("ERR_LOCKED", "The vault is locked")
  }

  val isOpen: Boolean
    @Synchronized get() = masterKey != null

  @Synchronized
  fun setWorking(value: Boolean) {
    working = value
    lastActivity = now()
  }

  @Synchronized
  fun setPlaying(value: Boolean) {
    if (playing == value) return
    playing = value
    lastActivity = now()
  }

  /** For whatever is showing vault content. Called on the thread that locked. */
  fun addLockListener(listener: () -> Unit) {
    lockListeners.add(listener)
  }

  fun removeLockListener(listener: () -> Unit) {
    lockListeners.remove(listener)
  }

  fun lock() {
    synchronized(this) {
      val key = masterKey ?: return
      key.fill(0)
      masterKey = null
      dialogUntil = 0
    }
    handler.removeCallbacks(tick)
    lockListeners.forEach { it() }
    onLock?.invoke()
  }

  /** Locks when the time is up. Returns whether the vault is still open. */
  fun checkExpiry(): Boolean {
    val expired = synchronized(this) {
      if (masterKey == null) return false
      val time = now()
      if (dialogUntil > 0) time > dialogUntil else !working && !playing && time - lastActivity >= timeoutMs
    }
    if (expired) lock()
    return !expired
  }

  fun requireUnlocked() {
    if (!checkExpiry()) throw VaultException("ERR_LOCKED", "The vault is locked")
  }

  @Synchronized
  fun touch() {
    lastActivity = now()
  }

  @Synchronized
  fun setTimeout(seconds: Int) {
    timeoutMs = seconds * 1000L
    lastActivity = now()
  }

  @Synchronized
  fun expectDialog() {
    dialogUntil = now() + DIALOG_MS
  }

  @Synchronized
  fun dialogClosed() {
    dialogUntil = 0
    lastActivity = now()
  }

  fun enteredBackground() {
    if (synchronized(this) { away = true; dialogUntil == 0L }) lock()
  }

  fun enteredForeground() {
    synchronized(this) { away = false }
    checkExpiry()
    dialogClosed()
  }

  private fun now() = SystemClock.elapsedRealtime()

  private const val TICK_MS = 1000L
  private const val DIALOG_MS = 120_000L
}
