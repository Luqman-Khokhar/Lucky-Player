package expo.modules.vault

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Replaces [this] in one step: after a crash the file holds either the old bytes or the new ones. */
fun File.writeAtomically(bytes: ByteArray) {
  val temp = File(parentFile, "$name.tmp")
  FileOutputStream(temp).use {
    it.write(bytes)
    it.fd.sync()
  }
  if (!temp.renameTo(this)) throw IOException("could not replace a vault file")
}
