package dev.koft.veladl.cast

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Pure-Kotlin UPnP AV / DLNA SOAP [CastController].
 */
class DlnaCastController(
    private val httpClient: LanHttpClient = LanHttpClient(),
) : CastController {

    override suspend fun cast(device: CastDevice, media: CastMediaItem): Result<Unit> =
        withContext(Dispatchers.IO) {
            val metadata = DlnaXml.buildDidlLite(
                title = media.title,
                mediaUrl = media.mediaUrl,
                mimeType = media.mimeType,
                subtitle = media.subtitle,
                sizeBytes = media.sizeBytes,
            )
            // First try with rich DIDL-Lite metadata (enables title + subtitles on TVs).
            // Fall back to empty metadata if a strict renderer rejects DIDL-Lite extensions.
            var setResult = sendSetAvTransportUri(device, media.mediaUrl, metadata)
            if (setResult.isFailure) {
                setResult = sendSetAvTransportUri(device, media.mediaUrl, "")
            }
            setResult.getOrElse { return@withContext Result.failure(it) }

            play(device).getOrElse { return@withContext Result.failure(it) }

            if (media.initialPositionMs > 2_000L) {
                // Best-effort resume seek after playback starts; some TVs ignore Seek before PLAYING.
                delay(600L)
                seekTo(device, media.initialPositionMs)
            }
            Result.success(Unit)
        }

    override suspend fun play(device: CastDevice): Result<Unit> = withContext(Dispatchers.IO) {
        val body = """<InstanceID>0</InstanceID><Speed>1</Speed>"""
        sendSoapAction(
            url = device.avTransportControlUrl,
            serviceType = device.avTransportServiceType,
            action = "Play",
            bodyXml = body,
        ).map { Unit }
    }

    override suspend fun pause(device: CastDevice): Result<Unit> = withContext(Dispatchers.IO) {
        val body = """<InstanceID>0</InstanceID>"""
        sendSoapAction(
            url = device.avTransportControlUrl,
            serviceType = device.avTransportServiceType,
            action = "Pause",
            bodyXml = body,
        ).map { Unit }
    }

    override suspend fun stop(device: CastDevice): Result<Unit> = withContext(Dispatchers.IO) {
        val body = """<InstanceID>0</InstanceID>"""
        sendSoapAction(
            url = device.avTransportControlUrl,
            serviceType = device.avTransportServiceType,
            action = "Stop",
            bodyXml = body,
        ).map { Unit }
    }

    override suspend fun seekTo(device: CastDevice, positionMs: Long): Result<Unit> =
        withContext(Dispatchers.IO) {
            val formatted = DlnaXml.formatDlnaTime(positionMs.coerceAtLeast(0L))
            val body = """<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>$formatted</Target>"""
            sendSoapAction(
                url = device.avTransportControlUrl,
                serviceType = device.avTransportServiceType,
                action = "Seek",
                bodyXml = body,
            ).map { Unit }
        }

    override suspend fun getTransportState(device: CastDevice): Result<CastTransportState> =
        withContext(Dispatchers.IO) {
            val body = """<InstanceID>0</InstanceID>"""
            sendSoapAction(
                url = device.avTransportControlUrl,
                serviceType = device.avTransportServiceType,
                action = "GetTransportInfo",
                bodyXml = body,
            ).map { xml ->
                CastTransportState.fromDlna(DlnaXml.parseXmlTagValue(xml, "CurrentTransportState"))
            }
        }

    override suspend fun getPositionInfo(device: CastDevice): Result<CastPositionInfo> =
        withContext(Dispatchers.IO) {
            val body = """<InstanceID>0</InstanceID>"""
            sendSoapAction(
                url = device.avTransportControlUrl,
                serviceType = device.avTransportServiceType,
                action = "GetPositionInfo",
                bodyXml = body,
            ).map { xml ->
                val rel = DlnaXml.parseDlnaTimeMs(DlnaXml.parseXmlTagValue(xml, "RelTime"))
                val dur = DlnaXml.parseDlnaTimeMs(DlnaXml.parseXmlTagValue(xml, "TrackDuration"))
                CastPositionInfo(positionMs = rel, durationMs = dur)
            }
        }

    override suspend fun getVolume(device: CastDevice): Result<Int> = withContext(Dispatchers.IO) {
        val controlUrl = device.renderingControlUrl
            ?: return@withContext Result.failure(UnsupportedOperationException("设备不支持音量控制"))
        val body = """<InstanceID>0</InstanceID><Channel>Master</Channel>"""
        sendSoapAction(
            url = controlUrl,
            serviceType = device.renderingControlServiceType,
            action = "GetVolume",
            bodyXml = body,
        ).map { xml ->
            DlnaXml.parseXmlTagValue(xml, "CurrentVolume")?.toIntOrNull()?.coerceIn(0, 100) ?: 50
        }
    }

    override suspend fun setVolume(device: CastDevice, volumePercent: Int): Result<Unit> =
        withContext(Dispatchers.IO) {
            val controlUrl = device.renderingControlUrl
                ?: return@withContext Result.failure(UnsupportedOperationException("设备不支持音量控制"))
            val safe = volumePercent.coerceIn(0, 100)
            val body = """<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$safe</DesiredVolume>"""
            sendSoapAction(
                url = controlUrl,
                serviceType = device.renderingControlServiceType,
                action = "SetVolume",
                bodyXml = body,
            ).map { Unit }
        }

    private fun sendSetAvTransportUri(
        device: CastDevice,
        mediaUrl: String,
        didlMetadata: String,
    ): Result<String> {
        val body = buildString {
            append("""<InstanceID>0</InstanceID>""")
            append("""<CurrentURI>${DlnaXml.escapeXml(mediaUrl)}</CurrentURI>""")
            append("""<CurrentURIMetaData>${DlnaXml.escapeXml(didlMetadata)}</CurrentURIMetaData>""")
        }
        return sendSoapAction(
            url = device.avTransportControlUrl,
            serviceType = device.avTransportServiceType,
            action = "SetAVTransportURI",
            bodyXml = body,
        )
    }

    private fun sendSoapAction(
        url: String,
        serviceType: String,
        action: String,
        bodyXml: String,
    ): Result<String> {
        val envelope = DlnaXml.buildSoapEnvelope(serviceType, action, bodyXml)
        val soapActionHeader = "$serviceType#$action"
        val resp = httpClient.postSoap(url, soapActionHeader, envelope)
            .getOrElse { return Result.failure(it) }
        if (!resp.isSuccessful) {
            val detail = DlnaXml.parseSoapError(resp.body) ?: "HTTP ${resp.code}"
            return Result.failure(IllegalStateException("投屏指令失败（$action）：$detail"))
        }
        return Result.success(resp.body)
    }
}
