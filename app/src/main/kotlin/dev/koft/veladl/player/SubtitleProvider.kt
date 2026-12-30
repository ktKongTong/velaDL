package dev.koft.veladl.player

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class OnlineSubtitleProviderId(
    val wireId: String,
    val displayName: String,
) {
    XUNLEI("xunlei", "迅雷"),
    OPENSUBTITLES("opensubtitles", "OpenSubtitles"),
    ASSRT("assrt", "ASSRT"),
    ;

    companion object {
        fun fromWireId(raw: String?): OnlineSubtitleProviderId = when (raw?.trim()?.lowercase()) {
            OPENSUBTITLES.wireId -> OPENSUBTITLES
            ASSRT.wireId -> ASSRT
            else -> XUNLEI
        }
    }
}

data class SubtitleSearchRequest(
    val query: String,
    val fallbackQuery: String? = null,
    val fileName: String = "",
    val xunleiCid: String? = null,
    val movieHash: String? = null,
    val movieByteSize: Long? = null,
    val languages: List<String> = emptyList(),
)

interface SubtitleProvider {
    val id: OnlineSubtitleProviderId

    suspend fun search(request: SubtitleSearchRequest): Result<List<OnlineSubtitleCandidate>>

    suspend fun downloadToCache(
        candidate: OnlineSubtitleCandidate,
        cacheDir: File,
    ): Result<PlayerSubtitleItem>
}

internal suspend fun <T> OkHttpClient.executeCancellable(
    request: Request,
    onResponse: (Response) -> T,
): T = suspendCancellableCoroutine { cont ->
    val call = newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) {
                cont.resumeWithException(e)
            }
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                val value = response.use(onResponse)
                if (cont.isActive) {
                    cont.resume(value)
                }
            } catch (t: Throwable) {
                if (cont.isActive) {
                    cont.resumeWithException(t)
                }
            }
        }
    })
}

internal fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val read = stream.read(buf)
        if (read <= 0) break
        total += read
        require(total <= maxBytes) { "字幕文件过大（上限 ${maxBytes / (1024 * 1024)} MB）" }
        out.write(buf, 0, read)
    }
    return out.toByteArray()
}

internal fun looksLikeZip(bytes: ByteArray): Boolean =
    bytes.size >= 4 &&
        bytes[0] == 0x50.toByte() &&
        bytes[1] == 0x4B.toByte() &&
        bytes[2] == 0x03.toByte() &&
        bytes[3] == 0x04.toByte()

internal fun extractFirstSubtitleFromZip(
    zipBytes: ByteArray,
    maxBytes: Int,
    maxEntries: Int = 64,
): Pair<String, ByteArray>? {
    var fallback: Pair<String, ByteArray>? = null
    var entryCount = 0
    ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
        while (entryCount < maxEntries) {
            val entry = zis.nextEntry ?: break
            entryCount++
            if (entry.isDirectory) continue
            val baseName = entry.name.replace('\\', '/').substringAfterLast('/')
            if (baseName.isBlank() || baseName.contains("..") || !SubtitleSupport.isSupportedTextSubtitle(baseName)) {
                continue
            }
            val lang = SubtitleSupport.guessSubtitleLanguage(baseName)
            val isPreferredZh = lang == "zh-Hans" || lang == "zh"
            if (fallback != null && !isPreferredZh) {
                continue
            }
            val bytes = readBoundedBytes(zis, maxBytes)
            if (bytes.isEmpty()) continue
            if (isPreferredZh) {
                return baseName to bytes
            }
            fallback = baseName to bytes
        }
    }
    return fallback
}
