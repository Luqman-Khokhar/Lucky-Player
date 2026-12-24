package expo.modules.vault.storage

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** The shared storage collections a file can be written back to. */
enum class Place { VIDEO, IMAGES, AUDIO, DOWNLOADS, DOCUMENTS }

/** [folder] is relative to the phone's storage and ends with a slash. */
data class Destination(val place: Place, val folder: String)

object Destinations {
  /** The top folders Android accepts for each media collection. */
  private val MEDIA_FOLDERS = mapOf(
    Place.VIDEO to setOf("DCIM", "Movies", "Pictures"),
    Place.IMAGES to setOf("DCIM", "Pictures"),
    Place.AUDIO to setOf("Music", "Podcasts", "Ringtones", "Alarms", "Notifications", "Audiobooks", "Recordings")
  )

  fun fallback(mimeType: String): Destination = when (mimeType.substringBefore('/')) {
    "video" -> Destination(Place.VIDEO, "Movies/")
    "image" -> Destination(Place.IMAGES, "Pictures/")
    "audio" -> Destination(Place.AUDIO, "Music/")
    else -> Destination(Place.DOWNLOADS, "Download/")
  }

  /** The folder the file came from when Android lets this kind of file go there, otherwise the one for its type. */
  fun of(relativePath: String, mimeType: String): Destination {
    val fallback = fallback(mimeType)
    val folder = clean(relativePath) ?: return fallback
    return when (val top = folder.substringBefore('/')) {
      "Download" -> Destination(Place.DOWNLOADS, folder)
      "Documents" -> Destination(Place.DOCUMENTS, folder)
      else -> if (MEDIA_FOLDERS[fallback.place]?.contains(top) == true) Destination(fallback.place, folder) else fallback
    }
  }

  fun clean(path: String): String? {
    val parts = path.split('/').filter { it.isNotEmpty() }
    if (parts.isEmpty() || parts.any { it == "." || it == ".." }) return null
    return parts.joinToString("/", postfix = "/")
  }
}

object FileNames {
  private const val MAX_BYTES = 255
  private const val REFUSED = "/\\:*?\"<>|"

  /** Characters shared storage refuses are replaced, so the name asked for is the name that is written. */
  fun safe(name: String): String {
    val cleaned = name.map { if (it.code < 32 || it.code == 127 || it in REFUSED) '_' else it }.joinToString("").trim()
    return if (cleaned.all { it == '.' }) "file" else cleaned
  }

  private fun split(name: String): Pair<String, String> {
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
  }

  /** name.ext, then name.1.ext, name.2.ext and so on, cut to what a file system accepts. */
  fun numbered(name: String, number: Int): String {
    var (base, extension) = split(name)
    if (extension.toByteArray().size > MAX_BYTES / 2) {
      base = name
      extension = ""
    }
    val tail = (if (number == 0) "" else ".$number") + extension
    while (base.length > 1 && (base + tail).toByteArray().size > MAX_BYTES) {
      base = base.dropLast(if (base.last().isLowSurrogate()) 2 else 1)
    }
    return base + tail
  }

  /** Android renames "name.ext" to "name (1).ext" when a file it did not show this app already has the name. */
  fun isRenumbered(requested: String, actual: String): Boolean {
    val (base, extension) = split(requested)
    return Regex(Regex.escape(base) + " [(][0-9]+[)]" + Regex.escape(extension)).matches(actual)
  }
}

/** A file being written to shared storage. Nothing else sees it until it is published. */
interface NewFile {
  val name: String
  fun write(block: (OutputStream) -> Unit)
  fun read(): InputStream

  /** Returns the full path. Null means the name turned out to be taken and the file was removed again. */
  fun publish(acceptRenamed: Boolean): String?
  fun discard()
}

interface OutsideStorage {
  /** Full path of a file the app can see that has [size] bytes and passes [matches], or null. */
  fun findIdentical(size: Long, destination: Destination, name: String, matches: (InputStream) -> Boolean): String?

  /** Never opens a file that is already there. [avoid] holds names found to be taken. */
  fun create(destination: Destination, name: String, mimeType: String, size: Long, avoid: Set<String>): NewFile
}

sealed class MoveResult(val path: String) {
  class Removed(path: String) : MoveResult(path)

  /** The same file is already outside, so nothing was written and the vault keeps its copy. */
  class Existing(path: String) : MoveResult(path)

  /** A verified copy was written, but the vault could not drop its own. */
  class CopiedNotRemoved(path: String) : MoveResult(path)
}

private const val NAME_ATTEMPTS = 20

private object Discard : OutputStream() {
  override fun write(b: Int) = Unit
  override fun write(b: ByteArray, off: Int, len: Int) = Unit
}

private fun InputStream.hasContent(size: Long, digest: ByteArray, cancelled: () -> Boolean): Boolean {
  val hash = MessageDigest.getInstance("SHA-256")
  val buffer = ByteArray(64 * 1024)
  var total = 0L
  while (true) {
    if (cancelled()) throw TransferCancelled()
    val n = read(buffer)
    if (n < 0) break
    hash.update(buffer, 0, n)
    total += n
    if (total > size) return false
  }
  buffer.fill(0)
  return total == size && MessageDigest.isEqual(hash.digest(), digest)
}

/**
 * Moves one file out of the vault. The vault copy is dropped only after the written file was read back and found
 * complete and identical. Anything thrown leaves the file in the vault and nothing half written outside.
 */
fun VaultRepository.moveOut(
  entry: VaultEntry,
  storage: OutsideStorage,
  onBytes: (Long) -> Unit = {},
  cancelled: () -> Boolean = { false }
): MoveResult {
  val digest by lazy {
    val hash = MessageDigest.getInstance("SHA-256")
    export(entry.id, DigestOutputStream(Discard, hash), cancelled = cancelled)
    hash.digest()
  }
  val same = { input: InputStream -> input.hasContent(entry.size, digest, cancelled) }
  val destination = Destinations.of(entry.relativePath, entry.mimeType)
  val name = FileNames.safe(entry.name)
  storage.findIdentical(entry.size, destination, name, same)?.let { return MoveResult.Existing(it) }

  val taken = HashSet<String>()
  var path: String? = null
  while (path == null) {
    val file = storage.create(destination, name, entry.mimeType, entry.size, taken)
    try {
      file.write { out -> export(entry.id, out, onBytes, cancelled) }
      if (!file.read().use(same)) throw VerificationFailed()
      path = file.publish(taken.size >= NAME_ATTEMPTS)
    } catch (e: Throwable) {
      runCatching { file.discard() }
      throw e
    }
    if (path == null && !taken.add(file.name)) throw IOException("could not find a free name")
  }

  try {
    delete(setOf(entry.id))
  } catch (_: IOException) {
    // The index may have been saved before the failure; only a file it still names counts as kept.
    if (runCatching { list().any { it.id == entry.id } }.getOrDefault(true)) return MoveResult.CopiedNotRemoved(path)
  }
  return MoveResult.Removed(path)
}
