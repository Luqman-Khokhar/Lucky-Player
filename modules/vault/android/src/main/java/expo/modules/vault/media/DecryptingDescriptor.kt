package expo.modules.vault.media

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.RequiresApi
import expo.modules.vault.VaultSession
import expo.modules.vault.storage.VaultReader
import java.io.IOException

/**
 * A seekable file descriptor that decrypts as it is read. It is handed to libVLC inside this process: there is no
 * provider, uri or temporary file that anything else could open.
 */
@RequiresApi(26)
internal class DecryptingDescriptor(context: Context, private val reader: VaultReader) {
  private val thread = HandlerThread("vault-read").apply { start() }
  private val handler = Handler(thread.looper)

  val descriptor: ParcelFileDescriptor = try {
    context.getSystemService(StorageManager::class.java)
      .openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, Callback(), handler)
  } catch (e: IOException) {
    reader.close()
    thread.quitSafely()
    throw e
  }

  /** Reads fail from here on. The thread ends once the last holder of the descriptor lets go. */
  fun close() {
    reader.close()
    try {
      descriptor.close()
    } catch (_: IOException) {
    }
  }

  private inner class Callback : ProxyFileDescriptorCallback() {
    override fun onGetSize(): Long = reader.size

    override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
      if (!VaultSession.isOpen) throw ErrnoException("onRead", OsConstants.EIO)
      try {
        return reader.read(offset, data, 0, minOf(size, data.size))
      } catch (_: IOException) {
        throw ErrnoException("onRead", OsConstants.EIO)
      }
    }

    override fun onRelease() {
      reader.close()
      thread.quitSafely()
    }
  }
}
