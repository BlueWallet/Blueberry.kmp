package io.bluewallet.perseverus

import java.io.File
import java.security.MessageDigest

/** SHA-256 of the bundled Groth16 proving key for spend circuit v11. */
const val PROVING_KEY_SHA256 = "2f59e8bde11819b583d117fc75f1be3c7902aba2eb67e6436b3efad392372483"

/** Size in bytes of the bundled proving key. */
private const val PROVING_KEY_SIZE = 4394320L

// One extraction at a time per process: all callers share the same pk.bin.tmp.
private val extraction = Any()

/** Writes the bundled pk.bin to [dir]/pk.bin unless an intact copy is already there, and returns its path. */
fun ensureProvingKey(dir: String): String = synchronized(extraction) { extractProvingKey(dir) }

private fun extractProvingKey(dir: String): String {
    val directory = File(dir)
    check(!isSymlink(directory)) { "proving key directory is a symlink" }
    check(directory.isDirectory || directory.mkdirs()) { "could not create the proving key directory" }
    val target = File(directory, "pk.bin")
    val intact =
        target.isFile &&
            !isSymlink(target) &&
            target.length() == PROVING_KEY_SIZE &&
            sha256Hex(target.readBytes()) == PROVING_KEY_SHA256
    if (intact) return target.path
    val bytes =
        checkNotNull(EchaloteTransport::class.java.getResourceAsStream("/circuit-v11/pk.bin")) { "pk.bin is not bundled" }
            .use { it.readBytes() }
    check(sha256Hex(bytes) == PROVING_KEY_SHA256) { "bundled pk.bin checksum mismatch" }
    val tmp = File(directory, "pk.bin.tmp")
    tmp.delete()
    // createNewFile fails if the path exists, so a symlink planted after the delete is not written through.
    check(!isSymlink(tmp) && tmp.createNewFile()) { "could not create pk.bin.tmp" }
    tmp.writeBytes(bytes)
    // delete removes a symlink itself, not its target.
    target.delete()
    // java.nio.file needs API 26 (minSdk is 24). renameTo is rename(2) on Android and Linux; Windows needs the target gone first.
    check(tmp.renameTo(target)) { "could not move pk.bin into place" }
    return target.path
}

/** True when [file] itself is a symbolic link. Compares the path through its resolved parent with the fully resolved path. */
private fun isSymlink(file: File): Boolean {
    val absolute = file.absoluteFile
    val parent = absolute.parentFile ?: return false
    return File(parent.canonicalFile, absolute.name) != absolute.canonicalFile
}

internal fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
