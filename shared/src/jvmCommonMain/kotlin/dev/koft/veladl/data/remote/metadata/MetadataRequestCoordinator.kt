package dev.koft.veladl.data.remote.metadata

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException
import java.security.MessageDigest
import java.util.Locale

data class HostRatePolicy(
    val maxConcurrency: Int,
    val minIntervalMs: Long,
)

/**
 * Shared coroutine-level coordinator for all outbound metadata API requests:
 * 1. **URL-level singleflight**: concurrent callers targeting the same URL/payload/auth share one network call,
 *    executed on a detached supervisor scope so cancelling one UI card never cancels sibling waiters.
 * 2. **Per-host concurrency & spacing throttling**: non-blocking [Semaphore] + minimum interval `delay`.
 * 3. **Short-TTL LRU cache**: caches HTTP 200 hits (15m) and HTTP 404 misses (3m); transient failures are never cached.
 * 4. **HTTP 429 cooldown**: honours numeric `Retry-After` headers (clamped to 2s..60s, default 5s).
 */
class MetadataRequestCoordinator(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val sleepMs: suspend (Long) -> Unit = { delay(it) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val maxCacheEntries: Int = 300,
    private val hitTtlMs: Long = DEFAULT_HIT_TTL_MS,
    private val notFoundTtlMs: Long = DEFAULT_NOT_FOUND_TTL_MS,
    private val policyForHost: (String) -> HostRatePolicy = ::defaultHostPolicy,
) {
    private sealed interface CacheEntry {
        val expiresAtMs: Long

        data class Hit(val body: String, override val expiresAtMs: Long) : CacheEntry
        data class NotFound(override val expiresAtMs: Long) : CacheEntry
    }

    private class HostLimiter(policy: HostRatePolicy) {
        val semaphore = Semaphore(policy.maxConcurrency.coerceAtLeast(1))
        val gateMutex = Mutex()
        val minIntervalMs = policy.minIntervalMs.coerceAtLeast(0L)
        var nextAllowedAtMs = 0L
        var cooldownUntilMs = 0L
    }

    private val stateMutex = Mutex()
    private val cache = LinkedHashMap<String, CacheEntry>(64, 0.75f, true)
    private val inFlight = HashMap<String, CompletableDeferred<Result<String>>>()
    private val hostLimiters = HashMap<String, HostLimiter>()

    suspend fun execute(
        key: String,
        host: String,
        cacheable: Boolean = true,
        block: suspend () -> String,
    ): String {
        val normalizedHost = host.trim().lowercase(Locale.ROOT).ifEmpty { "default" }
        val (deferred, isOwner) = stateMutex.withLock {
            if (cacheable) {
                val cached = cache[key]
                if (cached != null) {
                    if (cached.expiresAtMs > nowMs()) {
                        return when (cached) {
                            is CacheEntry.Hit -> cached.body
                            is CacheEntry.NotFound -> throw IllegalStateException("HTTP 404")
                        }
                    } else {
                        cache.remove(key)
                    }
                }
            }
            val existing = inFlight[key]
            if (existing != null && existing.isActive) {
                existing to false
            } else {
                val created = CompletableDeferred<Result<String>>()
                inFlight[key] = created
                created to true
            }
        }

        if (!isOwner) {
            return deferred.await().getOrThrow()
        }

        scope.launch {
            val result = try {
                val limiter = stateMutex.withLock {
                    hostLimiters.getOrPut(normalizedHost) {
                        HostLimiter(policyForHost(normalizedHost))
                    }
                }
                val body = limiter.semaphore.withPermit {
                    awaitHostSlot(limiter)
                    try {
                        block()
                    } catch (e: HttpException) {
                        if (e.code() == 429) {
                            val retryAfterMs = parseRetryAfterMs(e)
                            limiter.gateMutex.withLock {
                                val until = nowMs() + retryAfterMs
                                if (until > limiter.cooldownUntilMs) {
                                    limiter.cooldownUntilMs = until
                                }
                            }
                        }
                        throw IllegalStateException("HTTP ${e.code()}", e)
                    }
                }
                if (cacheable) {
                    stateMutex.withLock {
                        putLru(key, CacheEntry.Hit(body, nowMs() + hitTtlMs))
                    }
                }
                Result.success(body)
            } catch (ce: CancellationException) {
                Result.failure(ce)
            } catch (t: Throwable) {
                if (cacheable && isHttp404(t)) {
                    stateMutex.withLock {
                        putLru(key, CacheEntry.NotFound(nowMs() + notFoundTtlMs))
                    }
                }
                Result.failure(t)
            } finally {
                stateMutex.withLock {
                    if (inFlight[key] === deferred) {
                        inFlight.remove(key)
                    }
                }
            }
            deferred.complete(result)
        }

        return deferred.await().getOrThrow()
    }

    private suspend fun awaitHostSlot(limiter: HostLimiter) {
        while (true) {
            val waitMs = limiter.gateMutex.withLock {
                val now = nowMs()
                val earliest = maxOf(limiter.nextAllowedAtMs, limiter.cooldownUntilMs)
                if (now >= earliest) {
                    limiter.nextAllowedAtMs = now + limiter.minIntervalMs
                    0L
                } else {
                    earliest - now
                }
            }
            if (waitMs <= 0L) return
            sleepMs(waitMs)
        }
    }

    private fun parseRetryAfterMs(e: HttpException): Long {
        val raw = e.response()?.headers()?.get("Retry-After")?.trim()
        val seconds = raw?.toLongOrNull()
        val ms = if (seconds != null && seconds > 0L) seconds * 1_000L else DEFAULT_RATE_LIMIT_COOLDOWN_MS
        return ms.coerceIn(MIN_RATE_LIMIT_COOLDOWN_MS, MAX_RATE_LIMIT_COOLDOWN_MS)
    }

    private fun isHttp404(t: Throwable): Boolean {
        val http = t as? HttpException ?: t.cause as? HttpException
        return http?.code() == 404 || t.message == "HTTP 404"
    }

    private fun putLru(key: String, entry: CacheEntry) {
        cache[key] = entry
        while (cache.size > maxCacheEntries) {
            val eldest = cache.keys.firstOrNull() ?: break
            cache.remove(eldest)
        }
    }

    companion object {
        const val DEFAULT_HIT_TTL_MS = 15 * 60_000L
        const val DEFAULT_NOT_FOUND_TTL_MS = 3 * 60_000L
        const val DEFAULT_RATE_LIMIT_COOLDOWN_MS = 5_000L
        const val MIN_RATE_LIMIT_COOLDOWN_MS = 2_000L
        const val MAX_RATE_LIMIT_COOLDOWN_MS = 60_000L

        val shared: MetadataRequestCoordinator = MetadataRequestCoordinator()

        fun defaultHostPolicy(host: String): HostRatePolicy = when (host) {
            "mikanani.me" -> HostRatePolicy(maxConcurrency = 1, minIntervalMs = 350L)
            "api.bgm.tv" -> HostRatePolicy(maxConcurrency = 2, minIntervalMs = 200L)
            "v3.sg.media-imdb.com",
            "v3-cinemeta.strem.io",
            "api.themoviedb.org",
            -> HostRatePolicy(maxConcurrency = 2, minIntervalMs = 120L)
            // Self-hosted servers (e.g. MetaTube) and custom mirrors default to gentle throttling.
            else -> HostRatePolicy(maxConcurrency = 1, minIntervalMs = 200L)
        }

        fun buildRequestKey(
            method: String,
            url: String,
            authHeader: String? = null,
            body: String? = null,
        ): String {
            val parts = buildString {
                append(method.uppercase(Locale.ROOT))
                append(' ')
                append(url.trim())
                if (!authHeader.isNullOrBlank()) {
                    append("|a:")
                    append(shortHash(authHeader))
                }
                if (!body.isNullOrEmpty()) {
                    append("|b:")
                    append(shortHash(body))
                }
            }
            return parts
        }

        fun extractHost(url: String): String =
            url.trim().toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT).orEmpty().ifEmpty { "default" }

        private fun shortHash(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return buildString(12) {
                for (i in 0 until 6) {
                    val v = bytes[i].toInt() and 0xFF
                    append("0123456789abcdef"[v ushr 4])
                    append("0123456789abcdef"[v and 0x0F])
                }
            }
        }
    }
}
