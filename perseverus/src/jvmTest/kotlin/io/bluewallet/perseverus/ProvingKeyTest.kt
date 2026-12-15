package io.bluewallet.perseverus

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProvingKeyTest {
    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("pk").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun copies_the_bundled_key_and_replaces_a_damaged_copy() =
        withTempDir { dir ->
            val path = ensureProvingKey(dir.path)
            assertEquals(File(dir, "pk.bin").path, path)
            assertEquals(PROVING_KEY_SHA256, sha256Hex(File(path).readBytes()))
            File(path).writeBytes(byteArrayOf(1, 2, 3))
            ensureProvingKey(dir.path)
            assertEquals(PROVING_KEY_SHA256, sha256Hex(File(path).readBytes()))
        }

    @Test
    fun refuses_a_directory_that_is_a_symlink() =
        withTempDir { root ->
            val real = File(root, "real").apply { mkdir() }
            val link = File(root, "link")
            Files.createSymbolicLink(link.toPath(), real.toPath())
            assertFailsWith<IllegalStateException> { ensureProvingKey(link.path) }
            assertFalse(File(real, "pk.bin").exists())
        }

    @Test
    fun does_not_write_through_a_symlinked_tmp_file() =
        withTempDir { dir ->
            val victim = File(dir, "victim").apply { writeText("keep") }
            Files.createSymbolicLink(File(dir, "pk.bin.tmp").toPath(), victim.toPath())
            ensureProvingKey(dir.path)
            assertEquals("keep", victim.readText())
            assertEquals(PROVING_KEY_SHA256, sha256Hex(File(dir, "pk.bin").readBytes()))
        }

    @Test
    fun replaces_a_symlinked_key_without_touching_its_target() =
        withTempDir { dir ->
            val victim = File(dir, "victim").apply { writeText("keep") }
            Files.createSymbolicLink(File(dir, "pk.bin").toPath(), victim.toPath())
            ensureProvingKey(dir.path)
            assertEquals("keep", victim.readText())
            assertFalse(Files.isSymbolicLink(File(dir, "pk.bin").toPath()))
            assertEquals(PROVING_KEY_SHA256, sha256Hex(File(dir, "pk.bin").readBytes()))
        }

    @Test
    fun replaces_an_oversized_key_file() =
        withTempDir { dir ->
            val key = File(dir, "pk.bin")
            ensureProvingKey(dir.path)
            val size = key.length()
            key.appendBytes(byteArrayOf(0))
            ensureProvingKey(dir.path)
            assertEquals(size, key.length())
            assertTrue(sha256Hex(key.readBytes()) == PROVING_KEY_SHA256)
        }

    @Test
    fun concurrent_extractions_into_one_directory_all_succeed() {
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        try {
            repeat(10) {
                withTempDir { dir ->
                    val start = CyclicBarrier(threads)
                    val results =
                        (1..threads).map {
                            pool.submit<String> {
                                start.await()
                                ensureProvingKey(dir.path)
                            }
                        }
                    results.forEach { assertEquals(File(dir, "pk.bin").path, it.get(60, TimeUnit.SECONDS)) }
                    assertEquals(PROVING_KEY_SHA256, sha256Hex(File(dir, "pk.bin").readBytes()))
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
