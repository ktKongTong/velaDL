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
)

/**
 * Fetches static `plugins-index.json` catalogs (e.g. hosted via GitHub Pages) and installs
 * search source `.zip` packages with SHA-256 verification.
 */
class PluginIndexClient(
    private val httpClient: HttpClient,
    private val json: Json,
    private val pluginRegistry: PluginRegistry,
) {
    suspend fun fetchIndex(indexUrl: String): Result<PluginIndexDocument> = withContext(Dispatchers.IO) {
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
            pluginRegistry.installPackage(pkg)
            pkg.manifest.name
        }
    }

    companion object {
        private const val REQUEST_TIMEOUT_MS = 20_000L
        private const val MAX_INDEX_BYTES = 2 * 1024 * 1024

        internal fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }

        /** Simple numeric dot-version comparator (returns > 0 if [remote] is newer than [local]). */
        fun isNewerPluginVersion(remote: String, local: String): Boolean {
            val r = remote.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
            val l = local.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
            val len = maxOf(r.size, l.size)
            for (i in 0 until len) {
                val rv = r.getOrElse(i) { 0 }
                val lv = l.getOrElse(i) { 0 }
                if (rv != lv) return rv > lv
            }
            return false
        }
    }
}
