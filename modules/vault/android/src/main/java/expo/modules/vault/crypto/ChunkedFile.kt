package expo.modules.vault.crypto

import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Chunked AES-256-GCM container. Pure JVM, no Android imports.
 *
 * Layout: header(28) || chunk0 || chunk1 || ... where each chunk is ciphertext||tag16.
 * Header: magic "LVLT"(4) | version(1) | chunkLog2(1) | reserved(2, zero) | fileId(16) | noncePrefix(4).
 * Every chunk holds 2^chunkLog2 plaintext bytes except the last (0..2^chunkLog2 bytes; an empty file is one empty chunk).
 * nonce = noncePrefix || chunkIndex(8, big-endian); AAD = header || chunkIndex(8, BE) || isFinal(1).
 * File key = HKDF-SHA256(masterKey, info = "file" || fileId).
 */
class VaultFormatException(message: String) : IOException(message)

/** Authentication failure: the bytes were modified, truncated, appended, reordered or come from another file/key. */
class VaultAuthException(message: String, cause: Throwable? = null) : IOException(message, cause)

interface ByteSource {
  val size: Long

  /** Reads exactly len bytes at pos or throws. */
  fun readFully(pos: Long, buf: ByteArray, off: Int, len: Int)
}

class ArraySource(private val data: ByteArray) : ByteSource {
  override val size: Long get() = data.size.toLong()
  override fun readFully(pos: Long, buf: ByteArray, off: Int, len: Int) {
    if (pos < 0 || pos + len > data.size) throw IOException("read past end")
    System.arraycopy(data, pos.toInt(), buf, off, len)
  }
}

class FileSource(private val file: RandomAccessFile) : ByteSource {
  override val size: Long get() = file.length()
  @Synchronized
  override fun readFully(pos: Long, buf: ByteArray, off: Int, len: Int) {
    file.seek(pos)
    file.readFully(buf, off, len)
  }
}

object ChunkedFormat {
  val MAGIC = byteArrayOf('L'.code.toByte(), 'V'.code.toByte(), 'L'.code.toByte(), 'T'.code.toByte())
  const val VERSION = 1
  const val HEADER_SIZE = 28
  const val TAG_SIZE = 16
  const val DEFAULT_CHUNK_LOG2 = 16
  const val MIN_CHUNK_LOG2 = 6
  const val MAX_CHUNK_LOG2 = 24
  const val KEY_SIZE = 32

  fun fileKey(masterKey: ByteArray, fileId: ByteArray): ByteArray =
    Hkdf.derive(masterKey, null, "file".toByteArray(Charsets.US_ASCII) + fileId, KEY_SIZE)

  fun nonce(prefix: ByteArray, index: Long): ByteArray {
    val n = ByteArray(12)
    System.arraycopy(prefix, 0, n, 0, 4)
    for (i in 0 until 8) n[4 + i] = (index ushr (56 - 8 * i)).toByte()
    return n
  }

  fun aad(header: ByteArray, index: Long, isFinal: Boolean): ByteArray {
    val a = ByteArray(header.size + 9)
    System.arraycopy(header, 0, a, 0, header.size)
    for (i in 0 until 8) a[header.size + i] = (index ushr (56 - 8 * i)).toByte()
    a[header.size + 8] = if (isFinal) 1 else 0
    return a
  }

  fun buildHeader(chunkLog2: Int, fileId: ByteArray, noncePrefix: ByteArray): ByteArray {
    val h = ByteArray(HEADER_SIZE)
    System.arraycopy(MAGIC, 0, h, 0, 4)
    h[4] = VERSION.toByte()
    h[5] = chunkLog2.toByte()
    System.arraycopy(fileId, 0, h, 8, 16)
    System.arraycopy(noncePrefix, 0, h, 24, 4)
    return h
  }

