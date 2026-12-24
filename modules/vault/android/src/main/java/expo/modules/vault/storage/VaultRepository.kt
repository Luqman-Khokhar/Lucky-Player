package expo.modules.vault.storage

import expo.modules.vault.crypto.ChunkedReader
import expo.modules.vault.crypto.ChunkedWriter
import expo.modules.vault.crypto.FileSource
import expo.modules.vault.crypto.Hkdf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.security.SecureRandom

/** [relativePath] is the folder the file was added from, empty when that is not known. */
class VaultEntry(
  val id: String,
  val name: String,
  val mimeType: String,
  val size: Long,
  val addedAt: Long,
  val relativePath: String = ""
)

class TransferCancelled : IOException("cancelled")

/** Random-access plaintext of one vault file, held in memory only. Closing wipes it. */
class VaultReader internal constructor(private val handle: RandomAccessFile, private val reader: ChunkedReader) : Closeable {
  private var closed = false
  val size: Long = reader.plaintextSize

  /** Returns the bytes read, 0 at or after the end. Throws once closed, and on any authentication failure. */
  @Synchronized
  fun read(offset: Long, buffer: ByteArray, off: Int, len: Int): Int {
    if (closed) throw IOException("closed")
    return reader.read(offset, buffer, off, len)
  }

  @Synchronized
  override fun close() {
    if (closed) return
    closed = true
    reader.wipe()
    handle.close()
  }
}

/** The copy did not read back as what was written, or the source gave fewer bytes than it announced. */
class VerificationFailed : IOException("verification failed")

/**
 * Encrypted files and their encrypted index. Pure JVM. Not thread-safe: the caller runs one operation at a time.
 *
 * A file is in the vault once the index names it. Every add and delete first writes the file's id to a journal, so
 * after a crash [recover] removes exactly the journaled files the index does not name, and nothing else.
 */
class VaultRepository(dir: File, private val masterKey: ByteArray) {
  private val files = File(dir, "files")
  private val indexFile = File(dir, "index.bin")
  private val journalFile = File(dir, "journal")
  private val indexKey = Hkdf.derive(masterKey, null, "vault/index".toByteArray(), 32)

  init {
    if (!files.isDirectory && !files.mkdirs()) throw IOException("could not create the vault folder")
  }

  fun list(): List<VaultEntry> {
    if (!indexFile.exists()) return emptyList()
    val bytes = RandomAccessFile(indexFile, "r").use { ChunkedReader(indexKey, FileSource(it)).readAll() }
    val input = DataInputStream(ByteArrayInputStream(bytes))
    if (input.readInt() != INDEX_VERSION) throw IOException("unknown index version")
    val entries = List(input.readInt()) {
      VaultEntry(input.readUTF(), input.readUTF(), input.readUTF(), input.readLong(), input.readLong())
    }
    // Folders follow the entries, so an index written without them, or read by an older build, still works.
    if (input.available() == 0) return entries
    val folders = HashMap<String, String>()
    repeat(input.readInt()) { folders[input.readUTF()] = input.readUTF() }
    return entries.map {
      VaultEntry(it.id, it.name, it.mimeType, it.size, it.addedAt, folders[it.id] ?: "")
    }
  }

  private fun save(entries: List<VaultEntry>) {
    val plain = ByteArrayOutputStream()
    DataOutputStream(plain).run {
      writeInt(INDEX_VERSION)
      writeInt(entries.size)
      for (entry in entries) {
        writeUTF(entry.id)
        writeUTF(entry.name)
        writeUTF(entry.mimeType)
        writeLong(entry.size)
        writeLong(entry.addedAt)
      }
      val placed = entries.filter { it.relativePath.isNotEmpty() }
      writeInt(placed.size)
      for (entry in placed) {
        writeUTF(entry.id)
        writeUTF(entry.relativePath)
      }
    }
    replace(indexFile) { out ->
      ChunkedWriter(indexKey, out).run {
        write(plain.toByteArray())
        finish()
      }
    }
  }

  private fun replace(target: File, write: (OutputStream) -> Unit) {
    val temp = File(target.parentFile, "${target.name}.tmp")
    FileOutputStream(temp).use {
      write(it)
      it.fd.sync()
    }
    if (!temp.renameTo(target)) throw IOException("could not replace a vault file")
    syncDirectory(target.parentFile!!)
  }

  /** Makes a rename survive power loss, where the file system allows opening a directory. */
  private fun syncDirectory(dir: File) {
    try {
      FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
    } catch (_: IOException) {
    }
  }

  private fun journal(ids: Collection<String>) {
    if (ids.isEmpty()) journalFile.delete()
    else replace(journalFile) { it.write(ids.joinToString("\n").toByteArray()) }
  }

  private fun journaled(): List<String> =
    if (journalFile.exists()) journalFile.readText().split('\n').filter { ID.matches(it) } else emptyList()

  private fun blob(id: String) = File(files, "$id.lvf")

  private fun partial(id: String) = File(files, "$id.part")

