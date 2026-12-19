package io.bluewallet.blueberry

import io.bluewallet.perseverus.PROVING_KEY_SHA256
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

class PerseverusStatusAndroidHostTest {
    @Test
    fun checkPerseverusLeavesAnIntactProvingKeyInTheTempDir() {
        val key = File(System.getProperty("java.io.tmpdir"), "perseverus/pk.bin")
        key.delete()
        checkPerseverus()
        val sha = MessageDigest.getInstance("SHA-256").digest(key.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals(PROVING_KEY_SHA256, sha)
    }
}
