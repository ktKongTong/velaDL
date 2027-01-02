package dev.koft.veladl.data.remote.metadata

import dev.koft.veladl.data.media.DefaultMediaMetadataResolver
import dev.koft.veladl.data.media.MetadataLookupContext
import dev.koft.veladl.data.media.MetadataLookupResult
import dev.koft.veladl.data.media.MetadataProvider
import dev.koft.veladl.data.media.SearchMediaEnricher
import dev.koft.veladl.domain.media.ReleaseTitleParser
import dev.koft.veladl.domain.model.MagnetResult
import dev.koft.veladl.domain.model.MediaInfo
import dev.koft.veladl.domain.model.ParsedReleaseTitle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class MetadataRequestCoordinatorTest {

    @Test
    fun singleflight_coalescesConcurrentIdenticalRequestsIntoOneCall() = runTest {
        val calls = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()
        val coordinator = MetadataRequestCoordinator(
            nowMs = { 1_000L },
            sleepMs = { },
            scope = this,
            policyForHost = { HostRatePolicy(maxConcurrency = 2, minIntervalMs = 0L) },
        )

        val results = coroutineScope {
            (1..8).map {
                async {
                    coordinator.execute(key = "GET https://api.bgm.tv/v0/subjects/1", host = "api.bgm.tv") {
                        calls.incrementAndGet()
                        gate.await()
                        """{"id":1}"""
                    }
                }
            }.also {
                delay(20)
                gate.complete(Unit)
            }.awaitAll()
        }

        assertEquals(1, calls.get())
        assertTrue(results.all { it == """{"id":1}""" })
    }

    @Test
    fun throttling_respectsPerHostConcurrencyAndMinInterval() = runTest {
        val fakeClock = AtomicLong(1_000L)
        val sleepEvents = mutableListOf<Long>()
        val active = AtomicInteger(0)
        val peakActive = AtomicInteger(0)
        val coordinator = MetadataRequestCoordinator(
            nowMs = { fakeClock.get() },
            sleepMs = { ms ->
                sleepEvents.add(ms)
                fakeClock.addAndGet(ms)
            },
            scope = this,
            policyForHost = { HostRatePolicy(maxConcurrency = 1, minIntervalMs = 200L) },
        )

        coroutineScope {
            (1..3).map { i ->
                async {
                    coordinator.execute(key = "GET https://mt.example.com/item/$i", host = "mt.example.com") {
                        val cur = active.incrementAndGet()
                        peakActive.accumulateAndGet(cur, ::maxOf)
                        delay(10)
                        active.decrementAndGet()
                        "ok-$i"
                    }
                }
            }.awaitAll()
        }

        assertEquals(1, peakActive.get())
        assertEquals(2, sleepEvents.size)
        assertTrue(sleepEvents.all { it >= 200L })
    }

    @Test
    fun cachesHttp404AndApplies429RetryAfterCooldown() = runTest {
        val fakeClock = AtomicLong(10_000L)
        val sleeps = mutableListOf<Long>()
        val calls404 = AtomicInteger(0)
        val calls429 = AtomicInteger(0)
        val coordinator = MetadataRequestCoordinator(
            nowMs = { fakeClock.get() },
            sleepMs = { ms ->
                sleeps.add(ms)
                fakeClock.addAndGet(ms)
            },
            scope = this,
            policyForHost = { HostRatePolicy(maxConcurrency = 1, minIntervalMs = 0L) },
        )

        // HTTP 404 is negative-cached within TTL.
        val notFoundResponse = Response.error<String>(404, "missing".toResponseBody("text/plain".toMediaType()))
        val err1 = runCatching {
            coordinator.execute("GET https://api.bgm.tv/missing", "api.bgm.tv") {
                calls404.incrementAndGet()
                throw HttpException(notFoundResponse)
            }
        }.exceptionOrNull()
        val err2 = runCatching {
            coordinator.execute("GET https://api.bgm.tv/missing", "api.bgm.tv") {
                calls404.incrementAndGet()
                throw HttpException(notFoundResponse)
            }
        }.exceptionOrNull()
        assertEquals("HTTP 404", err1?.message)
        assertEquals("HTTP 404", err2?.message)
        assertEquals(1, calls404.get())

        // HTTP 429 triggers host cooldown using Retry-After seconds header.
        val rateLimited = okhttp3.Response.Builder()
            .request(okhttp3.Request.Builder().url("https://api.example.com/1").build())
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(429)
            .message("Too Many Requests")
            .header("Retry-After", "4")
            .build()
        val http429 = HttpException(Response.error<String>("slow".toResponseBody("text/plain".toMediaType()), rateLimited))
        runCatching {
            coordinator.execute("GET https://api.example.com/1", "api.example.com") {
                calls429.incrementAndGet()
                throw http429
            }
        }
        val ok = coordinator.execute("GET https://api.example.com/2", "api.example.com") {
            calls429.incrementAndGet()
            "recovered"
        }
        assertEquals("recovered", ok)
        assertEquals(2, calls429.get())
        assertTrue("Expected Retry-After 4000ms cooldown, got $sleeps", sleeps.any { it >= 4_000L })
    }

    @Test
    fun skippedProviderDoesNotBlockNegativeCachingOfFallbackNotFound() = runTest {
        val fallbackCalls = AtomicInteger(0)
        val skippedProvider = object : MetadataProvider {
            override val supportedStrategies = setOf("video")
            override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle) = "tmdb:${parsed.mediaKey}"
            override suspend fun resolve(
                result: MagnetResult,
                parsed: ParsedReleaseTitle,
                context: MetadataLookupContext,
            ): MetadataLookupResult = MetadataLookupResult.Skipped
        }
        val fallbackNotFound = object : MetadataProvider {
            override val supportedStrategies = setOf("video")
            override fun cacheKey(result: MagnetResult, parsed: ParsedReleaseTitle) = "video:${parsed.mediaKey}"
            override suspend fun resolve(
                result: MagnetResult,
                parsed: ParsedReleaseTitle,
                context: MetadataLookupContext,
            ): MetadataLookupResult {
                fallbackCalls.incrementAndGet()
                return MetadataLookupResult.NotFound
            }
        }
        val enricher = SearchMediaEnricher(DefaultMediaMetadataResolver(listOf(skippedProvider, fallbackNotFound)))
        val item = MagnetResult(
            id = "1",
            title = "Unknown.Show.2024.1080p.WEB-DL.x264",
            magnetUri = "magnet:?xt=urn:btih:0000000000000000000000000000000000000001",
            infoHash = "0000000000000000000000000000000000000001",
            sizeBytes = 100L,
            seeders = 1,
            leechers = 0,
            sourceName = "test",
            enrichStrategy = "video",
        )
        val parsed = ReleaseTitleParser.parse(item.title)

        assertNull(enricher.enrich(item, parsed))
        assertNull(enricher.enrich(item, parsed))
        assertEquals(1, fallbackCalls.get())
    }
}
