import expo.modules.vault.crypto.*
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Random

val master = ByteArray(32).also { SecureRandom().nextBytes(it) }
var failures = 0
fun report(name: String, ok: Boolean, extra: String = "") {
  if (!ok) failures++
  println((if (ok) "PASS" else "FAIL") + " | " + name + (if (extra.isNotEmpty()) " | $extra" else ""))
}

fun encrypt(pt: ByteArray, log2: Int = 16, key: ByteArray = master, writeStep: Int = 70001): ByteArray {
  val out = ByteArrayOutputStream()
  val w = ChunkedWriter(key, out, log2)
  var p = 0
  while (p < pt.size) { val n = minOf(writeStep, pt.size - p); w.write(pt, p, n); p += n }
  w.finish()
  return out.toByteArray()
}

fun decryptAll(ct: ByteArray, key: ByteArray = master): Result<ByteArray> =
  runCatching { ChunkedReader(key, ArraySource(ct)).readAll() }

fun rnd(n: Int, seed: Long = 1): ByteArray = ByteArray(n).also { Random(seed).nextBytes(it) }

fun main() {
  // 1. round trip
  for (size in intArrayOf(0, 1, 65535, 65536, 65537, 5 * 1024 * 1024)) {
    val pt = rnd(size, size.toLong())
    val t0 = System.nanoTime()
    val ct = encrypt(pt)
    val ms = (System.nanoTime() - t0) / 1e6
    val r = ChunkedReader(master, ArraySource(ct))
    val back = runCatching { r.readAll() }.getOrNull()
    val expectedCt = 28L + pt.size + 16L * ChunkedFormat.chunkCount(pt.size.toLong(), 16)
    report("roundtrip size=$size", back != null && back.contentEquals(pt) && r.plaintextSize == size.toLong() && ct.size.toLong() == expectedCt,
      "ct=${ct.size} chunks=${r.chunkCount} enc=${"%.1f".format(ms)}ms")
  }

  // 2. random access on 5MB
  run {
    val pt = rnd(5 * 1024 * 1024 + 123, 7)
    val r = ChunkedReader(master, ArraySource(encrypt(pt)), cacheChunks = 4)
    val rng = Random(42)
    var bad = 0
    val n = 3000
    repeat(n) {
      val off = if (it % 10 == 0) (pt.size - rng.nextInt(100)).toLong() else rng.nextInt(pt.size).toLong()
      val len = rng.nextInt(200000) + 1
      val buf = ByteArray(len)
      val got = r.read(off, buf, 0, len)
      val exp = minOf(len.toLong(), maxOf(0L, pt.size - off)).toInt()
      if (got != exp || !buf.copyOfRange(0, got).contentEquals(pt.copyOfRange(off.toInt(), off.toInt() + got))) bad++
    }
    // boundary reads
    for (off in longArrayOf(0, 65535, 65536, 65537, 131071, 131072)) {
      val buf = ByteArray(3); val got = r.read(off, buf, 0, 3)
      if (got != 3 || !buf.contentEquals(pt.copyOfRange(off.toInt(), off.toInt() + 3))) bad++
    }
    report("random-access reads x$n (+boundaries)", bad == 0, "mismatches=$bad")
  }

  // 3. single byte flip
  run {
    val pt = rnd(3 * 1024 + 100, 3)
    val ct = encrypt(pt, log2 = 10)
    var undetected = 0
    for (i in ct.indices) {
      val c = ct.copyOf(); c[i] = (c[i].toInt() xor 1).toByte()
      val r = decryptAll(c)
      if (r.isSuccess) undetected++
    }
    report("flip every byte exhaustive (chunkLog2=10, ${ct.size} positions)", undetected == 0, "undetected=$undetected")
  }
  run {
    val pt = rnd(65536 * 2 + 1000, 4)
    val ct = encrypt(pt)
    val positions = LinkedHashSet<Int>()
    for (i in 0 until 28) positions.add(i)
    val stride = 65536 + 16
    for (k in 0 until 3) {
      val s = 28 + k * stride
      for (d in intArrayOf(0, 1, 2, 100)) positions.add(s + d)
      val end = if (k < 2) s + stride else ct.size
      for (d in 1..20) positions.add(end - d)
    }
    val rng = Random(9); repeat(2000) { positions.add(rng.nextInt(ct.size)) }
    var undetected = 0
    for (i in positions) for (bit in intArrayOf(0x01, 0x80)) {
      val c = ct.copyOf(); c[i] = (c[i].toInt() xor bit).toByte()
      if (decryptAll(c).isSuccess) undetected++
    }
    report("flip sampled bytes (chunkLog2=16, header+tags+edges+2000 random, ${positions.size} pos x2 bits)", undetected == 0, "undetected=$undetected")
  }

  // 4. truncation / append
  run {
    val pt = rnd(65536 * 3, 5) // exactly 3 full chunks
    val ct = encrypt(pt)
    val stride = 65536 + 16
    val cases = linkedMapOf(
      "truncate to 2 chunks (boundary)" to ct.copyOf(28 + 2 * stride),
      "truncate to 1 chunk (boundary)" to ct.copyOf(28 + stride),
      "truncate mid-chunk" to ct.copyOf(28 + 2 * stride + 1000),
      "truncate last byte" to ct.copyOf(ct.size - 1),
      "truncate to header only" to ct.copyOf(28),
      "truncate to empty" to ByteArray(0),
      "append 1 byte" to ct + byteArrayOf(0),
      "append copy of chunk 0" to ct + ct.copyOfRange(28, 28 + stride),
      "append 16 zero bytes (empty chunk)" to ct + ByteArray(16),
    )
    for ((name, data) in cases) report(name, decryptAll(data).isFailure)
  }
  run {
    val pt = rnd(65536 + 500, 6)
    val ct = encrypt(pt)
    report("truncate to 1st chunk boundary (partial tail file)", decryptAll(ct.copyOf(28 + 65536 + 16)).isFailure)
  }

  // 5. swap chunks
  run {
    val pt = rnd(65536 * 3 + 10, 8)
    val ct = encrypt(pt)
    val stride = 65536 + 16
    val c = ct.copyOf()
    System.arraycopy(ct, 28 + stride, c, 28, stride)
    System.arraycopy(ct, 28, c, 28 + stride, stride)
    report("swap chunk 0 and 1", decryptAll(c).isFailure)
    val d = ct.copyOf()
    System.arraycopy(ct, 28 + 2 * stride, d, 28, stride)
    System.arraycopy(ct, 28, d, 28 + 2 * stride, stride)
    report("swap chunk 0 and 2", decryptAll(d).isFailure)
    val e = ct.copyOf()
    System.arraycopy(ct, 28, e, 28 + stride, stride) // duplicate chunk 0 over chunk 1
    report("replay chunk 0 over chunk 1", decryptAll(e).isFailure)
  }

  // 6. cross-file
  run {
    val a = encrypt(rnd(65536 * 3, 11))
    val b = encrypt(rnd(65536 * 3, 12))
    val stride = 65536 + 16
    val spliced = a.copyOf()
    System.arraycopy(b, 28 + stride, spliced, 28 + stride, stride)
    report("chunk 1 from another file (same master, same size)", decryptAll(spliced).isFailure)
    val finalSpliced = a.copyOf()
    System.arraycopy(b, 28 + 2 * stride, finalSpliced, 28 + 2 * stride, stride)
    report("final chunk from another file", decryptAll(finalSpliced).isFailure)
    val hdr = b.copyOf(); System.arraycopy(a, 0, hdr, 0, 28)
    report("file A header on file B body", decryptAll(hdr).isFailure)
    report("wrong master key", decryptAll(a, ByteArray(32)).isFailure)
    report("correct master key control", decryptAll(a).isSuccess)
  }

  // 7. per-file key uniqueness & nonce uniqueness sanity
  run {
    val pt = rnd(1000, 1)
    val a = encrypt(pt); val b = encrypt(pt)
    report("same plaintext twice differs (fileId/noncePrefix random)", !a.contentEquals(b))
  }

  // 8. throughput (informational)
  run {
    val pt = rnd(64 * 1024 * 1024, 2)
    val t0 = System.nanoTime(); val ct = encrypt(pt); val e = (System.nanoTime() - t0) / 1e9
    val r = ChunkedReader(master, ArraySource(ct)); val t1 = System.nanoTime(); r.readAll(); val d = (System.nanoTime() - t1) / 1e9
    println("INFO | desktop JVM throughput 64MB: encrypt=${"%.0f".format(64 / e)} MB/s decrypt=${"%.0f".format(64 / d)} MB/s (not representative of phone)")
  }

  println(if (failures == 0) "ALL PASS" else "FAILURES: $failures")
  if (failures != 0) System.exit(1)
}