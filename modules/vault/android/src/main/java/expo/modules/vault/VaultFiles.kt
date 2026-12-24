package expo.modules.vault

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import expo.modules.vault.storage.TransferCancelled
import expo.modules.vault.storage.VaultEntry
import expo.modules.vault.storage.VaultRepository
import expo.modules.vault.storage.MoveResult
import expo.modules.vault.storage.moveOut

/** Moves files between shared storage and the vault. Nothing here logs: names and paths are private. */
class VaultFiles(
  private val context: Context,
  private val store: VaultStore,
  private val onProgress: (Map<String, Any>) -> Unit
) {
  @Volatile var cancelRequested = false

  private val resolver: ContentResolver get() = context.contentResolver
  private var reportedAt = 0L

  private fun <T> withRepository(block: (VaultRepository) -> T): T {
    val key = VaultSession.copyKey()
    try {
      return block(VaultRepository(store.dir, key))
    } finally {
      key.fill(0)
    }
  }

  /** Leaving the app locks the vault, and that stops a transfer too. */
  private val stopped: () -> Boolean = { cancelRequested || !VaultSession.isOpen }

  fun list(): List<Map<String, Any>> = withRepository { repository ->
    repository.recover()
    repository.list().map { it.toMap() }
  }

  fun delete(ids: List<String>) = withRepository { it.delete(ids.toSet()) }

  fun describe(uri: Uri): Map<String, Any> {
    var name = "File"
    var size = -1L
    try {
      resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          if (!cursor.isNull(0)) name = cursor.getString(0)
          if (!cursor.isNull(1)) size = cursor.getLong(1)
        }
      }
    } catch (_: Exception) {
    }
    return mapOf("uri" to uri.toString(), "name" to name, "size" to size, "mimeType" to (resolver.getType(uri) ?: ""))
  }

  fun import(uris: List<String>): Map<String, Any> = withRepository { repository ->
    cancelRequested = false
    val imported = ArrayList<String>()
    val failed = ArrayList<Map<String, String>>()
    for ((index, text) in uris.withIndex()) {
      if (stopped()) break
      val uri = Uri.parse(text)
      val info = describe(uri)
      val name = info["name"] as String
      val size = info["size"] as Long
      try {
        if (size > 0 && size + SPARE_BYTES > store.dir.usableSpace) {
          throw VaultException("ERR_SPACE", "Not enough free space")
        }
        report("import", index, uris.size, 0, size, force = true)
        val input = resolver.openInputStream(uri) ?: throw VaultException("ERR_READ", "Could not read the file")
        input.use { stream ->
          val mimeType = (info["mimeType"] as String).ifEmpty { "application/octet-stream" }
          val folder = originalFolder(uri, mimeType)
          repository.add(name, mimeType, size, stream, { report("import", index, uris.size, it, size) }, stopped, folder)
        }
        imported.add(text)
      } catch (_: TransferCancelled) {
        break
      } catch (e: Exception) {
        val message = if (e is VaultException) e.message!! else "Could not copy this file safely"
        failed.add(mapOf("name" to name, "message" to message))
      }
    }
    mapOf("imported" to imported, "failed" to failed, "cancelled" to (imported.size + failed.size < uris.size))
  }

  /** Writes files back to shared storage and drops each from the vault once its copy is verified. */
  fun remove(ids: List<String>): Map<String, Any> = withRepository { repository ->
    cancelRequested = false
    val wanted = ids.toSet()
    val entries = repository.list().filter { it.id in wanted }
    val phone = PhoneStorage(context)
    val removed = ArrayList<Map<String, String>>()
    val existing = ArrayList<Map<String, String>>()
    val failed = ArrayList<Map<String, String>>()
    var cancelled = false
    for ((index, entry) in entries.withIndex()) {
      if (stopped()) {
        cancelled = true
        break
      }
      try {
        report("remove", index, entries.size, 0, entry.size, force = true)
        val result = repository.moveOut(entry, phone, { report("remove", index, entries.size, it, entry.size) }, stopped)
        val item = mapOf("name" to entry.name, "path" to result.path)
        when (result) {
          is MoveResult.Removed -> removed.add(item)
          is MoveResult.Existing -> existing.add(item)
          is MoveResult.CopiedNotRemoved ->
            failed.add(mapOf("name" to entry.name, "message" to "Saved to ${result.path}, but it is still in the vault too"))
        }
      } catch (_: TransferCancelled) {
        cancelled = true
        break
      } catch (e: Exception) {
        val message = if (e is VaultException) e.message!! else "Could not save a verified copy"
        failed.add(mapOf("name" to entry.name, "message" to message))
      }
    }
    mapOf("removed" to removed, "existing" to existing, "failed" to failed, "cancelled" to cancelled)
  }

  /** The folder of a picked file relative to the phone's storage, or empty. SD cards are not recorded. */
  private fun originalFolder(uri: Uri, mimeType: String): String = runCatching {
    val document = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
    when (uri.authority) {
      STORAGE_DOCUMENTS ->
        document?.takeIf { it.startsWith("primary:") }?.removePrefix("primary:")?.substringBeforeLast('/', "")
      DOWNLOAD_DOCUMENTS -> when {
        document == null -> null
        document.startsWith("raw:") -> folderOf(document.removePrefix("raw:"))
        document.startsWith("msf:") -> document.removePrefix("msf:").toLongOrNull()?.let { indexedFolder(it) }
        else -> "Download"
      }
      MEDIA_DOCUMENTS -> document?.substringAfter(':')?.toLongOrNull()?.let { indexedFolder(it) }
      else -> mediaUri(uri, mimeType)?.second?.let { Uri.parse(it).lastPathSegment?.toLongOrNull() }?.let { indexedFolder(it) }
    }
  }.getOrNull() ?: ""

  @Suppress("DEPRECATION")
  private fun folderOf(path: String): String? {
    val root = Environment.getExternalStorageDirectory().absolutePath + "/"
    return if (path.startsWith(root)) path.removePrefix(root).substringBeforeLast('/', "") else null
  }

  @Suppress("DEPRECATION")
  private fun indexedFolder(id: Long): String? {
    val scoped = Build.VERSION.SDK_INT >= 29
    val columns =
      if (scoped) arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.VOLUME_NAME)
      else arrayOf(MediaStore.MediaColumns.DATA)
    val uri = MediaStore.Files.getContentUri("external", id)
    return resolver.query(uri, columns, null, null, null)?.use { cursor ->
      when {
        !cursor.moveToFirst() || cursor.isNull(0) -> null
        !scoped -> folderOf(cursor.getString(0))
        cursor.getString(1) == MediaStore.VOLUME_EXTERNAL_PRIMARY -> cursor.getString(0)
        else -> null
      }
    }
  }

  /** Copies into [tree]. A new document is always created, so nothing that is there gets overwritten. */
  fun export(ids: List<String>, tree: Uri): Map<String, Any> = withRepository { repository ->
    cancelRequested = false
    val wanted = ids.toSet()
    val entries = repository.list().filter { it.id in wanted }
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    var exported = 0
    val failed = ArrayList<String>()
    var cancelled = false
    for ((index, entry) in entries.withIndex()) {
      if (stopped()) {
        cancelled = true
        break
      }
      var target: Uri? = null
      try {
        report("export", index, entries.size, 0, entry.size, force = true)
        val created = DocumentsContract.createDocument(resolver, parent, exportType(entry), entry.name)
          ?: throw VaultException("ERR_WRITE", "Could not create the file")
        target = created
        val output = resolver.openOutputStream(created, "w") ?: throw VaultException("ERR_WRITE", "Could not write the file")
        output.use { out ->
          repository.export(entry.id, out, { report("export", index, entries.size, it, entry.size) }, stopped)
        }
        exported++
      } catch (e: Exception) {
        // Half a file is worse than none.
        target?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
        if (e is TransferCancelled) {
          cancelled = true
          break
        }
        failed.add(entry.name)
      }
    }
    mapOf("exported" to exported, "failed" to failed, "cancelled" to cancelled)
  }

  /** A type that does not match the extension makes the file provider add a second one. */
  private fun exportType(entry: VaultEntry): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(entry.name.substringAfterLast('.', "").lowercase())
      ?: "application/octet-stream"

  /** The MediaStore entry behind each picked document. "kind" is null when the app has no way to remove it. */
  fun originals(uris: List<String>): List<Map<String, Any?>> = uris.map { text ->
    val uri = Uri.parse(text)
    val info = describe(uri)
    val media = runCatching { mediaUri(uri, info["mimeType"] as String) }.getOrNull()
    mapOf("uri" to text, "name" to info["name"], "size" to info["size"], "kind" to media?.first, "mediaUri" to media?.second)
  }

  private fun mediaUri(uri: Uri, mimeType: String): Pair<String, String>? {
    var volume = "external"
    var kind: String? = null
    var id: Long? = null
    if (uri.authority == MEDIA_DOCUMENTS) {
      val parts = DocumentsContract.getDocumentId(uri).split(':')
      kind = COLLECTIONS[parts.first()]
      id = parts.getOrNull(1)?.toLongOrNull()
    }
    if (id == null && Build.VERSION.SDK_INT >= 29) {
      val media = MediaStore.getMediaUri(context, uri) ?: return null
      volume = media.pathSegments.firstOrNull() ?: return null
      id = media.lastPathSegment?.toLongOrNull()
    }
    kind = kind ?: COLLECTIONS[mimeType.substringBefore('/')]
    return if (kind == null || id == null) null else kind to "content://media/$volume/$kind/media/$id"
  }

  /** Those of [uris] that can still be opened, so were not removed. */
  fun stillPresent(uris: List<String>): List<String> = uris.filter { text ->
    runCatching { resolver.openFileDescriptor(Uri.parse(text), "r")?.use { true } ?: false }.getOrDefault(false)
  }

  private fun report(kind: String, index: Int, count: Int, bytes: Long, total: Long, force: Boolean = false) {
    val now = SystemClock.elapsedRealtime()
    if (!force && now - reportedAt < PROGRESS_MS) return
    reportedAt = now
    onProgress(mapOf("kind" to kind, "index" to index, "count" to count, "bytes" to bytes, "total" to total))
  }

  private fun VaultEntry.toMap(): Map<String, Any> =
    mapOf("id" to id, "name" to name, "mimeType" to mimeType, "size" to size, "addedAt" to addedAt)

  companion object {
    private const val MEDIA_DOCUMENTS = "com.android.providers.media.documents"
    private const val STORAGE_DOCUMENTS = "com.android.externalstorage.documents"
    private const val DOWNLOAD_DOCUMENTS = "com.android.providers.downloads.documents"
    private const val SPARE_BYTES = 50L * 1024 * 1024
    private const val PROGRESS_MS = 200L

    /** Keys are both the media provider's document types and the first half of a MIME type. */
    private val COLLECTIONS = mapOf("image" to "images", "video" to "video", "audio" to "audio")

    private val DOCUMENTS_UI = listOf("com.google.android.documentsui", "com.android.documentsui")

    /** DocumentsUI first: some vendors route these to a cloud app that gives no read access to local files. */
    private fun preferDocumentsUi(intent: Intent) = DOCUMENTS_UI.map { Intent(intent).setPackage(it) } + intent

    fun pickFilesIntents() = preferDocumentsUi(
      Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("*/*")
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    )

    fun pickFolderIntents() = preferDocumentsUi(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE))
  }
}
