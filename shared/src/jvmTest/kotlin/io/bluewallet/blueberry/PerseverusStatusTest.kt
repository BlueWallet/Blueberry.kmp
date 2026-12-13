package io.bluewallet.blueberry

import io.bluewallet.perseverus.PROVING_KEY_SHA256
import org.junit.Assume.assumeFalse
import java.io.File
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
    fun checkPerseverus_loads_the_bundled_library_off_macOS() {
        assumeFalse("the macOS libraries are not committed", System.getProperty("os.name").startsWith("Mac"))
        checkPerseverus()
    }

    @Test
    fun checkPerseverus_leaves_an_intact_proving_key_in_the_temp_dir() {
        assumeFalse("the macOS libraries are not committed", System.getProperty("os.name").startsWith("Mac"))
        val key = File(System.getProperty("java.io.tmpdir"), "perseverus/pk.bin")
        key.delete()
        checkPerseverus()
        val sha = MessageDigest.getInstance("SHA-256").digest(key.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(PROVING_KEY_SHA256, sha)
    }
}
