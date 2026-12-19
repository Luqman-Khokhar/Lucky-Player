package expo.modules.vlcplayer.cast

import android.os.SystemClock
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * Everything waiting to be written to one laptop, in order. Writes happen on a pool thread, never on the caller's, so
 * a laptop on a bad connection can only hold up itself: its queue is bounded, and a laptop that falls too far behind
 * on video is dropped by [onOverflow]. Text (control messages) is never dropped.
 */
internal class CastOutbox(
  private val socket: CastWebSocket,
  private val pool: Executor,
  /** Called once, on whichever thread was sending, when video piled up beyond [MAX_QUEUED_BYTES]. */
  private val onOverflow: () -> Unit
) {
  private class Item(
    val text: String? = null,
    val data: ByteArray? = null,
    val closeAfter: Boolean = false,
    val heartbeat: Boolean = false
  ) {
    val size: Int get() = text?.length ?: data?.size ?: 0
  }

  private val lock = Any()

  // Guarded by lock.
  private val queue = ArrayDeque<Item>()
  private var queuedBytes = 0L
  private var draining = false
  private var heartbeatQueued = false
  private var dead = false

  /** When the write in progress began (elapsed realtime), 0 between writes. */
  @Volatile
  private var writeStartedMs = 0L

  fun sendText(text: String) {
    enqueue(Item(text = text), binary = false)
  }

  fun sendBinary(data: ByteArray) {
    enqueue(Item(data = data), binary = true)
  }

  /** At most one heartbeat waits in the queue; a laptop that is not reading must not collect a pile of them. */
  fun sendHeartbeat(text: String) {
    synchronized(lock) {
      if (dead || heartbeatQueued) return
      heartbeatQueued = true
    }
    enqueue(Item(text = text, heartbeat = true), binary = false)
  }

  /** Sends [farewell] after what is already queued, then closes. A connection that is already dead is just closed. */
  fun closeWith(farewell: String?) {
    val alive = synchronized(lock) { !dead }
    if (!alive) {
      socket.abort()
      return
    }
    if (farewell != null) enqueue(Item(text = farewell), binary = false)
    enqueue(Item(closeAfter = true), binary = false)
  }

  /** Forgets everything queued; used when the same laptop reconnects on a new connection. */
  fun discard() {
    synchronized(lock) { markDeadLocked() }
  }

  /** True (and the socket is cut) when one write has been stuck longer than [WRITE_DEADLINE_MS]. */
  fun abortIfStuck(): Boolean {
    val since = writeStartedMs
    if (since == 0L || SystemClock.elapsedRealtime() - since <= WRITE_DEADLINE_MS) return false
    synchronized(lock) { markDeadLocked() }
    socket.abort()
    return true
  }

  private fun markDeadLocked() {
    dead = true
    queue.clear()
    queuedBytes = 0L
    heartbeatQueued = false
  }

  private fun enqueue(item: Item, binary: Boolean) {
    var overflow = false
    var start = false
    synchronized(lock) {
      if (dead) {
        if (item.heartbeat) heartbeatQueued = false
        return
      }
      if (binary && queuedBytes + item.size > MAX_QUEUED_BYTES) {
        markDeadLocked()
        overflow = true
      } else {
        queue.addLast(item)
        queuedBytes += item.size
        if (!draining) {
          draining = true
          start = true
        }
      }
    }
    if (overflow) {
      onOverflow()
      return
    }
    if (start) {
      try {
        pool.execute { drain() }
      } catch (e: RejectedExecutionException) {
        synchronized(lock) {
          markDeadLocked()
          draining = false
        }
        socket.abort()
      }
    }
  }

  // One drain runs at a time per laptop, which is what keeps its messages in order.
  private fun drain() {
    try {
      while (true) {
        val item = synchronized(lock) {
          val next = queue.removeFirstOrNull()
          if (next == null) {
            draining = false
            return
          }
          queuedBytes -= next.size
          if (next.heartbeat) heartbeatQueued = false
          next
        }
        if (item.closeAfter) {
          socket.close()
          synchronized(lock) { markDeadLocked() }
          continue
        }
        writeStartedMs = SystemClock.elapsedRealtime()
        val sent = try {
          if (item.text != null) socket.sendText(item.text) else socket.sendBinary(item.data ?: ByteArray(0))
        } finally {
          writeStartedMs = 0L
        }
        if (!sent) {
          synchronized(lock) {
            markDeadLocked()
            draining = false
          }
          return
        }
      }
    } catch (e: RuntimeException) {
      synchronized(lock) {
        markDeadLocked()
        draining = false
      }
      socket.abort()
    }
  }

  companion object {
    /** Video waiting for one laptop beyond this means it cannot keep up; about ten seconds at the top bitrate. */
    const val MAX_QUEUED_BYTES = 8L * 1024 * 1024

    /** One write that takes longer than this is a connection that stopped reading. */
    const val WRITE_DEADLINE_MS = 8_000L
  }
}
