import expo.modules.vault.storage.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom

var failures = 0
fun report(name: String, ok: Boolean) {
  if (!ok) failures++
  println((if (ok) "PASS" else "FAIL") + " | " + name)
}

fun main() {
  val root = java.nio.file.Files.createTempDirectory("vault").toFile()
  val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
  val vault = VaultRepository(root, key)
  val blobs = File(root, "files")
  val data = ByteArray(200_000).also { SecureRandom().nextBytes(it) }
  fun export(id: String) = ByteArrayOutputStream().also { vault.export(id, it) }.toByteArray()

  val a = vault.add("secret name.pdf", "application/pdf", data.size.toLong(), ByteArrayInputStream(data))
  val empty = vault.add("empty", "text/plain", 0, ByteArrayInputStream(ByteArray(0)))
  report("add, list, export", vault.list().map { it.name } == listOf("secret name.pdf", "empty") && export(a.id).contentEquals(data))
  report("empty file", export(empty.id).isEmpty())
  report("no name on disk", root.walk().filter { it.isFile }.none { "secret name" in it.name || "secret name" in it.readText(Charsets.ISO_8859_1) })

  report("short source is refused", runCatching {
    vault.add("x", "a/b", data.size + 1L, ByteArrayInputStream(data))
  }.exceptionOrNull() is VerificationFailed)

  val failing = object : InputStream() {
    var reads = 0
    override fun read(): Int = throw IOException("no")
    override fun read(b: ByteArray): Int = if (reads++ < 2) b.size else throw IOException("unplugged")
  }
  runCatching { vault.add("y", "a/b", -1, failing) }
  runCatching { vault.add("z", "a/b", -1, ByteArrayInputStream(data), cancelled = { true }) }
  report("failed and cancelled adds leave nothing", blobs.list()!!.size == 2 && !File(root, "journal").exists())

  // What a kill between the rename and the index write leaves behind, next to a file that was never journaled.
  val orphan = "0".repeat(32)
  val stranger = "1".repeat(32)
  File(blobs, "$orphan.lvf").writeBytes(data)
  File(blobs, "$orphan.part").writeBytes(data)
  File(blobs, "$stranger.lvf").writeBytes(data)
  File(root, "journal").writeText("$orphan\n${a.id}")
  VaultRepository(root, key).recover()
  report("recover drops only journaled, unlisted files",
    !File(blobs, "$orphan.lvf").exists() && !File(blobs, "$orphan.part").exists() &&
      File(blobs, "$stranger.lvf").exists() && File(blobs, "${a.id}.lvf").exists())

  val index = File(root, "index.bin")
  val good = index.readBytes()
  index.writeBytes(good.copyOf().also { it[it.size - 1] = (it.last().toInt() xor 1).toByte() })
  File(root, "journal").writeText(a.id)
  report("damaged index removes nothing", runCatching { vault.recover() }.isFailure && File(blobs, "${a.id}.lvf").exists())
  index.writeBytes(good)

  vault.openReader(a.id).use { reader ->
    val part = ByteArray(70_000)
    val n = reader.read(130_000L, part, 0, part.size)
    val back = ByteArray(100)
    reader.read(5L, back, 0, back.size)
    report("random reads match", n == part.size && part.contentEquals(data.copyOfRange(130_000, 200_000)) &&
      back.contentEquals(data.copyOfRange(5, 105)) && reader.read(data.size.toLong(), back, 0, 10) == 0)
    reader.close()
    report("closed reader refuses", runCatching { reader.read(0L, back, 0, 10) }.isFailure)
  }

  File(blobs, "${empty.id}.lvf").copyTo(File(blobs, "${a.id}.lvf"), overwrite = true)
  report("swapped blobs are refused", runCatching { export(a.id) }.isFailure)

  vault.delete(setOf(a.id, empty.id))
  report("delete", vault.list().isEmpty() && !File(blobs, "${a.id}.lvf").exists() && !File(blobs, "${empty.id}.lvf").exists())
  report("wrong key cannot list", runCatching { VaultRepository(root, ByteArray(32)).list() }.isFailure)

  root.deleteRecursively()
  println(if (failures == 0) "ALL PASS" else "FAILURES: $failures")
  if (failures != 0) System.exit(1)
}
