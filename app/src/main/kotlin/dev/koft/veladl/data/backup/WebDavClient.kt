package dev.koft.veladl.data.backup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.xml.parsers.DocumentBuilderFactory

class WebDavClient(
    private val okHttpClient: OkHttpClient,
) {
    suspend fun testConnection(config: WebDavConfig): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val validated = validateConfig(config)
            ensureDirectory(validated)
            // Verify read/list permission on the backup directory.
            executePropfind(validated, buildDirUrl(validated))
            Unit
        }
    }

    suspend fun listBackups(config: WebDavConfig): Result<List<WebDavBackupFile>> = withContext(Dispatchers.IO) {
        runCatching {
            val validated = validateConfig(config)
            val dirUrl = buildDirUrl(validated)
            val xml = try {
                executePropfind(validated, dirUrl)
            } catch (e: WebDavNotFoundException) {
                return@runCatching emptyList()
            }
            parsePropfindResponse(xml, dirUrl)
                .filter { it.name.endsWith(".json", ignoreCase = true) }
                .sortedWith(
                    compareByDescending<WebDavBackupFile> { it.lastModifiedMs }
                        .thenByDescending { it.name },
                )
        }
    }

    suspend fun uploadBackup(
        config: WebDavConfig,
        fileName: String,
        jsonContent: String,
    ): Result<WebDavBackupFile> = withContext(Dispatchers.IO) {
        runCatching {
            val validated = validateConfig(config)
            ensureDirectory(validated)
            val safeName = sanitizeFileName(fileName)
            val fileUrl = buildDirUrl(validated) + encodePathSegment(safeName)
            val body = jsonContent.toRequestBody(JSON_MEDIA_TYPE)
            val request = Request.Builder()
                .url(fileUrl)
                .applyAuth(validated)
                .put(body)
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("WebDAV 上传失败：HTTP ${response.code}")
                }
            }

            val retain = validated.retainCount.coerceIn(
                WebDavConfig.MIN_RETAIN_COUNT,
                WebDavConfig.MAX_RETAIN_COUNT,
            )
            // Best-effort pruning of older snapshots beyond retainCount.
            runCatching {
                val all = listBackups(validated).getOrDefault(emptyList())
                    .filter { it.name.startsWith(BACKUP_FILE_PREFIX) && it.name.endsWith(".json") }
                    .sortedByDescending { it.name }
                if (all.size > retain) {
                    all.drop(retain).forEach { old ->
                        runCatching { deleteRemoteUrl(validated, old.remoteUrl) }
                    }
                }
            }

            WebDavBackupFile(
                name = safeName,
                remoteUrl = fileUrl,
                sizeBytes = jsonContent.toByteArray(Charsets.UTF_8).size.toLong(),
                lastModifiedMs = System.currentTimeMillis(),
            )
        }
    }

    suspend fun downloadBackup(config: WebDavConfig, remoteUrl: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val validated = validateConfig(config)
            val request = Request.Builder()
                .url(remoteUrl)
                .applyAuth(validated)
                .get()
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("WebDAV 下载失败：HTTP ${response.code}")
                }
                response.body.string()
            }
        }
    }

    suspend fun deleteBackup(config: WebDavConfig, remoteUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val validated = validateConfig(config)
            deleteRemoteUrl(validated, remoteUrl)
        }
    }

    private fun deleteRemoteUrl(config: WebDavConfig, remoteUrl: String) {
        val request = Request.Builder()
            .url(remoteUrl)
            .applyAuth(config)
            .delete()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful && response.code != 404) {
                throw IllegalStateException("WebDAV 删除失败：HTTP ${response.code}")
            }
        }
    }

    private fun ensureDirectory(config: WebDavConfig) {
        val base = normalizeBaseUrl(config.url)
        val segments = splitRemoteSegments(config.remotePath)
        var current = base
        for (segment in segments) {
            current = "$current/${encodePathSegment(segment)}"
            val dirUrl = "$current/"
            val mkcolReq = Request.Builder()
                .url(dirUrl)
                .applyAuth(config)
                .method("MKCOL", ByteArray(0).toRequestBody(null))
                .build()
            okHttpClient.newCall(mkcolReq).execute().use { response ->
                when (response.code) {
                    200, 201, 204, 301, 302, 405 -> Unit // created or already exists
                    401 -> throw IllegalStateException("WebDAV 认证失败（401），请检查账号密码")
                    403 -> throw IllegalStateException("WebDAV 无权限创建目录（403）")
                    in 200..299 -> Unit
                    else -> {
                        // Some servers return 409/400/500 when collection already exists; verify via PROPFIND.
                        val exists = runCatching {
                            executePropfind(config, dirUrl, depth = "0")
                            true
                        }.getOrDefault(false)
                        if (!exists) {
                            throw IllegalStateException("WebDAV 创建目录失败：HTTP ${response.code}")
                        }
                    }
                }
            }
        }
    }

    private fun executePropfind(
        config: WebDavConfig,
        dirUrl: String,
        depth: String = "1",
    ): String {
        val body = PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE)
        val request = Request.Builder()
            .url(dirUrl)
            .applyAuth(config)
            .header("Depth", depth)
            .method("PROPFIND", body)
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            return when (response.code) {
                207, in 200..299 -> response.body.string()
                401 -> throw IllegalStateException("WebDAV 认证失败（401），请检查账号密码")
                403 -> throw IllegalStateException("WebDAV 无访问权限（403）")
                404 -> throw WebDavNotFoundException("WebDAV 目录不存在（404）")
                else -> throw IllegalStateException("WebDAV 请求失败：HTTP ${response.code}")
            }
        }
    }

    private fun Request.Builder.applyAuth(config: WebDavConfig): Request.Builder {
        if (config.username.isNotBlank() || config.password.isNotBlank()) {
            header("Authorization", Credentials.basic(config.username, config.password, Charsets.UTF_8))
        }
        return this
    }

    private fun validateConfig(config: WebDavConfig): WebDavConfig {
        val cleanUrl = normalizeBaseUrl(config.url)
        val parsed = cleanUrl.toHttpUrlOrNull()
            ?: throw IllegalStateException("WebDAV 地址格式无效")
        if (parsed.scheme != "http" && parsed.scheme != "https") {
            throw IllegalStateException("WebDAV 地址需以 http:// 或 https:// 开头")
        }
        return config.copy(url = cleanUrl)
    }

    private class WebDavNotFoundException(message: String) : IllegalStateException(message)

    companion object {
        const val BACKUP_FILE_PREFIX = "veladl-backup-"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private val PROPFIND_BODY = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:resourcetype/>
                <d:getcontentlength/>
                <d:getlastmodified/>
              </d:prop>
            </d:propfind>
        """.trimIndent()

        private val HTTP_DATE_PATTERNS = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        )

        internal fun normalizeBaseUrl(raw: String): String =
            raw.trim().trimEnd('/')

        internal fun splitRemoteSegments(remotePath: String): List<String> =
            remotePath.trim()
                .replace('\\', '/')
                .split('/')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != "." && it != ".." }

        internal fun buildDirUrl(config: WebDavConfig): String {
            val base = normalizeBaseUrl(config.url)
            val segments = splitRemoteSegments(config.remotePath)
            return if (segments.isEmpty()) {
                "$base/"
            } else {
                "$base/${segments.joinToString("/") { encodePathSegment(it) }}/"
            }
        }

        private fun encodePathSegment(segment: String): String =
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

        private fun sanitizeFileName(name: String): String {
            val base = name.trim().substringAfterLast('/').substringAfterLast('\\')
            if (base.isEmpty() || base == "." || base == "..") {
                throw IllegalStateException("非法备份文件名")
            }
            return base
        }

        internal fun parsePropfindResponse(xml: String, dirUrl: String): List<WebDavBackupFile> {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
            val dirHttpUrl = dirUrl.toHttpUrlOrNull() ?: return emptyList()
            val dirPathNormalized = dirHttpUrl.encodedPath.trimEnd('/') + "/"
            val responses = doc.getElementsByTagNameNS("*", "response")
            val result = ArrayList<WebDavBackupFile>(responses.length)

            for (i in 0 until responses.length) {
                val elem = responses.item(i) as? Element ?: continue
                val hrefRaw = elem.firstChildTextNS("href")?.trim().orEmpty()
                if (hrefRaw.isEmpty()) continue
                val resolved = dirHttpUrl.resolve(hrefRaw) ?: continue
                val resolvedPath = resolved.encodedPath
                if (resolvedPath.trimEnd('/') + "/" == dirPathNormalized &&
                    resolvedPath.endsWith("/")
                ) {
                    continue
                }
                val isCollection = elem.hasDescendantNS("collection")
                if (isCollection) continue

                val fileNameEncoded = resolvedPath.substringAfterLast('/')
                if (fileNameEncoded.isEmpty()) continue
                val fileName = runCatching {
                    URLDecoder.decode(fileNameEncoded, "UTF-8")
                }.getOrDefault(fileNameEncoded)
                val sizeBytes = elem.firstDescendantTextNS("getcontentlength")?.trim()?.toLongOrNull() ?: 0L
                val lastModMs = elem.firstDescendantTextNS("getlastmodified")?.let(::parseHttpDateMs) ?: 0L
                result += WebDavBackupFile(
                    name = fileName,
                    remoteUrl = resolved.toString(),
                    sizeBytes = sizeBytes,
                    lastModifiedMs = lastModMs,
                )
            }
            return result
        }

        private fun Element.firstChildTextNS(localName: String): String? {
            val nodes = getElementsByTagNameNS("*", localName)
            return if (nodes.length > 0) nodes.item(0)?.textContent else null
        }

        private fun Element.firstDescendantTextNS(localName: String): String? =
            firstChildTextNS(localName)

        private fun Element.hasDescendantNS(localName: String): Boolean {
            val nodes = getElementsByTagNameNS("*", localName)
            for (i in 0 until nodes.length) {
                if (nodes.item(i).nodeType == Node.ELEMENT_NODE) return true
            }
            return false
        }

        private fun parseHttpDateMs(raw: String): Long {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return 0L
            for (pattern in HTTP_DATE_PATTERNS) {
                val parsed = runCatching {
                    SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("GMT")
                    }.parse(trimmed)?.time
                }.getOrNull()
                if (parsed != null && parsed > 0L) return parsed
            }
            return 0L
        }
    }
}
