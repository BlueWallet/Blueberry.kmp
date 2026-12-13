package io.bluewallet.perseverus

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class ProvingKeyTest {
    @Test
    fun copies_the_bundled_key_and_replaces_a_damaged_copy() {
        val dir = Files.createTempDirectory("pk").toFile()
        try {
            val path = ensureProvingKey(dir.path)
            assertEquals(File(dir, "pk.bin").path, path)
            assertEquals(PROVING_KEY_SHA256, sha256Hex(File(path).readBytes()))
            File(path).writeBytes(byteArrayOf(1, 2, 3))
            ensureProvingKey(dir.path)
            assertEquals(PROVING_KEY_SHA256, sha256Hex(File(path).readBytes()))
        } finally {
            dir.deleteRecursively()
        }
    }
}
