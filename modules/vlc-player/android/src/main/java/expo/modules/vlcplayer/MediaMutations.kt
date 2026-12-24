package expo.modules.vlcplayer

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Permanent delete and rename of MediaStore media (Android 11+). Both go through the system consent dialogs
 * (createDeleteRequest / createWriteRequest) when the app does not own the file. State is kept to the current
 * job only: if the process dies mid-request, JS re-checks the files with checkMediaExists.
 */
object MediaMutations {
  const val DELETE_REQUEST_CODE = 7314
  const val RENAME_REQUEST_CODE = 7315
  const val MAX_URIS = 1000

  private const val DELETE_CHUNK = 300
  private const val QUERY_CHUNK = 500
  private const val MAX_NAME_BYTES = 255
  private val URI_PATTERN = Regex("^content://media/external[^/]*/(video|audio|images)/media/(\\d+)$")
  private const val FORBIDDEN_NAME_CHARS = "/\\:*?\"<>|"

  private val VIDEO_MIME = mapOf(
    "mp4" to "video/mp4",
    "mkv" to "video/x-matroska",
    "avi" to "video/x-msvideo",
    "mov" to "video/quicktime",
    "webm" to "video/webm",
    "3gp" to "video/3gpp",
    "m4v" to "video/x-m4v",
    "ts" to "video/mp2t",
    "flv" to "video/x-flv",
    "wmv" to "video/x-ms-wmv",
    "mpg" to "video/mpeg",
    "mpeg" to "video/mpeg"
  )

  private val AUDIO_MIME = mapOf(
    "mp3" to "audio/mpeg",
    "m4a" to "audio/mp4",
    "aac" to "audio/aac",
    "flac" to "audio/flac",
    "wav" to "audio/x-wav",
    "ogg" to "audio/ogg",
    "opus" to "audio/ogg",
    "wma" to "audio/x-ms-wma",
    "amr" to "audio/amr",
    "mid" to "audio/midi"
  )

  /** Only one delete or rename runs at a time: the consent dialog result carries no identity of its own. */
  val busy = AtomicBoolean(false)

  class MediaException(val code: String, message: String, cause: Throwable? = null) : Exception(message, cause)

  class ParsedUri(val uri: String, val id: Long)

  /** Receives the result of a consent dialog started through a [Launcher]. Called on a worker thread. */
  interface Job {
    fun onResult(resultCode: Int)
  }

  /** Starts a consent dialog for [job]; throws a [MediaException] when no activity can show it. */
  fun interface Launcher {
    fun launch(sender: IntentSender, requestCode: Int, job: Job)
  }

  fun capabilities(): Map<String, Any> {
    val supported = Build.VERSION.SDK_INT >= 30
    return mapOf(
      "apiLevel" to Build.VERSION.SDK_INT,
      "canDeleteMediaStore" to supported,
      "canRenameMediaStore" to supported
    )
  }

  fun requireSupported() {
    if (Build.VERSION.SDK_INT < 30) throw MediaException("ERR_UNSUPPORTED", "This needs Android 11 or newer")
  }

  private fun collection(kind: String): Uri =
    if (kind == "audio") MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    else if (kind == "images") MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

  private fun requireKind(kind: String) {
    // "images" can only be deleted: the vault removes photos it has copied.
    if (kind != "video" && kind != "audio" && kind != "images") throw MediaException("ERR_INVALID_URI", "Unknown media kind")
  }

  fun parseUri(uri: String, kind: String): ParsedUri {
    requireKind(kind)
    val match = URI_PATTERN.matchEntire(uri) ?: throw MediaException("ERR_INVALID_URI", "Not a MediaStore $kind uri")
    if (match.groupValues[1] != kind) throw MediaException("ERR_INVALID_URI", "Not a MediaStore $kind uri")
    val id = match.groupValues[2].toLongOrNull() ?: throw MediaException("ERR_INVALID_URI", "Not a MediaStore $kind uri")
    return ParsedUri(uri, id)
  }

  fun parseUris(uris: List<String>, kind: String): List<ParsedUri> {
    requireKind(kind)
    if (uris.size > MAX_URIS) throw MediaException("ERR_TOO_MANY", "At most $MAX_URIS files at a time")
    val seen = HashSet<Long>()
    return uris.map { parseUri(it, kind) }.filter { seen.add(it.id) }
  }

  private fun inClause(ids: Collection<Long>) = "${MediaStore.MediaColumns._ID} IN (${ids.joinToString(",")})"

