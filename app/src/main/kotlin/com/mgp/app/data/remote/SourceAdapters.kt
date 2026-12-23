package com.mgp.app.data.remote

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

fun buildMagnetUri(infoHash: String, displayName: String): String {
    val cleanHash = infoHash.trim().lowercase(Locale.ROOT)
    val encodedName = URLEncoder.encode(displayName.trim(), StandardCharsets.UTF_8.name())
    return "magnet:?xt=urn:btih:$cleanHash&dn=$encodedName"
}

private val BTIH_REGEX = Regex("""[?&:]btih:([0-9a-zA-Z]{32,40})""", RegexOption.IGNORE_CASE)
private val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

fun extractInfoHash(magnetUri: String): String? {
    val raw = BTIH_REGEX.find(magnetUri)?.groupValues?.get(1) ?: return null
    return when (raw.length) {
        40 -> raw.lowercase(Locale.ROOT).takeIf { it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
        32 -> base32ToHex(raw)
        else -> null
    }
}

internal fun extractMagnetDisplayName(magnetUri: String): String? {
    val idx = magnetUri.indexOf("dn=", ignoreCase = true)
    if (idx < 0) return null
    val raw = magnetUri.substring(idx + 3).substringBefore('&')
    return runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrDefault(raw)
}

private fun base32ToHex(input: String): String? {
    val clean = input.uppercase(Locale.ROOT).trimEnd('=')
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
