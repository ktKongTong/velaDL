package dev.koft.veladl.data.plugin

import dev.koft.veladl.data.remote.readBytesBounded
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

@Serializable
data class PluginIndexDocument(
    val schemaVersion: Int = 1,
    val updatedAt: String = "",
    val plugins: List<PluginIndexEntry> = emptyList(),
)

@Serializable
data class PluginVersionEntry(
    val version: String,
    val downloadUrl: String,
    val sha256: String = "",
    val size: Long = 0L,
    val apiVersion: Int? = null,
    val minAppVersionCode: Int? = null,
    val changelog: String = "",
    val releasedAt: String = "",
)

@Serializable
data class PluginIndexEntry(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val builtin: Boolean = true,
    val downloadUrl: String,
    val sha256: String = "",
    val size: Long = 0L,
    val iconUrl: String = "",
    val docsUrl: String = "",
    val docsLabel: String = "",
    val apiVersion: Int? = null,
    val minAppVersionCode: Int? = null,
    val versions: List<PluginVersionEntry> = emptyList(),
) {
    /**
     * Returns all published versions sorted newest-first and deduplicated by version string.
     * Falls back to the legacy top-level fields when [versions] is absent.
     */
    fun effectiveVersions(): List<PluginVersionEntry> {
        val raw = if (versions.isNotEmpty()) {
            versions
        } else {
            listOf(
                PluginVersionEntry(
                    version = version,
                    downloadUrl = downloadUrl,
                    sha256 = sha256,
                    size = size,
                    apiVersion = apiVersion,
                    minAppVersionCode = minAppVersionCode,
                ),
            )
        }
        return raw
            .filter { it.version.isNotBlank() && it.downloadUrl.isNotBlank() }
            .distinctBy { it.version.trim() }
            .sortedWith { a, b ->
                PluginIndexClient.comparePluginVersions(b.version, a.version)
            }
    }

    /**
     * Returns the highest version compatible with the current host, or `null` if none match.
     */
    fun recommendedVersion(
        hostApiVersion: Int,
        hostVersionCode: Int,
    ): PluginVersionEntry? =
        effectiveVersions().firstOrNull { candidate ->
            val effectiveApi = candidate.apiVersion ?: apiVersion
            val effectiveMinCode = candidate.minAppVersionCode ?: minAppVersionCode
            PluginIndexClient.isVersionCompatible(
                pluginApiVersion = effectiveApi,
                pluginMinAppVersionCode = effectiveMinCode,
                hostApiVersion = hostApiVersion,
                hostVersionCode = hostVersionCode,
            )
        }

    fun isVersionCompatible(
        target: PluginVersionEntry,
        hostApiVersion: Int,
        hostVersionCode: Int,
    ): Boolean = PluginIndexClient.isVersionCompatible(
        pluginApiVersion = target.apiVersion ?: apiVersion,
        pluginMinAppVersionCode = target.minAppVersionCode ?: minAppVersionCode,
        hostApiVersion = hostApiVersion,
        hostVersionCode = hostVersionCode,
    )
}

/**
 * Fetches static `plugins-index.json` catalogs (e.g. hosted via GitHub Pages) and installs
 * search source `.zip` packages with SHA-256 verification.
 */
class PluginIndexClient(
    private val httpClient: HttpClient,
    private val json: Json,
    private val pluginRegistry: PluginRegistry,
) {
    suspend fun fetchIndex(indexUrl: String): Result<PluginIndexDocument> =
        fetchIndexDocument(httpClient, json, indexUrl)

    suspend fun installFromEntry(entry: PluginIndexEntry): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val url = entry.downloadUrl.trim()
            require(
                url.startsWith("https://", ignoreCase = true) ||
                    url.startsWith("http://", ignoreCase = true),
            ) {
                "无效的插件下载地址"
            }
            val response = withTimeout(REQUEST_TIMEOUT_MS) { httpClient.get(url) }
            require(response.status.value in 200..299) {
                "下载插件失败（HTTP ${response.status.value}）"
            }
            val bytes = response.readBytesBounded(PluginPackageInstaller.MAX_PACKAGE_BYTES)
            val expectedSha = entry.sha256.trim().lowercase()
            if (expectedSha.isNotEmpty()) {
                val actualSha = sha256Hex(bytes)
                require(actualSha.equals(expectedSha, ignoreCase = true)) {
                    "插件校验失败（SHA-256 不匹配）"
                }
            }
            val pkg = PluginPackageInstaller.parse(bytes, json)
            require(pkg.manifest.id == entry.id) {
                "插件包 ID 与索引不一致（期望 ${entry.id}，实际 ${pkg.manifest.id}）"
            }
            pluginRegistry.installPackage(pkg)
            pkg.manifest.name
        }
    }

    companion object {
        private const val REQUEST_TIMEOUT_MS = 20_000L
        private const val MAX_INDEX_BYTES = 2 * 1024 * 1024

        suspend fun fetchIndexDocument(
            httpClient: HttpClient,
            json: Json,
            indexUrl: String,
        ): Result<PluginIndexDocument> = withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = indexUrl.trim()
                require(
                    trimmed.startsWith("https://", ignoreCase = true) ||
                        trimmed.startsWith("http://", ignoreCase = true),
                ) {
                    "请输入 http:// 或 https:// 索引地址"
                }
                val response = withTimeout(REQUEST_TIMEOUT_MS) { httpClient.get(trimmed) }
                require(response.status.value in 200..299) {
                    "获取插件索引失败（HTTP ${response.status.value}）"
                }
                val text = response.readBytesBounded(MAX_INDEX_BYTES).decodeToString()
                json.decodeFromString(PluginIndexDocument.serializer(), text)
            }
        }

        internal fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }

        /**
         * Compares two semver-like plugin versions.
         * Returns `> 0` if [remote] is newer than [local], `0` if equal, `< 0` if older.
         * Pre-release versions (e.g. `1.0.0-beta.1`) sort before the final release (`1.0.0`).
         */
        fun comparePluginVersions(remote: String, local: String): Int {
            fun parse(raw: String): Pair<List<Int>, String?> {
                val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
                val dashIdx = cleaned.indexOf('-')
                val core = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
                val pre = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).ifBlank { null } else null
                val nums = core.split('.').map { it.toIntOrNull() ?: 0 }
                return nums to pre
            }

            val (rNums, rPre) = parse(remote)
            val (lNums, lPre) = parse(local)
            val len = maxOf(rNums.size, lNums.size)
            for (i in 0 until len) {
                val rv = rNums.getOrElse(i) { 0 }
                val lv = lNums.getOrElse(i) { 0 }
                if (rv != lv) return rv.compareTo(lv)
            }
            return when {
                rPre == null && lPre == null -> 0
                rPre == null -> 1
                lPre == null -> -1
                else -> rPre.compareTo(lPre)
            }
        }

        /** Returns `true` if [remote] is strictly newer than [local]. */
        fun isNewerPluginVersion(remote: String, local: String): Boolean =
            comparePluginVersions(remote, local) > 0

        fun isVersionCompatible(
            pluginApiVersion: Int?,
            pluginMinAppVersionCode: Int?,
            hostApiVersion: Int,
            hostVersionCode: Int,
        ): Boolean {
            if (pluginApiVersion != null && pluginApiVersion != hostApiVersion) return false
            if (pluginMinAppVersionCode != null && hostVersionCode < pluginMinAppVersionCode) return false
            return true
        }
    }
}