  /** Ids from [ids] that MediaStore still lists. */
  private fun presentIds(context: Context, kind: String, ids: Collection<Long>): Set<Long> {
    val found = HashSet<Long>()
    for (chunk in ids.chunked(QUERY_CHUNK)) {
      context.contentResolver.query(collection(kind), arrayOf(MediaStore.MediaColumns._ID), inClause(chunk), null, null)
        ?.use { cursor -> while (cursor.moveToNext()) found.add(cursor.getLong(0)) }
    }
    return found
  }

  /** Subset of [uris] still present. Uris that are not MediaStore ones are returned as present: they are never judged here. */
  fun existing(context: Context, uris: List<String>): List<String> {
    val parsed = HashMap<String, MutableList<Pair<String, Long>>>()
    val keep = HashSet<String>()
    for (uri in uris) {
      val match = URI_PATTERN.matchEntire(uri)
      val id = match?.groupValues?.get(2)?.toLongOrNull()
      if (match == null || id == null) keep.add(uri) else parsed.getOrPut(match.groupValues[1]) { mutableListOf() }.add(uri to id)
    }
    for ((kind, entries) in parsed) {
      val present = presentIds(context, kind, entries.map { it.second })
      entries.filter { it.second in present }.forEach { keep.add(it.first) }
    }
    return uris.filter { it in keep }
  }

  fun validateName(base: String, extension: String, kind: String): String {
    requireKind(kind)
    if (kind == "images") throw MediaException("ERR_UNSUPPORTED", "Photos cannot be renamed here")
    val name = base.trim()
    if (name.isEmpty()) throw MediaException("ERR_NAME_INVALID", "The name is empty")
    if (name == "." || name == "..") throw MediaException("ERR_NAME_INVALID", "That name is not allowed")
    if (name.startsWith(".")) throw MediaException("ERR_NAME_INVALID", "The name cannot start with a dot")
    if (name.endsWith(".") || name.endsWith(" ")) throw MediaException("ERR_NAME_INVALID", "The name cannot end with a dot or space")
    if (name.any { it in FORBIDDEN_NAME_CHARS || it.isISOControl() }) {
      throw MediaException("ERR_NAME_INVALID", "The name has characters that are not allowed")
    }
    val ext = extension.trim().lowercase(Locale.ROOT)
    if (mimeFor(ext, kind) == null) throw MediaException("ERR_EXT_NOT_ALLOWED", "That extension is not allowed for this file type")
    val fileName = "$name.$ext"
    if (fileName.toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) throw MediaException("ERR_NAME_INVALID", "The name is too long")
    return fileName
  }

  private fun mimeFor(extension: String, kind: String): String? =
    if (kind == "audio") AUDIO_MIME[extension] else VIDEO_MIME[extension]

  private fun mimeForFile(fileName: String, kind: String): String =
    requireNotNull(mimeFor(fileName.substringAfterLast('.').lowercase(Locale.ROOT), kind))

  /** Permanent delete in chunks; see the contract in VlcPlayerModule. */
  @RequiresApi(30)
  class DeleteJob(
    private val context: Context,
    private val kind: String,
    items: List<ParsedUri>,
    private val launcher: Launcher,
    private val onDone: (Map<String, Any?>) -> Unit,
    private val onFail: (MediaException) -> Unit
  ) : Job {
    private val chunks = items.chunked(DELETE_CHUNK)
    private var index = 0
    private var current: List<ParsedUri> = emptyList()
    private val deleted = ArrayList<String>()
    private val failed = ArrayList<Map<String, String>>()

    fun run() {
      try {
        advance()
      } catch (e: MediaException) {
        fail(e)
      } catch (e: Throwable) {
        fail(MediaException("ERR_DELETE", e.message ?: "Could not delete", e))
      }
    }

    override fun onResult(resultCode: Int) {
      try {
        if (resultCode != android.app.Activity.RESULT_OK) {
          record(current, markFailed = false)
          finish(cancelled = true)
          return
        }
        record(current, markFailed = true)
        index++
        advance()
      } catch (e: Throwable) {
        fail(MediaException("ERR_DELETE", e.message ?: "Could not delete", e))
      }
    }

    private fun advance() {
      while (index < chunks.size) {
        val chunk = chunks[index]
        current = chunk
        try {
          context.contentResolver.delete(collection(kind), inClause(chunk.map { it.id }), null)
        } catch (_: SecurityException) {
          // Not owned by this app: falls through to the consent dialog below.
        }
        val remaining = presentIds(context, kind, chunk.map { it.id })
        if (remaining.isEmpty()) {
          record(chunk, markFailed = true)
          index++
          continue
        }
        val sender = MediaStore.createDeleteRequest(
          context.contentResolver,
          chunk.filter { it.id in remaining }.map { Uri.parse(it.uri) }
        ).intentSender
        launcher.launch(sender, DELETE_REQUEST_CODE, this)
        return
      }
      finish(cancelled = false)
    }

    private fun record(chunk: List<ParsedUri>, markFailed: Boolean) {
      val remaining = presentIds(context, kind, chunk.map { it.id })
      val gone = chunk.filter { it.id !in remaining }
      ThumbnailCache.evict(context, gone.map { it.id })
      gone.forEach { deleted.add(it.uri) }
      if (markFailed) chunk.filter { it.id in remaining }.forEach { failed.add(mapOf("uri" to it.uri, "code" to "ERR_NOT_DELETED")) }
    }

    private fun finish(cancelled: Boolean) {
      busy.set(false)
      onDone(mapOf("deleted" to deleted, "failed" to failed, "cancelled" to cancelled))
    }

    private fun fail(error: MediaException) {
      busy.set(false)
      onFail(error)
    }
  }