  /** Plaintext size derived from total container length. Throws VaultFormatException when the length is impossible. */
  fun plaintextSize(containerLength: Long, chunkLog2: Int): Long {
    val chunk = 1L shl chunkLog2
    val stride = chunk + TAG_SIZE
    val body = containerLength - HEADER_SIZE
    if (body < TAG_SIZE) throw VaultFormatException("too short")
    val n = (body + stride - 1) / stride
    val last = body - (n - 1) * stride
    if (last < TAG_SIZE) throw VaultFormatException("bad tail")
    return (n - 1) * chunk + (last - TAG_SIZE)
  }

  fun chunkCount(plaintextSize: Long, chunkLog2: Int): Long =
    if (plaintextSize == 0L) 1 else ((plaintextSize + (1L shl chunkLog2) - 1) ushr chunkLog2)

  private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray): Cipher =
    Cipher.getInstance("AES/GCM/NoPadding").apply {
      init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
      updateAAD(aad)
    }

  fun encryptChunk(key: ByteArray, header: ByteArray, noncePrefix: ByteArray, index: Long, isFinal: Boolean, pt: ByteArray, len: Int): ByteArray =
    cipher(Cipher.ENCRYPT_MODE, key, nonce(noncePrefix, index), aad(header, index, isFinal)).doFinal(pt, 0, len)

  fun decryptChunk(key: ByteArray, header: ByteArray, noncePrefix: ByteArray, index: Long, isFinal: Boolean, ct: ByteArray): ByteArray =
    try {
      cipher(Cipher.DECRYPT_MODE, key, nonce(noncePrefix, index), aad(header, index, isFinal)).doFinal(ct)
    } catch (e: java.security.GeneralSecurityException) {
      throw VaultAuthException("chunk $index failed authentication", e)
    }
}

data class WriteStats(val plaintextBytes: Long, val ciphertextBytes: Long, val chunks: Long)

/** Streaming encryptor. The last chunk is held back until finish() so it can be flagged final. */
class ChunkedWriter(
  masterKey: ByteArray,
  private val out: OutputStream,
  private val chunkLog2: Int = ChunkedFormat.DEFAULT_CHUNK_LOG2,
  random: SecureRandom = SecureRandom(),
  fileId: ByteArray = ByteArray(16).also { random.nextBytes(it) },
) {
  private val chunkSize = 1 shl chunkLog2
  private val noncePrefix = ByteArray(4).also { random.nextBytes(it) }
  private val header = ChunkedFormat.buildHeader(chunkLog2, fileId, noncePrefix)
  private val key = ChunkedFormat.fileKey(masterKey, fileId)
  private val buffer = ByteArray(chunkSize)
  private var buffered = 0
  private var index = 0L
  private var plaintext = 0L
  private var ciphertext = 0L
  private var finished = false

  init {
    require(chunkLog2 in ChunkedFormat.MIN_CHUNK_LOG2..ChunkedFormat.MAX_CHUNK_LOG2) { "bad chunkLog2" }
    require(fileId.size == 16)
    out.write(header)
    ciphertext += header.size
  }

  fun write(data: ByteArray, off: Int = 0, len: Int = data.size) {
    check(!finished)
    var pos = off
    var left = len
    while (left > 0) {
      if (buffered == chunkSize) flushChunk(false)
      val n = minOf(left, chunkSize - buffered)
      System.arraycopy(data, pos, buffer, buffered, n)
      buffered += n
      pos += n
      left -= n
    }
    plaintext += len
  }

  private fun flushChunk(isFinal: Boolean) {
    val ct = ChunkedFormat.encryptChunk(key, header, noncePrefix, index, isFinal, buffer, buffered)
    out.write(ct)
    ciphertext += ct.size
    index++
    buffered = 0
  }

  fun finish(): WriteStats {
    check(!finished)
    flushChunk(true)
    finished = true
    out.flush()
    buffer.fill(0)
    return WriteStats(plaintext, ciphertext, index)
  }
}

/** Random-access decryptor over a [ByteSource]. Thread-safe; keeps a tiny LRU of decrypted chunks. */
class ChunkedReader(masterKey: ByteArray, private val src: ByteSource, cacheChunks: Int = 4) {
  private val header = ByteArray(ChunkedFormat.HEADER_SIZE)
  val chunkLog2: Int
  private val chunkSize: Int
  private val noncePrefix = ByteArray(4)
  private val key: ByteArray
  val plaintextSize: Long
  val chunkCount: Long
  private val containerLength = src.size

