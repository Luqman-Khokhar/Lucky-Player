package expo.modules.vault

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import expo.modules.vault.storage.Destination
import expo.modules.vault.storage.Destinations
import expo.modules.vault.storage.FileNames
import expo.modules.vault.storage.NewFile
import expo.modules.vault.storage.OutsideStorage
import expo.modules.vault.storage.Place
import expo.modules.vault.storage.TransferCancelled
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Shared storage as this app is allowed to see it: media it has permission for and files it made itself. MediaStore
 * from Android 10, plain files before. Nothing here logs: names and paths are private.
 */
class PhoneStorage(private val context: Context) : OutsideStorage {
  private val resolver = context.contentResolver

  @Suppress("DEPRECATION")
  private val root: File = Environment.getExternalStorageDirectory()

  override fun findIdentical(size: Long, destination: Destination, name: String, matches: (InputStream) -> Boolean): String? {
    findIndexed(size, matches)?.let { return it }
    // The media index can miss a file that is in the folder, so the names the copy could take are checked too.
    val folder = File(root, destination.folder)
    for (number in 0 until MAX_NUMBER) {
      val file = File(folder, FileNames.numbered(name, number))
      if (!file.exists()) {
        if (number == 0) continue else break
      }
      if (file.isFile && file.length() == size && same({ file.inputStream() }, matches)) return file.absolutePath
    }
    return null
  }

  @Suppress("DEPRECATION")
  private fun findIndexed(size: Long, matches: (InputStream) -> Boolean): String? {
    val files = MediaStore.Files.getContentUri("external")
    val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA)
    resolver.query(files, columns, "${MediaStore.MediaColumns.SIZE}=?", arrayOf(size.toString()), null)?.use { cursor ->
      while (cursor.moveToNext()) {
        val path = cursor.getString(1) ?: continue
        val uri = ContentUris.withAppendedId(files, cursor.getLong(0))
        if (same({ resolver.openInputStream(uri) }, matches)) return path
      }
    }
    return null
  }

  /** A file that cannot be opened cannot be called the same. */
  private fun same(open: () -> InputStream?, matches: (InputStream) -> Boolean): Boolean =
    try {
      open()?.use(matches) ?: false
    } catch (e: TransferCancelled) {
      throw e
    } catch (_: Exception) {
      false
    }

  override fun create(destination: Destination, name: String, mimeType: String, size: Long, avoid: Set<String>): NewFile {
    if (size + SPARE_BYTES > root.usableSpace) throw VaultException("ERR_SPACE", "Not enough free space")
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return PlainFile(destination, name, avoid)
    return try {
      IndexedFile(destination, name, mimeType, avoid)
    } catch (e: IllegalArgumentException) {
      // This Android version does not take that folder.
      IndexedFile(Destinations.fallback(mimeType), name, mimeType, avoid)
    }
  }

  private fun freeName(folder: String, name: String, avoid: Set<String>, taken: (String) -> Boolean): String {
    for (number in 0 until MAX_NUMBER) {
      val candidate = FileNames.numbered(name, number)
      if (candidate !in avoid && !File(root, folder + candidate).exists() && !taken(candidate)) return candidate
    }
    throw IOException("could not find a free name")
  }

  @RequiresApi(Build.VERSION_CODES.Q)
  private inner class IndexedFile(destination: Destination, wanted: String, mimeType: String, avoid: Set<String>) : NewFile {
    private val folder = destination.folder
    override val name = freeName(folder, wanted, avoid) { isListed(folder, it) }
    private val uri: Uri

    init {
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, typeFor(destination.place, name, mimeType))
        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
      }
      uri = resolver.insert(collection(destination.place), values)
        ?: throw VaultException("ERR_WRITE", "Could not create the file")
    }

    override fun write(block: (OutputStream) -> Unit) {
      val descriptor = resolver.openFileDescriptor(uri, "w") ?: throw VaultException("ERR_WRITE", "Could not write the file")
      ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use {
        block(it)
        it.fd.sync()
      }
    }

    override fun read(): InputStream = resolver.openInputStream(uri) ?: throw IOException("could not read the copy back")

    @Suppress("DEPRECATION")
    override fun publish(acceptRenamed: Boolean): String? {
      val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
      if (resolver.update(uri, values, null, null) != 1) throw IOException("could not keep the copy")
      val columns = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATA)
      resolver.query(uri, columns, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          val actual = cursor.getString(0) ?: name
          if (!acceptRenamed && FileNames.isRenumbered(name, actual)) {
            discard()
            return null
          }
          return cursor.getString(1) ?: File(root, folder + actual).absolutePath
        }
      }
      throw IOException("could not find the copy")
    }

    override fun discard() {
      resolver.delete(uri, null, null)
    }
  }

  @RequiresApi(Build.VERSION_CODES.Q)
  private fun isListed(folder: String, name: String): Boolean =
    resolver.query(
      MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
      arrayOf(MediaStore.MediaColumns._ID),
      "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
      arrayOf(folder, name),
      null
    )?.use { it.count > 0 } ?: false

  @RequiresApi(Build.VERSION_CODES.Q)
  private fun collection(place: Place): Uri {
    val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
    return when (place) {
      Place.VIDEO -> MediaStore.Video.Media.getContentUri(volume)
      Place.IMAGES -> MediaStore.Images.Media.getContentUri(volume)
      Place.AUDIO -> MediaStore.Audio.Media.getContentUri(volume)
      Place.DOWNLOADS -> MediaStore.Downloads.getContentUri(volume)
      Place.DOCUMENTS -> MediaStore.Files.getContentUri(volume)
    }
  }

  /** A type that does not match the extension makes MediaStore add a second one. */
  private fun typeFor(place: Place, name: String, mimeType: String): String {
    val byName = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
    if (place == Place.DOWNLOADS || place == Place.DOCUMENTS) return byName ?: "application/octet-stream"
    return if (byName != null && byName.substringBefore('/') == mimeType.substringBefore('/')) byName else mimeType
  }

  /** Android 8 and 9: a hidden file in the folder, renamed once it has been checked. */
  private inner class PlainFile(destination: Destination, private val wanted: String, private val avoid: Set<String>) : NewFile {
    private val folder = destination.folder
    private val directory = File(root, folder)
    private val temporary = File(directory, ".restore-${UUID.randomUUID()}.part")
    override var name = wanted
      private set

    init {
      if (context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
        throw VaultException("ERR_PERMISSION", "Allow storage access to remove files from the vault")
      }
      if (!directory.isDirectory && !directory.mkdirs()) throw VaultException("ERR_WRITE", "Could not create the folder")
    }

    override fun write(block: (OutputStream) -> Unit) {
      FileOutputStream(temporary).use {
        block(it)
        it.fd.sync()
      }
    }

    override fun read(): InputStream = temporary.inputStream()

    override fun publish(acceptRenamed: Boolean): String {
      name = freeName(folder, wanted, avoid) { false }
      val target = File(directory, name)
      if (!temporary.renameTo(target)) throw IOException("could not keep the copy")
      MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
      return target.absolutePath
    }

    override fun discard() {
      temporary.delete()
    }
  }

  private companion object {
    const val MAX_NUMBER = 1000
    const val SPARE_BYTES = 50L * 1024 * 1024
  }
}
