package expo.modules.vault.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.system.Os
import java.io.File
import java.io.IOException

/**
 * Process settings held while libVLC plays vault content.
 *
 * libVLC writes the cover art embedded in a file it plays to $HOME/.cache/art, which would put plaintext on disk and
 * has no option to turn it off. HOME is pointed at a folder whose ".cache" is a plain file, so those writes fail.
 * Sound capture by other apps and by screen casting is refused as well.
 */
internal object PlaybackShield {
  private var holders = 0
  private var previousHome: String? = null
  private var previousCapturePolicy = AudioAttributes.ALLOW_CAPTURE_BY_ALL

  @Synchronized
  fun acquire(context: Context) {
    if (holders == 0) {
      val sink = File(context.noBackupFilesDir, "vlc-sink")
      val blocker = File(sink, ".cache")
      if (blocker.isDirectory) blocker.deleteRecursively()
      sink.mkdirs()
      blocker.createNewFile()
      if (!blocker.isFile) throw IOException("could not block the art cache")
      previousHome = Os.getenv("HOME")
      Os.setenv("HOME", sink.absolutePath, true)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val audio = context.getSystemService(AudioManager::class.java)
        previousCapturePolicy = audio.allowedCapturePolicy
        audio.allowedCapturePolicy = AudioAttributes.ALLOW_CAPTURE_BY_NONE
      }
    }
    holders++
  }

  /** Only after the player is stopped and released. */
  @Synchronized
  fun release(context: Context) {
    if (holders == 0 || --holders > 0) return
    val home = previousHome
    if (home == null) Os.unsetenv("HOME") else Os.setenv("HOME", home, true)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      context.getSystemService(AudioManager::class.java).allowedCapturePolicy = previousCapturePolicy
    }
  }
}
