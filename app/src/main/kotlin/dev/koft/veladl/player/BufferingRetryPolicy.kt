package dev.koft.veladl.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Tolerates HTTP 503 (`Retry-After: 2`) buffering timeouts emitted by
 * [dev.koft.veladl.server.LocalStreamServer] during slow BitTorrent piece fetches.
 */
@UnstableApi
class BufferingRetryPolicy : DefaultLoadErrorHandlingPolicy(MAX_RETRIES) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val error = loadErrorInfo.exception
        if (error is InvalidResponseCodeException && error.responseCode == 503) {
            return parseRetryAfterMs(error.headerFields) ?: DEFAULT_503_RETRY_MS
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int = MAX_RETRIES

    companion object {
        private const val MAX_RETRIES = 8
        internal const val DEFAULT_503_RETRY_MS = 2_000L

        internal fun parseRetryAfterMs(headerFields: Map<String, List<String>>): Long? {
            val rawValue = headerFields.entries
                .firstOrNull { (key, _) -> key.equals("Retry-After", ignoreCase = true) }
                ?.value
                ?.firstOrNull()
                ?.trim()
                ?: return null
            val seconds = rawValue.toLongOrNull() ?: return null
            return seconds.coerceIn(1L, 10L) * 1_000L
        }
    }
}
