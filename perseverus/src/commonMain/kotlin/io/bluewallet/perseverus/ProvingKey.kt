package io.bluewallet.perseverus

/** SHA-256 of the bundled Groth16 proving key for spend circuit v11. */
const val PROVING_KEY_SHA256 = "2f59e8bde11819b583d117fc75f1be3c7902aba2eb67e6436b3efad392372483"

/** Size in bytes of the bundled proving key. */
const val PROVING_KEY_SIZE = 4_394_320

/** True when [bytes] has the expected size and SHA-256 digest of the bundled proving key. */
fun isValidProvingKey(bytes: ByteArray): Boolean = bytes.size == PROVING_KEY_SIZE && sha256Hex(bytes) == PROVING_KEY_SHA256

/** Verifies [bytes] against [PROVING_KEY_SIZE] and [PROVING_KEY_SHA256], returning [bytes] when intact. */
fun verifyProvingKey(bytes: ByteArray): ByteArray {
    check(bytes.size == PROVING_KEY_SIZE) {
        "proving key size mismatch: expected $PROVING_KEY_SIZE bytes, got ${bytes.size}"
    }
    check(sha256Hex(bytes) == PROVING_KEY_SHA256) { "proving key checksum mismatch" }
    return bytes
}

/** Lowercase hex SHA-256 digest of [bytes] (FIPS 180-4). */
fun sha256Hex(bytes: ByteArray): String {
    val digest = sha256(bytes)
    val out = CharArray(digest.size * 2)
    for (i in digest.indices) {
        val v = digest[i].toInt() and 0xff
        out[i * 2] = HEX[v ushr 4]
        out[i * 2 + 1] = HEX[v and 0x0f]
    }
    return out.concatToString()
}

@Suppress("LongMethod")
private fun sha256(input: ByteArray): ByteArray {
    var h0 = 0x6a09e667
    var h1 = -0x4498517b // 0xbb67ae85
    var h2 = 0x3c6ef372
    var h3 = -0x5ab00ac6 // 0xa54ff53a
    var h4 = 0x510e527f
    var h5 = -0x64fa9774 // 0x9b05688c
    var h6 = 0x1f83d9ab
    var h7 = 0x5be0cd19

    val w = IntArray(64)
    val bitLen = input.size.toLong() * 8L
    val fullBlocks = input.size / 64

    fun processBlock(
        src: ByteArray,
        offset: Int,
    ) {
        for (i in 0 until 16) {
            val j = offset + i * 4
            w[i] =
                ((src[j].toInt() and 0xff) shl 24) or
                ((src[j + 1].toInt() and 0xff) shl 16) or
                ((src[j + 2].toInt() and 0xff) shl 8) or
                (src[j + 3].toInt() and 0xff)
        }
        for (i in 16 until 64) {
            val s0 = rotr(w[i - 15], 7) xor rotr(w[i - 15], 18) xor (w[i - 15] ushr 3)
            val s1 = rotr(w[i - 2], 17) xor rotr(w[i - 2], 19) xor (w[i - 2] ushr 10)
            w[i] = w[i - 16] + s0 + w[i - 7] + s1
        }
        var a = h0
        var b = h1
        var c = h2
        var d = h3
        var e = h4
        var f = h5
        var g = h6
        var h = h7
        for (i in 0 until 64) {
            val s1 = rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)
            val ch = (e and f) xor (e.inv() and g)
            val temp1 = h + s1 + ch + SHA256_K[i] + w[i]
            val s0 = rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val temp2 = s0 + maj
            h = g
            g = f
            f = e
            e = d + temp1
            d = c
            c = b
            b = a
            a = temp1 + temp2
        }
        h0 += a
        h1 += b
        h2 += c
        h3 += d
        h4 += e
        h5 += f
        h6 += g
        h7 += h
    }

    for (block in 0 until fullBlocks) {
        processBlock(input, block * 64)
    }

    val rem = input.size % 64
    val padLen = if (rem < 56) 64 else 128
    val tail = ByteArray(padLen)
    input.copyInto(tail, destinationOffset = 0, startIndex = fullBlocks * 64, endIndex = input.size)
    tail[rem] = 0x80.toByte()
    for (i in 0 until 8) {
        tail[padLen - 8 + i] = (bitLen ushr (56 - i * 8)).toByte()
    }
    processBlock(tail, 0)
    if (padLen == 128) processBlock(tail, 64)

    val out = ByteArray(32)
    val words = intArrayOf(h0, h1, h2, h3, h4, h5, h6, h7)
    for (i in words.indices) {
        val v = words[i]
        out[i * 4] = (v ushr 24).toByte()
        out[i * 4 + 1] = (v ushr 16).toByte()
        out[i * 4 + 2] = (v ushr 8).toByte()
        out[i * 4 + 3] = v.toByte()
    }
    return out
}

private fun rotr(
    value: Int,
    bits: Int,
): Int = (value ushr bits) or (value shl (32 - bits))

private const val HEX = "0123456789abcdef"

private val SHA256_K =
    intArrayOf(
        0x428a2f98,
        0x71374491,
        -0x4a3f0431,
        -0x164a245b,
        0x3956c25b,
        0x59f111f1,
        -0x6dc07d5c,
        -0x54e3a12b,
        -0x27f85568,
        0x12835b01,
        0x243185be,
        0x550c7dc3,
        0x72be5d74,
        -0x7f214e02,
        -0x6423f959,
        -0x3e640e8c,
        -0x1b64963f,
        -0x1041b87a,
        0x0fc19dc6,
        0x240ca1cc,
        0x2de92c6f,
        0x4a7484aa,
        0x5cb0a9dc,
        0x76f988da,
        -0x67c1aeae,
        -0x57ce3993,
        -0x4ffcd838,
        -0x40a68039,
        -0x391ff40d,
        -0x2a586eb9,
        0x06ca6351,
        0x14292967,
        0x27b70a85,
        0x2e1b2138,
        0x4d2c6dfc,
        0x53380d13,
        0x650a7354,
        0x766a0abb,
        -0x7e3d36d2,
        -0x6d8dd37b,
        -0x5d40175f,
        -0x57e599b5,
        -0x3db47490,
        -0x3893ae5d,
        -0x2e6d17e7,
        -0x2966f9dc,
        -0x0bf1ca7b,
        0x106aa070,
        0x19a4c116,
        0x1e376c08,
        0x2748774c,
        0x34b0bcb5,
        0x391c0cb3,
        0x4ed8aa4a,
        0x5b9cca4f,
        0x682e6ff3,
        0x748f82ee,
        0x78a5636f,
        -0x7b3787ec,
        -0x7338fdf8,
        -0x6f410006,
        -0x5baf9315,
        -0x41065c09,
        -0x398e870e,
    )
