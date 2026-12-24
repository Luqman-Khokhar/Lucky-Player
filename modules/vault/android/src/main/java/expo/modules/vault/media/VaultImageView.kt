package expo.modules.vault.media

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.os.Build
import androidx.annotation.RequiresApi
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.viewevent.EventDispatcher
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * Decodes a vault picture from memory. React Native's Image is not used on purpose: it keeps a disk cache.
 */
class VaultImageView(context: Context, appContext: AppContext) : VaultContentView(context, appContext) {
  private val onState by EventDispatcher<Map<String, Any>>()
  private val image = ZoomImageView(context)
  private val worker = Executors.newSingleThreadExecutor()

  /** An animation decodes its frames as it goes, so it needs the plaintext until the view is gone. */
  private var held: ByteArray? = null

  init {
    addView(image)
  }

  override fun open(activity: Activity, id: String) {
    onState(mapOf("state" to "loading"))
    worker.execute {
      var bytes: ByteArray? = null
      var drawable: Drawable? = null
      try {
        bytes = readAll(id)
        drawable = decode(bytes)
      } catch (_: Exception) {
        // Nothing is logged: errors here can carry details of the file.
      } catch (_: OutOfMemoryError) {
      }
      val plain = bytes
      val result = drawable
      if (result !is Animatable) plain?.fill(0)
      mainHandler.post {
        if (disposed) {
          plain?.fill(0)
          return@post
        }
        if (result == null) {
          onState(mapOf("state" to "error"))
          return@post
        }
        if (result is Animatable) held = plain
        image.show(result)
        (result as? Animatable)?.start()
        requestLayout()
        onState(mapOf("state" to "ready"))
      }
    }
  }

  override fun close() {
    (image.drawable as? Animatable)?.stop()
    image.show(null)
    worker.shutdown()
    held?.fill(0)
    held = null
  }

  private fun readAll(id: String): ByteArray = openReader(id).use { reader ->
    if (reader.size > MAX_BYTES) throw IOException("too large")
    val bytes = ByteArray(reader.size.toInt())
    var done = 0
    while (done < bytes.size) {
      val n = reader.read(done.toLong(), bytes, done, bytes.size - done)
      if (n <= 0) throw IOException("short read")
      done += n
    }
    bytes
  }

  private fun decode(bytes: ByteArray): Drawable? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) decodeModern(bytes) else decodeLegacy(bytes)

  /** Applies the EXIF rotation itself and keeps GIF and WebP animations. */
  @RequiresApi(Build.VERSION_CODES.P)
  private fun decodeModern(bytes: ByteArray): Drawable =
    ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
      decoder.setTargetSampleSize(sampleSize(info.size.width, info.size.height))
    }

  private fun decodeLegacy(bytes: ByteArray): Drawable? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    options.inSampleSize = sampleSize(options.outWidth, options.outHeight)
    options.inJustDecodeBounds = false
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    val degrees = when (
      ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    ) {
      ExifInterface.ORIENTATION_ROTATE_90 -> 90f
      ExifInterface.ORIENTATION_ROTATE_180 -> 180f
      ExifInterface.ORIENTATION_ROTATE_270 -> 270f
      else -> 0f
    }
    val upright = if (degrees == 0f) bitmap else {
      Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
    }
    return BitmapDrawable(resources, upright)
  }

  /** Keeps the longer side within what every GPU can draw. */
  private fun sampleSize(width: Int, height: Int): Int {
    var sample = 1
    while (maxOf(width, height) / sample > MAX_SIDE) sample *= 2
    return sample
  }

  private companion object {
    const val MAX_SIDE = 4096
    const val MAX_BYTES = 96L * 1024 * 1024
  }
}