  /** The id in the authenticated header, to check the file is the one that was asked for. */
  val fileId: ByteArray get() = header.copyOfRange(8, 24)

  private val cache = object : LinkedHashMap<Long, ByteArray>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = size > cacheChunks
  }

  /** Called after each chunk is actually decrypted (cache miss): index, nanos spent. For instrumentation. */
  @Volatile var onChunkDecrypted: ((Long, Long) -> Unit)? = null

  init {
    if (containerLength < ChunkedFormat.HEADER_SIZE) throw VaultFormatException("too short")
    src.readFully(0, header, 0, header.size)
    for (i in 0 until 4) if (header[i] != ChunkedFormat.MAGIC[i]) throw VaultFormatException("bad magic")
    if (header[4].toInt() != ChunkedFormat.VERSION) throw VaultFormatException("bad version")
    chunkLog2 = header[5].toInt()
    if (chunkLog2 !in ChunkedFormat.MIN_CHUNK_LOG2..ChunkedFormat.MAX_CHUNK_LOG2) throw VaultFormatException("bad chunk size")
    if (header[6].toInt() != 0 || header[7].toInt() != 0) throw VaultFormatException("bad reserved")
    chunkSize = 1 shl chunkLog2
    System.arraycopy(header, 24, noncePrefix, 0, 4)
    key = ChunkedFormat.fileKey(masterKey, header.copyOfRange(8, 24))
    plaintextSize = ChunkedFormat.plaintextSize(containerLength, chunkLog2)
    chunkCount = ChunkedFormat.chunkCount(plaintextSize, chunkLog2)
  }

  private fun readChunk(index: Long): ByteArray {
    synchronized(cache) { cache[index]?.let { return it } }
    val stride = chunkSize + ChunkedFormat.TAG_SIZE
    val start = ChunkedFormat.HEADER_SIZE + index * stride
    val isFinal = index == chunkCount - 1
    val len = if (isFinal) (containerLength - start).toInt() else stride
    val ct = ByteArray(len)
    src.readFully(start, ct, 0, len)
    val t0 = System.nanoTime()
    val pt = ChunkedFormat.decryptChunk(key, header, noncePrefix, index, isFinal, ct)
    onChunkDecrypted?.invoke(index, System.nanoTime() - t0)
    synchronized(cache) { cache[index] = pt }
    return pt
  }

  /** Drops the decrypted chunks and the file key. The reader cannot be used afterwards. */
  fun wipe() {
    synchronized(cache) {
      cache.values.forEach { it.fill(0) }
      cache.clear()
    }
    key.fill(0)
  }

  /** Reads up to len plaintext bytes at offset. Returns bytes read (0 at/after EOF). Throws on any authentication failure. */
  fun read(offset: Long, buf: ByteArray, off: Int, len: Int): Int {
    if (offset < 0) throw IOException("negative offset")
    if (offset >= plaintextSize || len <= 0) return 0
    val want = minOf(len.toLong(), plaintextSize - offset).toInt()
    var done = 0
    while (done < want) {
      val pos = offset + done
      val index = pos ushr chunkLog2
      val within = (pos and (chunkSize - 1).toLong()).toInt()
      val chunk = readChunk(index)
      val n = minOf(want - done, chunk.size - within)
      if (n <= 0) throw VaultAuthException("short chunk $index")
      System.arraycopy(chunk, within, buf, off + done, n)
      done += n
    }
    return done
  }

  fun readAll(): ByteArray {
    val out = ByteArray(Math.toIntExact(plaintextSize))
    var pos = 0
    while (pos < out.size) {
      val n = read(pos.toLong(), out, pos, out.size - pos)
      if (n <= 0) throw VaultAuthException("unexpected eof")
      pos += n
    }
    return out
  }
}