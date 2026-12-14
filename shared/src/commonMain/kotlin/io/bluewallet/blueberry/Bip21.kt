package io.bluewallet.blueberry

data class Bip21Payment(
    val address: String,
    val amountBtc: String?,
    val label: String?,
)

data class SendFormFields(
    val address: String,
    val amount: String,
    val label: String,
)

fun parseBip21(input: String): Bip21Payment? {
    val trimmed = input.trim()
    val rest =
        if (trimmed.startsWith("bitcoin:", ignoreCase = true)) {
            trimmed.substringAfter(':').removePrefix("//")
        } else {
            return null
        }
    val address = rest.substringBefore('?')
    val params = queryParams(rest.substringAfter('?', missingDelimiterValue = ""))
    return if (address.isEmpty()) {
        null
    } else {
        Bip21Payment(
            address = address,
            amountBtc = params["amount"],
            label = params["label"] ?: params["message"],
        )
    }
}

fun applyBip21Payload(
    payload: String,
    current: SendFormFields,
): SendFormFields {
    val parsed = parseBip21(payload)
    return if (parsed == null) {
        current.copy(address = payload.trim())
    } else {
        SendFormFields(
            address = parsed.address,
            amount = parsed.amountBtc ?: current.amount,
            label = parsed.label ?: current.label,
        )
    }
}

private fun queryParams(query: String): Map<String, String> {
    if (query.isEmpty()) return emptyMap()
    val out = linkedMapOf<String, String>()
    for (part in query.split('&')) {
        if (part.isEmpty()) continue
        val key = percentDecode(part.substringBefore('=')).lowercase()
        val value = if ('=' in part) percentDecode(part.substringAfter('=')) else ""
        if (key.isNotEmpty() && key !in out) out[key] = value
    }
    return out
}

private fun percentDecode(raw: String): String {
    // Decode escapes in place so literal Unicode and escaped bytes share one UTF-8 stream.
    val bytes = raw.encodeToByteArray()
    var read = 0
    var written = 0
    while (read < bytes.size) {
        val byte = bytes[read++]
        if (byte == '%'.code.toByte() && read + 1 < bytes.size) {
            val hi = bytes[read].toInt().toChar().digitToIntOrNull(16)
            val lo = bytes[read + 1].toInt().toChar().digitToIntOrNull(16)
            if (hi != null && lo != null) {
                bytes[written++] = ((hi shl 4) + lo).toByte()
                read += 2
                continue
            }
        }
        bytes[written++] = if (byte == '+'.code.toByte()) ' '.code.toByte() else byte
    }
    return bytes.decodeToString(endIndex = written)
}
