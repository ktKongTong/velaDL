package com.mgp.app.server

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import com.mgp.app.domain.model.guessVideoMimeType
import com.mgp.app.download.DownloadTaskManager
import kotlinx.coroutines.runBlocking
import org.koin.core.context.GlobalContext
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/**
 * Token-protected seekable [ContentProvider] backed by [StorageManager.openProxyFileDescriptor].
 * Used automatically when a system/VPN HTTP proxy (e.g. Clash 127.0.0.1:7890) would otherwise
 * intercept `http://127.0.0.1:<port>` requests from external players such as VLC.
 */
class StreamContentProvider : ContentProvider() {

    private val fdSeq = AtomicLong(0L)

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? {
        val parsed = parseStreamUri(uri) ?: return null
        return guessVideoMimeType(parsed.fileName)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val parsed = parseStreamUri(uri) ?: return null
        val koin = GlobalContext.getOrNull() ?: return null
        val streamServer = koin.get<LocalStreamServer>()
        if (!streamServer.isValidToken(parsed.token)) return null
        val taskManager = koin.get<DownloadTaskManager>()
        val size = runBlocking { taskManager.getFileSize(parsed.infoHash, parsed.fileIndex) }

        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { idx ->
            when (cols[idx]) {
                OpenableColumns.DISPLAY_NAME -> parsed.fileName
                OpenableColumns.SIZE -> size
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") {
            throw FileNotFoundException("Read-only provider")
        }
        val parsed = parseStreamUri(uri)
            ?: throw FileNotFoundException("Invalid stream URI: $uri")
        val koin = GlobalContext.getOrNull()
            ?: throw FileNotFoundException("Engine not initialized")
        val streamServer = koin.get<LocalStreamServer>()
        if (!streamServer.isValidToken(parsed.token)) {
            throw SecurityException("Invalid stream token")
        }
        val taskManager = koin.get<DownloadTaskManager>()
        val file = runBlocking { taskManager.resolveMediaFile(parsed.infoHash, parsed.fileIndex) }
            ?: throw FileNotFoundException("Media file not ready")
        val totalLength = runBlocking { taskManager.getFileSize(parsed.infoHash, parsed.fileIndex) }
        if (totalLength <= 0L) {
            throw FileNotFoundException("Invalid media size")
        }

        val ctx = context ?: throw FileNotFoundException("Missing provider context")
        val storageManager = ctx.getSystemService(StorageManager::class.java)
            ?: throw FileNotFoundException("StorageManager unavailable")

        val workerThread = HandlerThread("mgp-pfd-${fdSeq.incrementAndGet()}").apply { start() }
        val released = AtomicBoolean(false)
        var raf: RandomAccessFile? = null

        val callback = object : ProxyFileDescriptorCallback() {
            override fun onGetSize(): Long = totalLength

            override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                if (released.get()) {
                    throw ErrnoException("onRead", OsConstants.ECANCELED)
                }
                if (offset < 0L) {
                    throw ErrnoException("onRead", OsConstants.EINVAL)
                }
                if (offset >= totalLength || size <= 0) {
                    return 0
                }
                val toRead = min(size.toLong(), totalLength - offset).toInt()
                val useDirectRead = runBlocking { taskManager.supportsDirectRangeRead(parsed.infoHash) }
                if (useDirectRead) {
                    val bytes = runBlocking {
                        taskManager.readRange(
                            taskId = parsed.infoHash,
                            fileIndex = parsed.fileIndex,
                            startByte = offset,
                            length = toRead,
                            isCancelled = { released.get() },
                            timeoutMs = READ_TIMEOUT_MS,
                        )
                    }
                    if (bytes == null || bytes.isEmpty()) {
                        val code = if (released.get()) OsConstants.ECANCELED else OsConstants.EIO
                        throw ErrnoException("onRead", code)
                    }
                    val copyLen = min(toRead, bytes.size)
                    System.arraycopy(bytes, 0, data, 0, copyLen)
                    return copyLen
                }
                val ready = runBlocking {
                    taskManager.ensureRangeAvailable(
                        taskId = parsed.infoHash,
                        fileIndex = parsed.fileIndex,
                        startByte = offset,
                        length = toRead,
                        isCancelled = { released.get() },
                        timeoutMs = READ_TIMEOUT_MS,
                    )
                }
                if (!ready) {
                    val code = if (released.get()) OsConstants.ECANCELED else OsConstants.EIO
                    throw ErrnoException("onRead", code)
                }

                return try {
                    val opened = raf ?: RandomAccessFile(file, "r").also { raf = it }
                    opened.seek(offset)
                    var totalRead = 0
                    while (totalRead < toRead && !released.get()) {
                        val n = opened.read(data, totalRead, toRead - totalRead)
                        if (n <= 0) break
                        totalRead += n
                    }
                    totalRead
                } catch (t: Throwable) {
                    Log.w(TAG, "onRead failed at offset=$offset", t)
                    throw ErrnoException("onRead", OsConstants.EIO, t)
                }
            }

            override fun onRelease() {
                released.set(true)
                try {
                    raf?.close()
                } catch (_: Throwable) {
                } finally {
                    raf = null
                    workerThread.quitSafely()
                }
            }
        }

        return try {
            storageManager.openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY,
                callback,
                Handler(workerThread.looper),
            )
        } catch (t: Throwable) {
            released.set(true)
            workerThread.quitSafely()
            throw FileNotFoundException("Failed to open proxy stream: ${t.message}")
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    internal data class ParsedStreamUri(
        val token: String,
        val infoHash: String,
        val fileIndex: Int,
        val fileName: String,
    )

    companion object {
        private const val TAG = "mgpStreamPfd"
        private const val READ_TIMEOUT_MS = 25_000L

        internal fun parseStreamUri(uri: Uri): ParsedStreamUri? =
            parseStreamSegments(uri.pathSegments.orEmpty())

        internal fun parseStreamSegments(segments: List<String>): ParsedStreamUri? {
            if (segments.size < 4 || segments[0] != "stream") return null
            val token = segments[1].takeIf { it.isNotBlank() } ?: return null
            val infoHash = segments[2].lowercase().takeIf { it.isNotBlank() } ?: return null
            val fileIndex = segments[3].toIntOrNull() ?: return null
            val fileName = segments.getOrNull(4)?.let { raw ->
                runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8.name()) }.getOrNull()
            }?.takeIf { it.isNotBlank() } ?: "video.mp4"
            return ParsedStreamUri(token, infoHash, fileIndex, fileName)
        }
    }
}