  /** Renames one file through MediaStore, asking for write access once when the app does not own it. */
  @RequiresApi(30)
  class RenameJob(
    private val context: Context,
    private val kind: String,
    private val target: ParsedUri,
    private val fileName: String,
    private val launcher: Launcher,
    private val onDone: (Map<String, Any?>) -> Unit,
    private val onFail: (MediaException) -> Unit
  ) : Job {
    private val resolver = context.contentResolver
    private val uri: Uri = Uri.parse(target.uri)
    private var askedForWrite = false

    fun run() {
      try {
        checkCollision()
        update()
      } catch (e: MediaException) {
        fail(e)
      } catch (e: Throwable) {
        fail(MediaException("ERR_RENAME", e.message ?: "Could not rename", e))
      }
    }

    override fun onResult(resultCode: Int) {
      try {
        if (resultCode != android.app.Activity.RESULT_OK) throw MediaException("ERR_PERMISSION_DENIED", "Permission to rename was not granted")
        update()
      } catch (e: MediaException) {
        fail(e)
      } catch (e: Throwable) {
        fail(MediaException("ERR_RENAME", e.message ?: "Could not rename", e))
      }
    }

    private fun checkCollision() {
      var relativePath: String? = null
      var volume: String? = null
      var found = false
      resolver.query(
        uri,
        arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.VOLUME_NAME),
        null,
        null,
        null
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          found = true
          relativePath = cursor.getString(0)
          volume = cursor.getString(1)
        }
      }
      if (!found) throw MediaException("ERR_NOT_FOUND", "The file no longer exists")
      val path = relativePath ?: return
      val volumeName = volume ?: return
      resolver.query(
        MediaStore.Files.getContentUri(volumeName),
        arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
        "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.VOLUME_NAME} = ?",
        arrayOf(path, volumeName),
        null
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          if (cursor.getLong(0) != target.id && fileName.equals(cursor.getString(1), ignoreCase = true)) {
            throw MediaException("ERR_NAME_EXISTS", "A file with that name already exists")
          }
        }
      }
    }

    private fun update() {
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeForFile(fileName, kind))
      }
      val rows = try {
        resolver.update(uri, values, null, null)
      } catch (_: SecurityException) {
        if (askedForWrite) throw MediaException("ERR_PERMISSION_DENIED", "Permission to rename was not granted")
        askedForWrite = true
        launcher.launch(MediaStore.createWriteRequest(resolver, listOf(uri)).intentSender, RENAME_REQUEST_CODE, this)
        return
      } catch (e: UnsupportedOperationException) {
        throw MediaException("ERR_READ_ONLY", "This storage is read-only", e)
      } catch (e: IllegalStateException) {
        throw MediaException("ERR_READ_ONLY", "This storage is read-only", e)
      }
      if (rows <= 0) throw MediaException("ERR_NOT_FOUND", "The file no longer exists")
      readBack()
    }

    private fun readBack() {
      var result: Map<String, Any?>? = null
      resolver.query(
        uri,
        arrayOf(
          MediaStore.MediaColumns.DISPLAY_NAME,
          MediaStore.MediaColumns.MIME_TYPE,
          MediaStore.MediaColumns.DATE_MODIFIED,
          MediaStore.MediaColumns.SIZE
        ),
        null,
        null,
        null
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          val name = cursor.getString(0) ?: fileName
          result = mapOf(
            "uri" to target.uri,
            "name" to name,
            "mimeType" to (cursor.getString(1) ?: mimeForFile(fileName, kind)),
            "modifiedAt" to cursor.getLong(2) * 1000,
            "size" to cursor.getLong(3),
            "renamedTo" to if (name == fileName) null else name
          )
        }
      }
      val done = result ?: throw MediaException("ERR_NOT_FOUND", "The file no longer exists")
      busy.set(false)
      onDone(done)
    }

    private fun fail(error: MediaException) {
      busy.set(false)
      onFail(error)
    }
  }
}
