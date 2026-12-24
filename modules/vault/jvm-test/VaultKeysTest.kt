import expo.modules.vault.crypto.*

var failures = 0
fun report(name: String, ok: Boolean) {
  if (!ok) failures++
  println((if (ok) "PASS" else "FAIL") + " | " + name)
}

fun main() {
  val master = VaultKeys.randomBytes(32)
  val salt = VaultKeys.randomBytes(16)
  val pepper: (ByteArray) -> ByteArray = { Hkdf.hmac(ByteArray(32) { 7 }, it) }
  val otherPepper: (ByteArray) -> ByteArray = { Hkdf.hmac(ByteArray(32) { 8 }, it) }
  val kek = VaultKeys.pinKek("123456", salt, 1000, pepper)
  val slot = VaultKeys.wrap(kek, master, "pin")

  report("right PIN unwraps", VaultKeys.unwrap(kek, slot, "pin")?.contentEquals(master) == true)
  report("wrong PIN fails", VaultKeys.unwrap(VaultKeys.pinKek("123457", salt, 1000, pepper), slot, "pin") == null)
  report("right PIN, other device pepper fails", VaultKeys.unwrap(VaultKeys.pinKek("123456", salt, 1000, otherPepper), slot, "pin") == null)
  report("slot cannot be relabelled", VaultKeys.unwrap(kek, slot, "recovery") == null)

  val code = VaultKeys.newRecoveryCode()
  val typed = code.lowercase().chunked(5).joinToString(" - ")
  report("recovery code survives retyping", VaultKeys.normalizeRecoveryCode(typed) == code)
  report("short code rejected", VaultKeys.normalizeRecoveryCode(code.dropLast(1)) == null)

  report("secret rules",
    VaultKeys.secretKind("123456") == "pin" && VaultKeys.secretKind("123456789012") == "pin" &&
      VaultKeys.secretKind("12345") == null && VaultKeys.secretKind("1234567890123") == null &&
      VaultKeys.secretKind("abc12345") == "password" && VaultKeys.secretKind("abc123") == null &&
      VaultKeys.secretKind("abc 12345") == null)

  report("lockout schedule",
    listOf(0, 4, 5, 6, 11, 12, 100).map { VaultKeys.lockoutSeconds(it) } == listOf(0L, 0L, 30L, 60L, 1920L, 3600L, 3600L))

  println(if (failures == 0) "ALL PASS" else "FAILURES: $failures")
  if (failures != 0) System.exit(1)
}
