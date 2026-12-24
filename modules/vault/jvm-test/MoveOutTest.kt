import expo.modules.vault.crypto.ChunkedWriter
import expo.modules.vault.crypto.Hkdf
import expo.modules.vault.storage.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom

var failed = 0
fun check(name: String, ok: Boolean) {
  if (!ok) failed++
  println((if (ok) "PASS" else "FAIL") + " | " + name)
}

/** Shared storage as a map of path to bytes. [hidden] names exist but the app cannot see them. */
class FakePhone : OutsideStorage {
  val files = LinkedHashMap<String, ByteArray>()
  val hidden = HashSet<String>()
  var corrupt = false
  var failPublish = false
  var pending = 0

  override fun findIdentical(size: Long, destination: Destination, name: String, matches: (InputStream) -> Boolean): String? =
    files.entries.firstOrNull { it.value.size.toLong() == size && matches(ByteArrayInputStream(it.value)) }?.key

  override fun create(destination: Destination, name: String, mimeType: String, size: Long, avoid: Set<String>): NewFile {
    val chosen = generateSequence(0) { it + 1 }.map { FileNames.numbered(name, it) }
      .first { it !in avoid && destination.folder + it !in files }
    val path = destination.folder + chosen
    val out = ByteArrayOutputStream()
    pending++
    return object : NewFile {
      override val name = chosen
      override fun write(block: (OutputStream) -> Unit) = block(out)
      override fun read(): InputStream =
        ByteArrayInputStream(out.toByteArray().also { if (corrupt) it[0] = (it[0] + 1).toByte() })
      override fun publish(acceptRenamed: Boolean): String? {
        if (failPublish) throw IOException("no")
        pending--
        if (path in hidden) return null
        files[path] = out.toByteArray()
        return path
      }
      override fun discard() {
        pending--
      }
    }
  }
}

fun main() {
  val root = java.nio.file.Files.createTempDirectory("vault").toFile()
  val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
  val vault = VaultRepository(root, key)
  fun bytes() = ByteArray(100_000).also { SecureRandom().nextBytes(it) }
  fun add(data: ByteArray, name: String, type: String = "video/mp4", folder: String = "") =
    vault.add(name, type, data.size.toLong(), ByteArrayInputStream(data), relativePath = folder)
  fun kept(entry: VaultEntry) = vault.list().any { it.id == entry.id }

  // An index exactly as the previous build wrote it: version 1, five fields, nothing after them.
  val oldData = bytes()
  val old = add(oldData, "old.mp4")
  val plain = ByteArrayOutputStream()
  DataOutputStream(plain).run {
    writeInt(1)
    writeInt(1)
    writeUTF(old.id)
    writeUTF(old.name)
    writeUTF(old.mimeType)
    writeLong(old.size)
    writeLong(old.addedAt)
  }
  File(root, "index.bin").outputStream().use {
    ChunkedWriter(Hkdf.derive(key, null, "vault/index".toByteArray(), 32), it).run {
      write(plain.toByteArray())
      finish()
    }
  }
  val loaded = vault.list().single()
  check("old index loads", loaded.id == old.id && loaded.name == "old.mp4" && loaded.size == old.size && loaded.relativePath == "")
  val placed = add(bytes(), "new.mp4", folder = "DCIM/Camera/")
  check("folder is kept beside an old entry", vault.list().map { it.relativePath } == listOf("", "DCIM/Camera/"))

  val phone = FakePhone()
  val first = vault.moveOut(loaded, phone)
  check("old entry goes to its type folder", first is MoveResult.Removed && first.path == "Movies/old.mp4" &&
    phone.files["Movies/old.mp4"].contentEquals(oldData) && !kept(old) && !File(root, "files/${old.id}.lvf").exists())
  check("goes back to the folder it came from", vault.moveOut(placed, phone).path == "DCIM/Camera/new.mp4")

  val again = add(oldData, "renamed.mp4")
  val existing = vault.moveOut(again, phone)
  check("identical file is not written again", existing is MoveResult.Existing && existing.path == "Movies/old.mp4" &&
    kept(again) && phone.files.size == 2)

  phone.files["Movies/clip.mp4"] = byteArrayOf(1)
  phone.hidden.add("Movies/clip.1.mp4")
  val clip = add(bytes(), "clip.mp4")
  check("taken names are numbered, never overwritten", vault.moveOut(clip, phone).path == "Movies/clip.2.mp4" &&
    phone.files["Movies/clip.mp4"].contentEquals(byteArrayOf(1)))

  val bad = add(bytes(), "bad.mp4")
  phone.corrupt = true
  check("a copy that reads back wrong is dropped", runCatching { vault.moveOut(bad, phone) }.exceptionOrNull() is VerificationFailed &&
    kept(bad) && "Movies/bad.mp4" !in phone.files && phone.pending == 0)
  phone.corrupt = false
  phone.failPublish = true
  check("a failed publish keeps the file", runCatching { vault.moveOut(bad, phone) }.isFailure && kept(bad) && phone.pending == 0)
  phone.failPublish = false
  check("a cancelled move keeps the file",
    runCatching { vault.moveOut(bad, phone, cancelled = { true }) }.exceptionOrNull() is TransferCancelled && kept(bad))

  val blob = File(root, "files/${bad.id}.lvf")
  blob.writeBytes(blob.readBytes().also { it[it.size - 1] = (it.last() + 1).toByte() })
  check("a damaged vault copy writes nothing", runCatching { vault.moveOut(bad, phone) }.isFailure && kept(bad) &&
    "Movies/bad.mp4" !in phone.files && phone.pending == 0)

  check("numbered names", FileNames.numbered("a.b.mp4", 2) == "a.b.2.mp4" && FileNames.numbered(".env", 1) == ".env.1" &&
    FileNames.numbered("readme", 1) == "readme.1" && FileNames.numbered("x".repeat(300) + ".mp4", 1).length == 255)
  check("unsafe names", FileNames.safe("../a/b:c") == ".._a_b_c" && FileNames.safe("..") == "file")
  check("renumbered names", FileNames.isRenumbered("a.mp4", "a (1).mp4") && !FileNames.isRenumbered("a.mp4", "a.mp4"))
  check("destinations", Destinations.of("Download/x", "video/mp4") == Destination(Place.DOWNLOADS, "Download/x/") &&
    Destinations.of("Movies", "audio/mpeg") == Destination(Place.AUDIO, "Music/") &&
    Destinations.of("../Movies", "image/png") == Destination(Place.IMAGES, "Pictures/") &&
    Destinations.of("WhatsApp/Media", "application/pdf") == Destination(Place.DOWNLOADS, "Download/"))

  root.deleteRecursively()
  println(if (failed == 0) "ALL PASS" else "FAILURES: $failed")
  if (failed != 0) System.exit(1)
}
