package io.bluewallet.blueberry

import blueberry.shared.generated.resources.Res
import io.bluewallet.blueberry.boot.readFileBytesOrNull
import io.bluewallet.blueberry.boot.writeFileBytesAtomically
import io.bluewallet.perseverus.isValidProvingKey
import io.bluewallet.perseverus.verifyProvingKey
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val PROVING_KEY_RESOURCE_PATH = "files/circuit-v11/pk.bin"

private val provingKeyMutex = Mutex()

/** Reads and SHA-256-verifies the bundled proving key from Compose Multiplatform resources. */
suspend fun loadBundledProvingKey(): ByteArray = verifyProvingKey(Res.readBytes(PROVING_KEY_RESOURCE_PATH))

/** Writes the bundled pk.bin to [dir]/pk.bin unless an intact copy is already there, and returns its path. */
suspend fun ensureProvingKey(dir: String): String = ensureProvingKey(dir, ::loadBundledProvingKey)

/** Writes [loadBundled]'s proving key to [dir]/pk.bin unless an intact copy is already there, and returns its path. */
suspend fun ensureProvingKey(
    dir: String,
    loadBundled: suspend () -> ByteArray,
): String =
    provingKeyMutex.withLock {
        val path = "${dir.trimEnd('/', '\\')}/pk.bin"
        val existing = readFileBytesOrNull(path)
        if (existing != null && isValidProvingKey(existing)) return@withLock path
        val bytes = verifyProvingKey(loadBundled())
        writeFileBytesAtomically(dir, path, bytes)
        path
    }
