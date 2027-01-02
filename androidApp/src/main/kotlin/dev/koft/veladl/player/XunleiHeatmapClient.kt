package dev.koft.veladl.player

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.InetAddress
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Immutable
data class HeatmapPoint(
    val progressPercent: Int,
    val rawScore: Double,
    val normalized: Float = 0f,
    val isPeak: Boolean = false,
)

@Serializable
private data class XunleiAnchorLineResponse(
    val result: Int? = null,
    val msg: String? = null,
    val data: XunleiAnchorLineData? = null,
)

@Serializable
private data class XunleiAnchorLineData(
    @SerialName("report_detail") val reportDetail: List<XunleiAnchorLineItem>? = null,
    @SerialName("total_report") val totalReport: Double? = null,
)

@Serializable
private data class XunleiAnchorLineItem(
    @SerialName("report_film_progress") val reportFilmProgress: Int? = null,
    val total: Double? = null,
)

@Serializable
private data class XunleiGcidQueryResponse(
    val data: XunleiGcidQueryData? = null,
)

@Serializable
private data class XunleiGcidQueryData(
    val gcid: String? = null,
)

/**
 * Computes Xunlei chunked SHA-1 GCID with size-tiered block sizes and caches local file results
 * keyed by `(path, size, lastModified)`.
 */
object XunleiGcidHasher {
    private const val MB = 1024L * 1024L
    const val BLOCK_SIZE_256K = 256 * 1024
    const val BLOCK_SIZE_512K = 512 * 1024
    const val BLOCK_SIZE_1M = 1024 * 1024
    const val BLOCK_SIZE_2M = 2 * 1024 * 1024

    private const val MAX_CACHE_ENTRIES = 64
    private const val ZERO_GCID = "0000000000000000000000000000000000000000"

    private val fileCache = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    fun selectBlockSize(fileSizeBytes: Long): Int = when {
        fileSizeBytes <= 128L * MB -> BLOCK_SIZE_256K
        fileSizeBytes <= 256L * MB -> BLOCK_SIZE_512K
        fileSizeBytes <= 512L * MB -> BLOCK_SIZE_1M
        else -> BLOCK_SIZE_2M
    }

    fun isValidGcid(value: String?): Boolean {
        val candidate = value?.trim()?.uppercase(Locale.US) ?: return false
        if (candidate.length != 40) return false
        // Xunlei returns a global aggregate curve for the all-zero GCID instead of -1001.
        if (candidate == ZERO_GCID) return false
        return candidate.all { ch -> ch in '0'..'9' || ch in 'A'..'F' }
    }

    fun computeGcidFromBytes(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        val blockSize = selectBlockSize(bytes.size.toLong())
        val outer = MessageDigest.getInstance("SHA-1")
        val inner = MessageDigest.getInstance("SHA-1")
        var offset = 0
        while (offset < bytes.size) {
            val len = minOf(blockSize, bytes.size - offset)
            inner.reset()
            inner.update(bytes, offset, len)
            outer.update(inner.digest())
            offset += len
        }
        return with(XunleiCidHasher) { outer.digest().toHexUpper() }
    }

