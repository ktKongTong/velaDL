package com.mgp.app.data.remote.metadata

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val METADATA_USER_AGENT = "mgp/0.1 (Android; https://github.com/mgp-app/mgp)"

internal fun OkHttpClient.metadataClient(): OkHttpClient =
    newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

internal suspend fun OkHttpClient.awaitMetadataText(request: Request): String =
    suspendCancellableCoroutine { cont ->
        val call = metadataClient().newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    if (!res.isSuccessful) {
                        if (cont.isActive) {
                            cont.resumeWithException(IllegalStateException("HTTP ${res.code}"))
                        }
                        return
                    }
                    try {
                        val body = res.body.string()
                        if (cont.isActive) cont.resume(body)
                    } catch (io: IOException) {
                        if (cont.isActive) cont.resumeWithException(io)
                    }
                }
            }
        })
    }

internal fun upgradeToHttps(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return when {
        trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("http://", ignoreCase = true) ->
            trimmed.replaceFirst("http://", "https://", ignoreCase = true)
        trimmed.startsWith("//") -> "https:$trimmed"
        else -> null
    }
}

internal fun JsonElement?.asJsonStringOrNull(): String? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.contentOrNull
}

internal fun JsonElement?.asJsonLongOrNull(): Long? =
    asJsonStringOrNull()?.trim()?.toLongOrNull()

internal fun JsonElement?.asJsonIntOrNull(): Int? =
    asJsonStringOrNull()?.trim()?.toIntOrNull()

internal fun JsonElement?.asJsonDoubleOrNull(): Double? =
    asJsonStringOrNull()?.trim()?.toDoubleOrNull()
