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
            val retryAfterSec = error.headerFields["Retry-After"]
                ?.firstOrNull()
                ?.trim()
                ?.toLongOrNull()
                ?.coerceIn(1L, 10L)
            return (retryAfterSec ?: 2L) * 1_000L
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
    }

    override fun getMinimumLoadableRetryCount(dataType: Int): Int = MAX_RETRIES

    companion object {
        private const val MAX_RETRIES = 8
    }
}