  private fun discard(id: String) {
    blob(id).delete()
    partial(id).delete()
  }

  /** Finishes whatever a crash cut short. Throws, and removes nothing, when the index cannot be read. */
  fun recover() {
    val pending = journaled()
    if (pending.isEmpty()) return
    val known = list().mapTo(HashSet()) { it.id }
    pending.filter { it !in known }.forEach { discard(it) }
    journal(emptyList())
  }

  /**
   * Encrypts [input], reads the whole copy back and compares it with what was read, and only then lists it.
   * [expectedSize] is what the source announced, or negative when it did not say.
   */
  fun add(
    name: String,
    mimeType: String,
    expectedSize: Long,
    input: InputStream,
    onBytes: (Long) -> Unit = {},
    cancelled: () -> Boolean = { false },
    relativePath: String = ""
  ): VaultEntry {
    recover()
    val entries = list()
    val rawId = ByteArray(16).also { SecureRandom().nextBytes(it) }
    val id = rawId.joinToString("") { "%02x".format(it) }
    journal(listOf(id))
    try {
      val digest = MessageDigest.getInstance("SHA-256")
      var total = 0L
      FileOutputStream(partial(id)).use { out ->
        val writer = ChunkedWriter(masterKey, out, fileId = rawId)
        val buffer = ByteArray(BUFFER)
        while (true) {
          if (cancelled()) throw TransferCancelled()
          val n = input.read(buffer)
          if (n < 0) break
          writer.write(buffer, 0, n)
          digest.update(buffer, 0, n)
          total += n
          onBytes(total)
        }
        buffer.fill(0)
        writer.finish()
        out.fd.sync()
      }
      if (expectedSize >= 0 && expectedSize != total) throw VerificationFailed()

      val readBack = MessageDigest.getInstance("SHA-256")
      val length = decrypt(partial(id), rawId, cancelled) { bytes, n -> readBack.update(bytes, 0, n) }
      if (length != total || !MessageDigest.isEqual(digest.digest(), readBack.digest())) throw VerificationFailed()

      if (!partial(id).renameTo(blob(id))) throw IOException("could not keep the copy")
      syncDirectory(files)
      val entry = VaultEntry(id, name.take(MAX_NAME), mimeType.take(MAX_NAME), total, System.currentTimeMillis(), relativePath.take(MAX_NAME))
      save(entries + entry)
      journal(emptyList())
      return entry
    } catch (e: Throwable) {
      // Anything still journaled is settled by the next recover() if this cleanup fails too.
      try {
        recover()
      } catch (_: IOException) {
      }
      throw e
    }
  }

  /** Writes the decrypted file to [out]. A damaged copy throws partway, so the caller drops what was written. */
  fun export(id: String, out: OutputStream, onBytes: (Long) -> Unit = {}, cancelled: () -> Boolean = { false }) {
    require(ID.matches(id)) { "bad id" }
    var total = 0L
    decrypt(blob(id), idBytes(id), cancelled) { bytes, n ->
      out.write(bytes, 0, n)
      total += n
      onBytes(total)
    }
  }

  /** For viewing: nothing is written anywhere. */
  fun openReader(id: String, cacheChunks: Int = 16): VaultReader {
    require(ID.matches(id)) { "bad id" }
    val handle = RandomAccessFile(blob(id), "r")
    try {
      val reader = ChunkedReader(masterKey, FileSource(handle), cacheChunks)
      if (!reader.fileId.contentEquals(idBytes(id))) throw VerificationFailed()
      return VaultReader(handle, reader)
    } catch (e: IOException) {
      handle.close()
      throw e
    }
  }

  fun delete(ids: Set<String>) {
    recover()
    val (gone, kept) = list().partition { it.id in ids }
    if (gone.isEmpty()) return
    journal(gone.map { it.id })
    save(kept)
    gone.forEach { discard(it.id) }
    journal(emptyList())
  }

  private fun idBytes(id: String) = ByteArray(16) { id.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

  private fun decrypt(file: File, id: ByteArray, cancelled: () -> Boolean, sink: (ByteArray, Int) -> Unit): Long =
    RandomAccessFile(file, "r").use { handle ->
      val reader = ChunkedReader(masterKey, FileSource(handle), cacheChunks = 1)
      if (!reader.fileId.contentEquals(id)) throw VerificationFailed()
      val buffer = ByteArray(BUFFER)
      var offset = 0L
      // An empty file still has one chunk, and it has to authenticate too.
      if (reader.plaintextSize == 0L) reader.readAll()
      while (offset < reader.plaintextSize) {
        if (cancelled()) throw TransferCancelled()
        val n = reader.read(offset, buffer, 0, buffer.size)
        if (n <= 0) throw VerificationFailed()
        sink(buffer, n)
        offset += n
      }
      buffer.fill(0)
      offset
    }

  private companion object {
    const val INDEX_VERSION = 1
    const val BUFFER = 64 * 1024
    const val MAX_NAME = 500
    val ID = Regex("^[0-9a-f]{32}$")
  }
}
