package io.bluewallet.blueberry

import io.bluewallet.perseverus.PROVING_KEY_SHA256
import org.junit.Assume.assumeFalse
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

class PerseverusStatusAndroidHostTest {
    @Test
    fun checkPerseverusLeavesAnIntactProvingKeyInTheTempDir() {
        assumeFalse("the macOS libraries are not committed", System.getProperty("os.name").startsWith("Mac"))
        val key = File(System.getProperty("java.io.tmpdir"), "perseverus/pk.bin")
        key.delete()
        checkPerseverus()
        val sha = MessageDigest.getInstance("SHA-256").digest(key.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(PROVING_KEY_SHA256, sha)
    }
}
