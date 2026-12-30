package io.bluewallet.blueberry

import io.bluewallet.perseverus.PROVING_KEY_SHA256
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

class PerseverusStatusTest {
    @Test
    fun perseverusStatusLine_reports_a_native_load_failure() {
        assertEquals(
            "perseverus: no perseverus_sdk in java.library.path",
            perseverusStatusLine { throw UnsatisfiedLinkError("no perseverus_sdk in java.library.path") },
        )
    }

    @Test
    fun checkPerseverus_loads_the_bundled_library() {
        checkPerseverus()
    }

    @Test
    fun checkPerseverus_leaves_an_intact_proving_key_in_the_wallet_data_dir() {
        val key = File("blueberry.data/perseverus/pk.bin")
        key.delete()
        checkPerseverus()
        val sha = MessageDigest.getInstance("SHA-256").digest(key.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(PROVING_KEY_SHA256, sha)
    }

    @Test
    fun ensureProvingKey_replaces_damaged_copy_and_skips_reload_when_intact() {
        val dir = Files.createTempDirectory("pk-shared").toFile()
        try {
            var loads = 0
            val loader: suspend () -> ByteArray = {
                loads++
                loadBundledProvingKey()
            }
            val path = runBlocking { ensureProvingKey(dir.path, loader) }
            assertEquals(1, loads)
            assertEquals(File(dir, "pk.bin").path, path)

            // Intact copy is reused without re-reading resources.
            runBlocking { ensureProvingKey(dir.path, loader) }
            assertEquals(1, loads)

            // Damaged copy is replaced.
            File(path).writeBytes(byteArrayOf(1, 2, 3))
            runBlocking { ensureProvingKey(dir.path, loader) }
            assertEquals(2, loads)
            val sha = MessageDigest.getInstance("SHA-256").digest(File(path).readBytes()).joinToString("") { "%02x".format(it) }
            assertEquals(PROVING_KEY_SHA256, sha)
        } finally {
            dir.deleteRecursively()
        }
    }
}
