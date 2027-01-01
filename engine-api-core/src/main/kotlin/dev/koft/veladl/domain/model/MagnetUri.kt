package dev.koft.veladl.domain.model

fun buildMagnetUri(infoHash: String, displayName: String): String {
    val cleanHash = infoHash.trim().lowercase()
    val encodedName = urlEncodeQuery(displayName.trim())
    return "magnet:?xt=urn:btih:$cleanHash&dn=$encodedName"
}

private val BTIH_REGEX = Regex("""[?&:]btih:([0-9a-zA-Z]{32,40})""", RegexOption.IGNORE_CASE)
private val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
private const val HEX_DIGITS = "0123456789ABCDEF"

fun extractInfoHash(magnetUri: String): String? {
    val raw = BTIH_REGEX.find(magnetUri)?.groupValues?.get(1) ?: return null
    return when (raw.length) {
        40 -> raw.lowercase().takeIf { it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
        32 -> base32ToHex(raw)
        else -> null
    }
}

fun extractMagnetDisplayName(magnetUri: String): String? {
    val idx = magnetUri.indexOf("dn=", ignoreCase = true)
    if (idx < 0) return null
    val raw = magnetUri.substring(idx + 3).substringBefore('&')
    return runCatching { urlDecodeQuery(raw) }.getOrDefault(raw)
}

private fun urlEncodeQuery(input: String): String {
    val bytes = input.encodeToByteArray()
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) {
        val code = b.toInt() and 0xFF
        val isUnreserved = (code in 'A'.code..'Z'.code) ||
            (code in 'a'.code..'z'.code) ||
            (code in '0'.code..'9'.code) ||
            code == '-'.code || code == '_'.code || code == '.'.code || code == '*'.code
        when {
            code == ' '.code -> sb.append('+')
            isUnreserved -> sb.append(code.toChar())
            else -> {
                sb.append('%')
                sb.append(HEX_DIGITS[code ushr 4])
                sb.append(HEX_DIGITS[code and 0x0F])
            }
        }
    }
    return sb.toString()
}

private fun urlDecodeQuery(input: String): String {
    val out = ArrayList<Byte>(input.length)
    var i = 0
    while (i < input.length) {
        val ch = input[i]
        when {
            ch == '+' -> {
                out.add(' '.code.toByte())
                i += 1
            }
            ch == '%' && i + 2 < input.length -> {
                val hi = input[i + 1].digitToIntOrNull(16)
                val lo = input[i + 2].digitToIntOrNull(16)
                require(hi != null && lo != null) { "Invalid percent-encoding" }
                out.add(((hi shl 4) or lo).toByte())
                i += 3
            }
            else -> {
                for (b in ch.toString().encodeToByteArray()) out.add(b)
                i += 1
            }
        }
    }
    return out.toByteArray().decodeToString()
}

private fun base32ToHex(input: String): String? {
    val clean = input.uppercase().trimEnd('=')
    var bits = 0
    var value = 0
    val out = ArrayList<Byte>(20)
    for (ch in clean) {
        val index = BASE32_ALPHABET.indexOf(ch)
        if (index < 0) return null
        value = (value shl 5) or index
        bits += 5
        if (bits >= 8) {
            bits -= 8
            out += ((value shr bits) and 0xFF).toByte()
        }
    }
    if (out.size != 20) return null
    return out.joinToString("") { "%02x".format(it) }
}
