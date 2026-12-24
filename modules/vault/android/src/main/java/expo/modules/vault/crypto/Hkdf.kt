package expo.modules.vault.crypto

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** RFC 5869 HKDF over HMAC-SHA256. Pure JVM. */
object Hkdf {
  private const val ALGORITHM = "HmacSHA256"
  const val HASH_LEN = 32

  fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
    val mac = Mac.getInstance(ALGORITHM)
    mac.init(SecretKeySpec(if (key.isEmpty()) ByteArray(HASH_LEN) else key, ALGORITHM))
    for (part in parts) mac.update(part)
    return mac.doFinal()
  }

  fun extract(salt: ByteArray?, ikm: ByteArray): ByteArray =
    hmac(if (salt == null || salt.isEmpty()) ByteArray(HASH_LEN) else salt, ikm)

  fun expand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
    require(length in 1..255 * HASH_LEN) { "bad HKDF length" }
    val out = ByteArray(length)
    var previous = ByteArray(0)
    var written = 0
    var counter = 1
    while (written < length) {
      previous = hmac(prk, previous, info, byteArrayOf(counter.toByte()))
      val n = minOf(previous.size, length - written)
      System.arraycopy(previous, 0, out, written, n)
      written += n
      counter++
    }
    return out
  }

  fun derive(ikm: ByteArray, salt: ByteArray?, info: ByteArray, length: Int): ByteArray =
    expand(extract(salt, ikm), info, length)
}