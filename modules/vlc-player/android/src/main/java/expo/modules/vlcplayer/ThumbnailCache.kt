package expo.modules.vlcplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import java.io.File
import java.io.IOException
import kotlin.math.max

/**
 * JPEG thumbnails on disk, keyed by media id + modification time so edited files regenerate.
 * Serves both video frames and, with [artwork], square album art.
 */
object ThumbnailCache {
  private const val MIN_WIDTH = 64
  private const val MAX_WIDTH = 640
  private const val JPEG_QUALITY = 82
  private const val FRAME_TIME_US = 1_000_000L

  fun get(context: Context, uriString: String, key: String, requestedWidth: Int, artwork: Boolean = false): String? {
    val width = requestedWidth.coerceIn(MIN_WIDTH, MAX_WIDTH)
    val dir = File(context.cacheDir, "thumbnails").apply { mkdirs() }
    val file = File(dir, "${key.replace(Regex("[^A-Za-z0-9_-]"), "_")}-$width.jpg")
    if (file.length() > 0) {
      file.setLastModified(System.currentTimeMillis()) // recency for trim()
      return Uri.fromFile(file).toString()
    }

    return try {
      val bitmap = load(context, Uri.parse(uriString), width, artwork) ?: return null
      val temp = File(dir, "${file.name}.tmp")
      temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
      bitmap.recycle()
      if (!temp.renameTo(file)) return null
      Uri.fromFile(file).toString()
    } catch (e: IOException) {
      null
    } catch (e: RuntimeException) {
      null // SecurityException, IllegalArgumentException from unreadable or corrupt files
    } catch (e: OutOfMemoryError) {
      null // A huge embedded picture: skip it rather than crash the app
    }
  }

  /**
   * Deletes least recently used thumbnails when the cache exceeds [maxBytes], down to 80% of it so
   * the next scan does not trim again immediately. Returns the bytes left. Pass 0 to clear everything.
   */
  fun trim(context: Context, maxBytes: Long): Long {
    val files = File(context.cacheDir, "thumbnails").listFiles()?.filter { it.isFile } ?: return 0L
    var total = files.sumOf { it.length() }
    if (total <= maxBytes) return total
    val target = if (maxBytes <= 0L) 0L else maxBytes / 10 * 8
    for (file in files.sortedBy { it.lastModified() }) {
      if (total <= target) break
      val size = file.length()
      if (file.delete()) total -= size
    }
    return total
  }

  /** Removes cached thumbnails and album art of deleted media (files are named m<id>- and art-m<id>-). */
  fun evict(context: Context, mediaIds: Collection<Long>) {
    if (mediaIds.isEmpty()) return
    val files = File(context.cacheDir, "thumbnails").listFiles() ?: return
    val prefixes = mediaIds.flatMap { listOf("m$it-", "art-m$it-") }
    for (file in files) {
      if (prefixes.any { file.name.startsWith(it) }) file.delete()
    }
  }

  /** Decodes embedded art at the smallest power-of-two reduction that still covers [width], so a 4000px cover never loads in full. */
  private fun decodeSampled(bytes: ByteArray, width: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= width) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
  }

  private fun load(context: Context, uri: Uri, width: Int, artwork: Boolean): Bitmap? {
    if (Build.VERSION.SDK_INT >= 29 && uri.authority == "media") {
      try {
        // Reuses MediaStore's cached thumbnail when one exists: far cheaper than decoding a frame.
        val height = if (artwork) width else width * 9 / 16
        return context.contentResolver.loadThumbnail(uri, Size(width, height), null)
      } catch (_: IOException) {
      }
    }
    val retriever = MediaMetadataRetriever()
    return try {
      retriever.setDataSource(context, uri)
      val source = if (artwork) {
        retriever.embeddedPicture?.let { decodeSampled(it, width) }
      } else {
        retriever.getFrameAtTime(FRAME_TIME_US, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
      } ?: return null
      val height = max(1, source.height * width / max(1, source.width))
      val scaled = Bitmap.createScaledBitmap(source, width, height, true)
      if (scaled !== source) source.recycle()
      scaled
    } finally {
      try {
        retriever.release()
      } catch (_: Exception) {
      }
    }
  }
}
