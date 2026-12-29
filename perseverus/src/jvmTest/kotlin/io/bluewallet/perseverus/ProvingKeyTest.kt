package io.bluewallet.perseverus

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProvingKeyTest {
    private val bundledKey = File("../shared/src/commonMain/composeResources/files/circuit-v11/pk.bin")

    @Test
    fun sha256Hex_matches_nist_vectors() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            sha256Hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            sha256Hex("abc".encodeToByteArray()),
        )
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            sha256Hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()),
        )
    }

    @Test
    fun bundled_proving_key_passes_verification() {
        val bytes = bundledKey.readBytes()
        assertTrue(isValidProvingKey(bytes))
        assertEquals(PROVING_KEY_SIZE, verifyProvingKey(bytes).size)
    }

    @Test
    fun damaged_truncated_and_oversized_keys_fail_verification() {
        val bytes = bundledKey.readBytes()
        val damaged = bytes.copyOf().also { it[0] = (it[0].toInt() xor 0xff).toByte() }
        assertFalse(isValidProvingKey(damaged))
        assertFailsWith<IllegalStateException> { verifyProvingKey(damaged) }

        val truncated = bytes.copyOf(bytes.size - 1)
        assertFalse(isValidProvingKey(truncated))
        assertFailsWith<IllegalStateException> { verifyProvingKey(truncated) }

        val oversized = bytes + byteArrayOf(0)
        assertFalse(isValidProvingKey(oversized))
        assertFailsWith<IllegalStateException> { verifyProvingKey(oversized) }
    }
}
