package io.bluewallet.perseverus

import java.io.File
import java.security.MessageDigest

/** SHA-256 of the bundled Groth16 proving key for spend circuit v11. */
const val PROVING_KEY_SHA256 = "2f59e8bde11819b583d117fc75f1be3c7902aba2eb67e6436b3efad392372483"

/** Writes the bundled pk.bin to [dir]/pk.bin unless an intact copy is already there, and returns its path. */
fun ensureProvingKey(dir: String): String {
    val target = File(dir, "pk.bin")
    if (target.isFile && sha256Hex(target.readBytes()) == PROVING_KEY_SHA256) return target.path
    val bytes =
        checkNotNull(EchaloteTransport::class.java.getResourceAsStream("/circuit-v11/pk.bin")) { "pk.bin is not bundled" }
            .use { it.readBytes() }
    check(sha256Hex(bytes) == PROVING_KEY_SHA256) { "bundled pk.bin checksum mismatch" }
    target.parentFile.mkdirs()
    val tmp = File(dir, "pk.bin.tmp")
    tmp.writeBytes(bytes)
    // java.nio.file needs API 26 (minSdk is 24). renameTo is rename(2) on Android and Linux; Windows needs the target gone first.
    target.delete()
    check(tmp.renameTo(target)) { "could not move pk.bin into place" }
    return target.path
}

internal fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