    fun computeGcidFromFile(
        file: File,
        onCheckCancelled: () -> Unit = {},
    ): String? {
        if (!file.isFile || !file.canRead()) return null
        val size = file.length()
        if (size <= 0L) return null
        val blockSize = selectBlockSize(size)
        val buffer = ByteArray(blockSize)
        val outer = MessageDigest.getInstance("SHA-1")
        val inner = MessageDigest.getInstance("SHA-1")
        return try {
            FileInputStream(file).use { input ->
                var hasData = false
                while (true) {
                    onCheckCancelled()
                    var filled = 0
                    while (filled < blockSize) {
                        val read = input.read(buffer, filled, blockSize - filled)
                        if (read < 0) break
                        if (read > 0) filled += read
                    }
                    if (filled == 0) break
                    hasData = true
                    inner.reset()
                    inner.update(buffer, 0, filled)
                    outer.update(inner.digest())
                }
                if (!hasData) null else with(XunleiCidHasher) { outer.digest().toHexUpper() }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    fun computeGcidCached(
        file: File,
        onCheckCancelled: () -> Unit = {},
    ): String? {
        if (!file.isFile || !file.canRead()) return null
        val size = file.length()
        if (size <= 0L) return null
        val key = "${file.absolutePath}|$size|${file.lastModified()}"
        synchronized(fileCache) {
            fileCache[key]?.let { return it }
        }
        val computed = computeGcidFromFile(file, onCheckCancelled) ?: return null
        synchronized(fileCache) {
            fileCache[key] = computed
        }
        return computed
    }

    internal fun clearCacheForTest() {
        synchronized(fileCache) { fileCache.clear() }
    }
}

/**
 * Pure normalization, peak detection, and clamped smooth cubic-Bezier geometry helpers for
 * playback heatmaps.
 */
object HeatmapCurveMath {
    private const val MIN_BUCKET = 1
    private const val MAX_BUCKET = 100
    private const val MAX_HIGHLIGHTED_PEAKS = 4
    private const val MIN_PEAK_DISTANCE = 8
    private const val MIN_PEAK_NORMALIZED_HEIGHT = 0.35f
    private const val MIN_PEAK_PROMINENCE = 0.10f
    private const val PROMINENCE_WINDOW = 4

    data class CubicSegment(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val x3: Float,
        val y3: Float,
    )

    data class CurveGeometry(
        val coordinates: List<Pair<Float, Float>>,
        val segments: List<CubicSegment>,
        val peakIndices: List<Int>,
    )

    fun normalizeAndDetectPeaks(rawPoints: List<HeatmapPoint>): List<HeatmapPoint> {
        if (rawPoints.isEmpty()) return emptyList()

        // Deduplicate by integer bucket (1..100), keeping the max finite non-negative score.
        val bucketScores = HashMap<Int, Double>(rawPoints.size)
        for (pt in rawPoints) {
            if (pt.progressPercent !in MIN_BUCKET..MAX_BUCKET) continue
            if (!pt.rawScore.isFinite() || pt.rawScore < 0.0) continue
            val existing = bucketScores[pt.progressPercent]
            if (existing == null || pt.rawScore > existing) {
                bucketScores[pt.progressPercent] = pt.rawScore
            }
        }
        if (bucketScores.isEmpty()) return emptyList()

        val sortedEntries = bucketScores.entries.sortedBy { it.key }
        val maxScore = sortedEntries.maxOf { it.value }
        val normalizedList = sortedEntries.map { (bucket, score) ->
            val norm = if (maxScore > 0.0) (score / maxScore).toFloat().coerceIn(0f, 1f) else 0f
            HeatmapPoint(
                progressPercent = bucket,
                rawScore = score,
                normalized = norm,
                isPeak = false,
            )
        }

        val peakIndices = detectPeakIndices(normalizedList)
        if (peakIndices.isEmpty()) return normalizedList

        return normalizedList.mapIndexed { idx, pt ->
            if (idx in peakIndices) pt.copy(isPeak = true) else pt
        }
    }

    private fun detectPeakIndices(points: List<HeatmapPoint>): Set<Int> {
        if (points.size < 3 || points.all { it.normalized == points[0].normalized }) {
            return emptySet()
        }

        val candidates = mutableListOf<Int>()
        for (i in 1 until points.lastIndex) {
            val prev = points[i - 1].normalized
            val curr = points[i].normalized
            val next = points[i + 1].normalized
            if (curr < MIN_PEAK_NORMALIZED_HEIGHT) continue
            if (curr > prev && curr > next) {
                val windowStart = maxOf(0, i - PROMINENCE_WINDOW)
                val windowEnd = minOf(points.lastIndex, i + PROMINENCE_WINDOW)
                var leftMin = curr
                for (j in windowStart until i) {
                    leftMin = minOf(leftMin, points[j].normalized)
                }
                var rightMin = curr
                for (j in (i + 1)..windowEnd) {
                    rightMin = minOf(rightMin, points[j].normalized)
                }
                val prominence = curr - maxOf(leftMin, rightMin)
                if (prominence >= MIN_PEAK_PROMINENCE) {
                    candidates += i
                }
            }
        }
        if (candidates.isEmpty()) return emptySet()

        val selected = mutableListOf<Int>()
        for (idx in candidates.sortedByDescending { points[it].normalized }) {
            val bucket = points[idx].progressPercent
            if (selected.none { kotlin.math.abs(points[it].progressPercent - bucket) < MIN_PEAK_DISTANCE }) {
                selected += idx
                if (selected.size >= MAX_HIGHLIGHTED_PEAKS) break
            }
        }
        return selected.toSet()
    }

    fun buildCurveGeometry(
        points: List<HeatmapPoint>,
        width: Float,
        baselineY: Float,
        maxHeight: Float,
    ): CurveGeometry {
        if (points.isEmpty() || width <= 0f || maxHeight <= 0f) {
            return CurveGeometry(emptyList(), emptyList(), emptyList())
        }

        val minY = baselineY - maxHeight
        val coords = points.map { pt ->
            val x = ((pt.progressPercent - 1f) / 99f).coerceIn(0f, 1f) * width
            val y = (baselineY - pt.normalized.coerceIn(0f, 1f) * maxHeight).coerceIn(minY, baselineY)
            x to y
        }
        val peakIndices = points.mapIndexedNotNull { idx, pt -> idx.takeIf { pt.isPeak } }
        if (coords.size < 2) {
            return CurveGeometry(coords, emptyList(), peakIndices)
        }

        val segments = ArrayList<CubicSegment>(coords.size - 1)
        for (i in 0 until coords.lastIndex) {
            val p0 = coords[maxOf(0, i - 1)]
            val p1 = coords[i]
            val p2 = coords[i + 1]
            val p3 = coords[minOf(coords.lastIndex, i + 2)]

            // Catmull-Rom to cubic Bezier with vertical clamping to avoid track/ceiling overshoot.
            val cp1x = (p1.first + (p2.first - p0.first) / 6f).coerceIn(p1.first, p2.first)
            val cp1y = (p1.second + (p2.second - p0.second) / 6f).coerceIn(minY, baselineY)
            val cp2x = (p2.first - (p3.first - p1.first) / 6f).coerceIn(p1.first, p2.first)
            val cp2y = (p2.second - (p3.second - p1.second) / 6f).coerceIn(minY, baselineY)

            segments += CubicSegment(
                x1 = cp1x,
                y1 = cp1y,
                x2 = cp2x,
                y2 = cp2y,
                x3 = p2.first,
                y3 = p2.second,
            )
        }
        return CurveGeometry(coords, segments, peakIndices)
    }
}

/**
 * Lightweight client for Xunlei's anonymous playback heatmap (`GetAnchorLine`) and remote URL
 * GCID lookup (`hfe_query_gcid`).
 *
 * Reuses the app's shared [OkHttpClient] (proxy-aware via `DynamicAppProxySelector`) and degrades
 * silently on unavailable data, parse errors, or network failures.
 */
class XunleiHeatmapClient(
    private val okHttpClient: OkHttpClient,
    json: Json,
    private val anchorBaseUrl: String = DEFAULT_ANCHOR_BASE_URL,
    private val gcidBaseUrl: String = DEFAULT_GCID_BASE_URL,
    private val peerId: String = DEFAULT_PEER_ID,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lenientJson = Json(json) {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private data class CachedEntry<T>(
        val value: T,
        val expiresAtMs: Long,
    )

    private val heatmapCache = object : LinkedHashMap<String, CachedEntry<List<HeatmapPoint>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntry<List<HeatmapPoint>>>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    private val urlGcidCache = object : LinkedHashMap<String, CachedEntry<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntry<String>>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    suspend fun queryGcidForUrl(videoUrl: String): String? {
        val trimmed = videoUrl.trim()
        if (!isRemoteHttpUrl(trimmed)) return null

        val now = clockMs()
        synchronized(urlGcidCache) {
            urlGcidCache[trimmed]?.let { entry ->
                if (now < entry.expiresAtMs) return entry.value
                urlGcidCache.remove(trimmed)
            }
        }

        return try {
            val base = gcidBaseUrl.trimEnd('/').toHttpUrlOrNull() ?: return null
            val endpoint = base.newBuilder()
                .addPathSegments("file_info/cli_api/hfe_query_gcid")
                .addQueryParameter("rd", "1")
                .build()
            val payload = buildJsonObject {
                put("url", trimmed)
            }.toString()
            val request = Request.Builder()
                .url(endpoint)
                .header("User-Agent", USER_AGENT)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val bodyText = executeCancellable(request) { response ->
                if (!response.isSuccessful) return@executeCancellable null
                String(readBounded(response.body.byteStream(), MAX_RESPONSE_BYTES), Charsets.UTF_8)
            } ?: return null

            val gcid = parseGcidResponse(bodyText) ?: return null
            synchronized(urlGcidCache) {
                urlGcidCache[trimmed] = CachedEntry(gcid, clockMs() + HIT_CACHE_TTL_MS)
            }
            gcid
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun fetchHeatmap(
        gcid: String,
        isLocal: Boolean,
    ): List<HeatmapPoint> {
        val normalizedGcid = gcid.trim().uppercase(Locale.US)
        if (!XunleiGcidHasher.isValidGcid(normalizedGcid)) return emptyList()

        val localFlag = if (isLocal) "1" else "0"
        val cacheKey = "$normalizedGcid:$localFlag"
        val now = clockMs()
        synchronized(heatmapCache) {
            heatmapCache[cacheKey]?.let { entry ->
                if (now < entry.expiresAtMs) return entry.value
                heatmapCache.remove(cacheKey)
            }
        }

        return try {
            val base = anchorBaseUrl.trimEnd('/').toHttpUrlOrNull() ?: return emptyList()
            val url = base.newBuilder()
                .addPathSegments("active/GetAnchorLine")
                .addQueryParameter("gcid", normalizedGcid)
                .addQueryParameter("is_local", localFlag)
                .addQueryParameter("peerid", peerId)
                .addQueryParameter("referfrom", "shoulei")
                .build()
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            val bodyText = executeCancellable(request) { response ->
                if (!response.isSuccessful) return@executeCancellable null
                String(readBounded(response.body.byteStream(), MAX_RESPONSE_BYTES), Charsets.UTF_8)
            } ?: return emptyList()

            val parsed = parseAnchorLineResponse(bodyText) ?: return emptyList()
            val ttl = if (parsed.isEmpty()) EMPTY_CACHE_TTL_MS else HIT_CACHE_TTL_MS
            synchronized(heatmapCache) {
                heatmapCache[cacheKey] = CachedEntry(parsed, clockMs() + ttl)
            }
            parsed
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
    }

    internal fun parseGcidResponse(bodyText: String): String? = try {
        val element = lenientJson.parseToJsonElement(bodyText)
        if (element !is JsonObject) return null
        val parsed = lenientJson.decodeFromJsonElement(XunleiGcidQueryResponse.serializer(), element)
        val gcid = parsed.data?.gcid?.trim()?.uppercase(Locale.US)
        gcid?.takeIf(XunleiGcidHasher::isValidGcid)
    } catch (_: Throwable) {
        null
    }

    internal fun parseAnchorLineResponse(bodyText: String): List<HeatmapPoint>? = try {
        val element = lenientJson.parseToJsonElement(bodyText)
        if (element !is JsonObject) return null
        val parsed = lenientJson.decodeFromJsonElement(XunleiAnchorLineResponse.serializer(), element)
        when (parsed.result) {
            RESULT_EMPTY -> emptyList()
            RESULT_OK -> {
                val raw = parsed.data?.reportDetail.orEmpty().mapNotNull { item ->
                    val progress = item.reportFilmProgress ?: return@mapNotNull null
                    val total = item.total ?: return@mapNotNull null
                    HeatmapPoint(progressPercent = progress, rawScore = total)
                }
                HeatmapCurveMath.normalizeAndDetectPeaks(raw)
            }
            else -> null
        }
    } catch (_: Throwable) {
        null
    }

    private suspend fun <T> executeCancellable(
        request: Request,
        onResponse: (Response) -> T,
    ): T = suspendCancellableCoroutine { cont ->
        val call = okHttpClient.newCall(request)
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

    private fun readBounded(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            require(total <= maxBytes) { "Response exceeds limit" }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        const val DEFAULT_ANCHOR_BASE_URL = "https://api-u-ssl.xunlei.com"
        const val DEFAULT_GCID_BASE_URL = "https://api-shoulei-ssl.xunlei.com"
        const val DEFAULT_PEER_ID = "veladl"
        const val RESULT_OK = 0
        const val RESULT_EMPTY = -1001

        private const val USER_AGENT = "velaDL/1.0 (Android)"
        private const val MAX_RESPONSE_BYTES = 1024 * 1024
        private const val MAX_CACHE_ENTRIES = 64
        private const val HIT_CACHE_TTL_MS = 30 * 60 * 1000L
        private const val EMPTY_CACHE_TTL_MS = 5 * 60 * 1000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun isRemoteHttpUrl(rawUrl: String): Boolean {
            val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
            if (parsed.scheme != "http" && parsed.scheme != "https") return false
            val host = parsed.host.lowercase(Locale.US)
            if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "0.0.0.0") {
                return false
            }
            if (host.startsWith("127.")) return false
            val isNumericOrIpv6 = host.contains(':') || host.none { it.isLetter() }
            val literalIp = if (isNumericOrIpv6) {
                runCatching { InetAddress.getByName(host) }.getOrNull()
            } else {
                null
            }
            return literalIp?.isLoopbackAddress != true
        }
    }
}
